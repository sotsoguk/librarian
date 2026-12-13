package uk.sotsog.aglibrarian.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import uk.sotsog.aglibrarian.R
import uk.sotsog.aglibrarian.data.AccentColor
import uk.sotsog.aglibrarian.data.MediaItemDto
import uk.sotsog.aglibrarian.data.ThemeMode
import uk.sotsog.aglibrarian.ui.scanner.BarcodeScannerScreen
import uk.sotsog.aglibrarian.ui.theme.AgLibrarianTheme
import uk.sotsog.aglibrarian.ui.theme.swatchColor

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: LibraryViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()

            AgLibrarianTheme(themeMode = state.themeMode, accentColor = state.accentColor) {
                AmbientGlassBackdrop {
                    if (!state.isLoggedIn) {
                        LoginScreen(state = state, onLogin = vm::login)
                    } else {
                        MainScaffold(vm = vm, state = state)
                    }
                }
            }
        }
    }
}

@Composable
private fun AmbientGlassBackdrop(content: @Composable BoxScope.() -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .background(
                Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(120f, 180f),
                    radius = 900f
                )
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF6366F1).copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(1050f, 1600f),
                    radius = 950f
                )
            ),
        content = content
    )
}

private enum class AppTab(val label: String) {
    LIBRARY("Bibliothek"),
    SCANNER("Scanner"),
    SETTINGS("Einstellungen")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(vm: LibraryViewModel, state: LibraryUiState) {
    var currentTab by remember { mutableStateOf(AppTab.LIBRARY) }
    var selectedBook by remember { mutableStateOf<MediaItemDto?>(null) }
    var showManualAdd by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val isTablet = LocalConfiguration.current.screenWidthDp >= 600
    val context = LocalContext.current
    val imageLoader = remember { vm.api.buildImageLoader(context) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearMessage()
        }
    }

    val tabContent: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.fillMaxSize()) {
            when (currentTab) {
                AppTab.LIBRARY -> LibraryScreen(
                    state = state,
                    resolveUrl = vm.api::resolveUrl,
                    imageLoader = imageLoader,
                    onQueryChange = vm::setQuery,
                    onOwnerFilter = vm::setOwnerFilter,
                    onLocationFilter = vm::setLocationFilter,
                    onSync = { vm.syncNow(full = false) },
                    onSelectBook = { selectedBook = it }
                )
                AppTab.SCANNER -> BarcodeScannerScreen(
                    state = state,
                    onToggleBatch = vm::setBatchMode,
                    onSelectBatchLocation = vm::setBatchLocation,
                    onSelectBatchOwner = vm::setBatchOwner,
                    onBarcodeDetected = vm::handleScannedBarcode
                )
                AppTab.SETTINGS -> SettingsScreen(
                    state = state,
                    onSyncFull = { vm.syncNow(full = true) },
                    onThemeChange = vm::setThemeMode,
                    onAccentChange = vm::setAccentColor,
                    onLogout = vm::logout
                )
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = if (isTablet) 12.dp else 82.dp)
            )
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(R.drawable.librarian_logo),
                            contentDescription = "The Librarian",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(11.dp))
                        )
                        Column {
                            Text("The Librarian", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "${state.items.size} Bücher",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (state.isOffline) {
                        AssistChip(onClick = { vm.syncNow() }, label = { Text("Offline") })
                    }
                    FilledTonalIconButton(onClick = { vm.syncNow(full = false) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Synchronisieren")
                    }
                }
            )
        }
    ) { padding ->
        Box(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            if (isTablet) {
                Row(Modifier.fillMaxSize()) {
                    NavigationRail(containerColor = Color.Transparent) {
                        AppTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { TabIcon(tab) }
                            )
                        }
                    }
                    tabContent(Modifier.weight(1f))
                }
            } else {
                tabContent(Modifier.fillMaxSize())

                // Floating Icon-Only Glass Navigation Pill + Compact Add FAB
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        shadowElevation = 10.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .clickable { currentTab = tab }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        TabIcon(tab)
                                    }
                                }
                            }
                        }
                    }

                    if (currentTab == AppTab.LIBRARY) {
                        FloatingActionButton(
                            onClick = { showManualAdd = true },
                            shape = CircleShape,
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Buch hinzufügen")
                        }
                    }
                }
            }
        }
    }

    state.pendingDraft?.let { draft ->
        AddScannedBookDialog(
            draft = draft,
            state = state,
            onDismiss = vm::dismissDraft,
            onSave = vm::saveDraft
        )
    }

    if (showManualAdd) {
        ManualAddBookDialog(
            state = state,
            onDismiss = { showManualAdd = false },
            onSave = { title, authors, isbn, locId, ownerId, tags ->
                vm.createManualBook(title, authors, isbn, locId, ownerId, tags)
                showManualAdd = false
            }
        )
    }

    selectedBook?.let { book ->
        BookDetailDialog(
            item = book,
            resolveUrl = vm.api::resolveUrl,
            imageLoader = imageLoader,
            onDismiss = { selectedBook = null },
            onFetchCover = {
                vm.fetchCoverForItem(book.id)
                selectedBook = null
            },
            onDelete = {
                vm.deleteItem(book.id)
                selectedBook = null
            },
            onUpdateState = { progress, rating ->
                vm.updateReadingState(book.id, progress, rating)
                selectedBook = null
            }
        )
    }
}

@Composable
private fun TabIcon(tab: AppTab) {
    when (tab) {
        AppTab.LIBRARY -> Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = tab.label, modifier = Modifier.size(22.dp))
        AppTab.SCANNER -> Icon(Icons.Default.QrCodeScanner, contentDescription = tab.label, modifier = Modifier.size(22.dp))
        AppTab.SETTINGS -> Icon(Icons.Default.Settings, contentDescription = tab.label, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun LoginScreen(state: LibraryUiState, onLogin: (String, String, String) -> Unit) {
    var serverUrl by remember { mutableStateOf(state.serverUrl.ifBlank { "http://192.168.1.159:8088" }) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(R.drawable.librarian_logo),
                    contentDescription = "The Librarian",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(88.dp).clip(RoundedCornerShape(24.dp))
                )
                Spacer(Modifier.height(12.dp))
                Text("The Librarian", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Mit deinem Unraid-Server verbinden",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(18.dp))

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server-URL (LAN / Tailscale)") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Benutzername") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Passwort") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                state.message?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = { onLogin(serverUrl, username, password) },
                    enabled = !state.isSyncing && serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Text(if (state.isSyncing) "Verbinde…" else "Anmelden")
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    state: LibraryUiState,
    resolveUrl: (String) -> String,
    imageLoader: coil.ImageLoader,
    onQueryChange: (String) -> Unit,
    onOwnerFilter: (String) -> Unit,
    onLocationFilter: (String) -> Unit,
    onSync: () -> Unit,
    onSelectBook: (MediaItemDto) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Floating Pill Search Bar
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp)
        ) {
            TextField(
                value = state.query,
                onValueChange = onQueryChange,
                placeholder = { Text("Suche Titel, Autor, ISBN, Reihe…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Leeren")
                        }
                    }
                },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.ownerFilter == "",
                onClick = { onOwnerFilter("") },
                shape = CircleShape,
                label = { Text("Alle (${state.items.size})") }
            )
            FilterChip(
                selected = state.ownerFilter == "shared",
                onClick = { onOwnerFilter("shared") },
                shape = CircleShape,
                label = { Text("Gemeinsam") }
            )
            state.users.forEach { u ->
                FilterChip(
                    selected = state.ownerFilter == u.id,
                    onClick = { onOwnerFilter(u.id) },
                    shape = CircleShape,
                    label = { Text(u.displayName) }
                )
            }
        }

        if (state.locations.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.locationFilter == "",
                    onClick = { onLocationFilter("") },
                    shape = CircleShape,
                    label = { Text("Alle Regale") }
                )
                state.locations.forEach { loc ->
                    FilterChip(
                        selected = state.locationFilter == loc.id,
                        onClick = { onLocationFilter(if (state.locationFilter == loc.id) "" else loc.id) },
                        shape = CircleShape,
                        label = { Text(loc.name) }
                    )
                }
            }
        }

        if (state.isSyncing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(CircleShape))
        }

        val list = state.filteredItems
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Keine Bücher gefunden")
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = onSync) { Text("Neu synchronisieren") }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 104.dp)
            ) {
                items(list, key = { it.id }) { item ->
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.74f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .clickable { onSelectBook(item) }
                    ) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (item.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = ImageRequest.Builder(LocalContext.current)
                                        .data(resolveUrl(item.coverUrl))
                                        .crossfade(true)
                                        .build(),
                                    imageLoader = imageLoader,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 58.dp, height = 86.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(width = 58.dp, height = 86.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.MenuBook,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                val authors = item.book?.authors?.joinToString(", ").orEmpty()
                                if (authors.isNotBlank()) {
                                    Text(authors, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(2.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (item.locationName.isNotBlank()) {
                                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)) {
                                            Text(
                                                item.locationName,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                        Text(
                                            item.ownerName.ifBlank { "Gemeinsam" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    item.myState?.rating?.takeIf { it > 0 }?.let { r ->
                                        Text("★ $r", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualAddBookDialog(
    state: LibraryUiState,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String?, String?, String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var authors by remember { mutableStateOf("") }
    var isbn by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var locationId by remember { mutableStateOf<String?>(state.batchLocationId ?: state.locations.firstOrNull()?.id) }
    var ownerId by remember { mutableStateOf<String?>(state.batchOwnerId) }

    val matchingAuthors = remember(authors, state.authors) {
        val current = authors.substringAfterLast(",").trim().lowercase()
        if (current.isEmpty()) state.authors.take(5)
        else state.authors.filter { it.name.lowercase().contains(current) }.take(5)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buch hinzufügen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Titel *") }, singleLine = true)
                OutlinedTextField(value = authors, onValueChange = { authors = it }, label = { Text("Autor(en)") }, singleLine = true)
                if (matchingAuthors.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        matchingAuthors.forEach { a ->
                            SuggestionChip(
                                onClick = {
                                    val prefix = authors.substringBeforeLast(",", missingDelimiterValue = "").trim()
                                    authors = if (prefix.isEmpty() || !authors.contains(",")) a.name else "$prefix, ${a.name}"
                                },
                                label = { Text(a.name) }
                            )
                        }
                    }
                }
                OutlinedTextField(value = isbn, onValueChange = { isbn = it }, label = { Text("ISBN (optional)") }, singleLine = true)
                OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (kommagetrennt)") }, singleLine = true)
                if (state.locations.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.locations.forEach { loc ->
                            FilterChip(selected = locationId == loc.id, onClick = { locationId = loc.id }, label = { Text(loc.name) })
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = ownerId == null, onClick = { ownerId = null }, label = { Text("Gemeinsam") })
                    state.users.forEach { u ->
                        FilterChip(selected = ownerId == u.id, onClick = { ownerId = u.id }, label = { Text(u.displayName) })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, authors, isbn, locationId, ownerId, tags) },
                enabled = title.isNotBlank()
            ) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}

@Composable
private fun AddScannedBookDialog(
    draft: PendingBookDraft,
    state: LibraryUiState,
    onDismiss: () -> Unit,
    onSave: (String, String, String?, String?, String) -> Unit
) {
    var title by remember { mutableStateOf(draft.lookup.title) }
    var authors by remember { mutableStateOf(draft.lookup.authors.joinToString(", ")) }
    // Uses the persistent scanner location & owner selection!
    var locationId by remember { mutableStateOf<String?>(state.batchLocationId ?: state.locations.firstOrNull()?.id) }
    var ownerId by remember { mutableStateOf<String?>(state.batchOwnerId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ISBN ${draft.barcode}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.existing.isNotEmpty()) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Text(
                            "Bereits vorhanden: ${draft.existing.joinToString { "${it.title} (${it.locationName.ifBlank { "Ohne Regal" }})" }}",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Titel") }, singleLine = true)
                OutlinedTextField(value = authors, onValueChange = { authors = it }, label = { Text("Autoren") }, singleLine = true)

                if (state.locations.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.locations.forEach { loc ->
                            FilterChip(selected = locationId == loc.id, onClick = { locationId = loc.id }, label = { Text(loc.name) })
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = ownerId == null, onClick = { ownerId = null }, label = { Text("Gemeinsam") })
                    state.users.forEach { u ->
                        FilterChip(selected = ownerId == u.id, onClick = { ownerId = u.id }, label = { Text(u.displayName) })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, authors, locationId, ownerId, "owned") },
                enabled = title.isNotBlank()
            ) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}

@Composable
private fun BookDetailDialog(
    item: MediaItemDto,
    resolveUrl: (String) -> String,
    imageLoader: coil.ImageLoader,
    onDismiss: () -> Unit,
    onFetchCover: () -> Unit,
    onDelete: () -> Unit,
    onUpdateState: (String, Int) -> Unit
) {
    var progress by remember { mutableStateOf(item.myState?.progressStatus ?: "unread") }
    var rating by remember { mutableIntStateOf(item.myState?.rating ?: 0) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (item.coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(resolveUrl(item.coverUrl))
                                .crossfade(true)
                                .build(),
                            imageLoader = imageLoader,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 72.dp, height = 108.dp).clip(RoundedCornerShape(10.dp))
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.book?.authors?.takeIf { it.isNotEmpty() }?.let { Text("Autor: ${it.joinToString(", ")}") }
                        Text("Regal: ${item.locationName.ifBlank { "Kein Regal" }}")
                        Text("Eigentümer: ${item.ownerName.ifBlank { "Gemeinsam" }}")
                        if (item.barcode.isNotBlank()) Text("ISBN: ${item.barcode}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (item.barcode.isNotBlank()) {
                    FilledTonalButton(onClick = onFetchCover) { Text("Cover automatisch laden") }
                }
                item.book?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it.take(260), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(4.dp))
                Text("Mein Lesestatus", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("unread" to "Ungelesen", "reading" to "Lese", "finished" to "Gelesen").forEach { (key, label) ->
                        FilterChip(selected = progress == key, onClick = { progress = key }, label = { Text(label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    (1..5).forEach { star ->
                        IconButton(onClick = { rating = star }) {
                            Icon(
                                if (star <= rating) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = "$star Sterne",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                if (!confirmDelete) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Buch löschen", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onDelete,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) { Text("Endgültig löschen") }
                        TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onUpdateState(progress, rating) }) { Text("Status speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Schließen") }
        }
    )
}

@Composable
private fun SettingsScreen(
    state: LibraryUiState,
    onSyncFull: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onAccentChange: (AccentColor) -> Unit,
    onLogout: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.76f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Verbindung & Cache", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Server: ${state.serverUrl}", style = MaterialTheme.typography.bodyMedium)
                Text("Angemeldet als: ${state.currentUserName}", style = MaterialTheme.typography.bodyMedium)
                Text("Bücher im Offline-Cache: ${state.items.size} · Autoren: ${state.authors.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                FilledTonalButton(onClick = onSyncFull, shape = CircleShape) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Vollständig synchronisieren")
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.76f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Akzentfarbe", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AccentColor.entries.forEach { accent ->
                        val selected = state.accentColor == accent
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(accent.swatchColor())
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.onSurface else Color.White.copy(alpha = 0.4f),
                                        shape = CircleShape
                                    )
                                    .clickable { onAccentChange(accent) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(Icons.Default.Check, contentDescription = accent.label, tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            Text(accent.label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text("Erscheinungsbild", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.themeMode == mode,
                            onClick = { onThemeChange(mode) },
                            shape = CircleShape,
                            label = {
                                Text(
                                    when (mode) {
                                        ThemeMode.SYSTEM -> "System"
                                        ThemeMode.LIGHT -> "Hell"
                                        ThemeMode.DARK -> "Dunkel"
                                    }
                                )
                            }
                        )
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onLogout,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Abmelden")
        }
    }
}
