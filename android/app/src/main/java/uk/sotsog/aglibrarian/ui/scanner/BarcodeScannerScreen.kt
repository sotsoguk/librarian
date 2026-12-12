package uk.sotsog.aglibrarian.ui.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import uk.sotsog.aglibrarian.ui.LibraryUiState
import java.util.concurrent.Executors

@Composable
fun BarcodeScannerScreen(
    state: LibraryUiState,
    onToggleBatch: (Boolean) -> Unit,
    onSelectBatchLocation: (String?) -> Unit,
    onSelectBatchOwner: (String?) -> Unit,
    onBarcodeDetected: (String) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }

    var manualIsbn by remember { mutableStateOf("") }
    var lastScanned by remember { mutableStateOf("") }
    var lastScanTime by remember { mutableLongStateOf(0L) }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Barcode-Scanner", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Batch-Modus", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(8.dp))
                Switch(checked = state.batchMode, onCheckedChange = onToggleBatch)
            }
        }

        if (state.batchMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                var locExpanded by remember { mutableStateOf(false) }
                val locLabel = state.locations.firstOrNull { it.id == state.batchLocationId }?.name ?: "Regal: keins"
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { locExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(locLabel, maxLines = 1)
                    }
                    DropdownMenu(expanded = locExpanded, onDismissRequest = { locExpanded = false }) {
                        DropdownMenuItem(text = { Text("Kein Regal") }, onClick = { onSelectBatchLocation(null); locExpanded = false })
                        state.locations.forEach { loc ->
                            DropdownMenuItem(text = { Text(loc.name) }, onClick = { onSelectBatchLocation(loc.id); locExpanded = false })
                        }
                    }
                }

                var ownerExpanded by remember { mutableStateOf(false) }
                val ownerLabel = state.users.firstOrNull { it.id == state.batchOwnerId }?.displayName ?: "Gemeinsam"
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { ownerExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(ownerLabel, maxLines = 1)
                    }
                    DropdownMenu(expanded = ownerExpanded, onDismissRequest = { ownerExpanded = false }) {
                        DropdownMenuItem(text = { Text("Gemeinsam") }, onClick = { onSelectBatchOwner(null); ownerExpanded = false })
                        state.users.forEach { u ->
                            DropdownMenuItem(text = { Text(u.displayName) }, onClick = { onSelectBatchOwner(u.id); ownerExpanded = false })
                        }
                    }
                }
            }
        }

        if (!hasPermission) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Kamerazugriff benötigt, um Buch-Barcodes (ISBN) zu scannen.")
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Kamera erlauben")
                    }
                }
            }
        } else {
            CameraBarcodePreview(
                modifier = Modifier.fillMaxWidth().height(260.dp),
                onBarcode = { code ->
                    val now = System.currentTimeMillis()
                    if (code != lastScanned || now - lastScanTime > 3000L) {
                        lastScanned = code
                        lastScanTime = now
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onBarcodeDetected(code)
                    }
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = manualIsbn,
                onValueChange = { manualIsbn = it },
                label = { Text("ISBN manuell eingeben") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    if (manualIsbn.isNotBlank()) {
                        onBarcodeDetected(manualIsbn)
                        manualIsbn = ""
                    }
                }
            ) {
                Text("Prüfen")
            }
        }

        if (state.recentScans.isNotEmpty()) {
            Text("Letzte Scans", style = MaterialTheme.typography.titleMedium)
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(state.recentScans) { scan ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(scan.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${scan.barcode} · ${scan.statusText}",
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    scan.isError -> MaterialTheme.colorScheme.error
                                    scan.isDuplicate -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.primary
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraBarcodePreview(
    modifier: Modifier = Modifier,
    onBarcode: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A)
            .build()
        BarcodeScanning.getClient(options)
    }

    DisposableEffect(Unit) {
        onDispose {
            scanner.close()
            executor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { imageProxy ->
                    val mediaImage = imageProxy.image
                    if (mediaImage != null) {
                        val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                        scanner.process(input)
                            .addOnSuccessListener { barcodes ->
                                barcodes.firstOrNull()?.rawValue?.let { value ->
                                    ContextCompat.getMainExecutor(ctx).execute { onBarcode(value) }
                                }
                            }
                            .addOnCompleteListener { imageProxy.close() }
                    } else {
                        imageProxy.close()
                    }
                }
                runCatching {
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}
