package uk.sotsog.aglibrarian.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import uk.sotsog.aglibrarian.R
import uk.sotsog.aglibrarian.data.MediaItemDto
import uk.sotsog.aglibrarian.data.ThemeMode
import uk.sotsog.aglibrarian.ui.scanner.BarcodeScannerScreen
import uk.sotsog.aglibrarian.ui.theme.AgLibrarianTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: LibraryViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()

            AgLibrarianTheme(themeMode = state.themeMode) {
                if (!state.isLoggedIn) {
                    LoginScreen(state = state, onLogin = vm::login)
                } else {
                    MainScaffold(vm = vm, state = state)
                }
            }
        }
    }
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

    val content: @Composable (Modifier) -> Unit = { mod ->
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
                    onLogout = vm::logout
                )
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(R.drawable.librarian_logo),
                            contentDescription = "The Librarian",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Text("The Librarian")
                    }
                },
                actions = {
                    if (state.isOffline) {
                        AssistChip(onClick = { vm.syncNow() }, label = { Text("Offline") })
                    }
                    IconButton(onClick = { vm.syncNow(full = false) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Synchronisieren")
                    }
                }
            )
        },
        floatingActionButton = {
            if (currentTab == AppTab.LIBRARY) {
                FloatingActionButton(onClick = { showManualAdd = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Buch hinzufügen")
                }
            }
        },
        bottomBar = {
            if (!isTablet) {
                NavigationBar {
                    AppTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { TabIcon(tab) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        if (isTablet) {
            Row(Modifier.padding(padding).fillMaxSize()) {
                NavigationRail {
                    AppTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { TabIcon(tab) },
                            label = { Text(tab.label) }
                        )
                    }
                }
                content(Modifier.weight(1f))
            }
        } else {
            content(Modifier.padding(padding))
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
        AppTab.LIBRARY -> Icon(Icons.Default.MenuBook, contentDescription = tab.label)
        AppTab.SCANNER -> Icon(Icons.Default.QrCodeScanner, contentDescription = tab.label)
        AppTab.SETTINGS -> Icon(Icons.Default.Settings, contentDescription = tab.label)
    }
}

@Composable
private fun LoginScreen(state: LibraryUiState, onLogin: (String, String, String) -> Unit) {
    var serverUrl by remember { mutableStateOf(state.serverUrl.ifBlank { "http://192.168.1.159:8088" }) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(R.drawable.librarian_logo),
                contentDescription = "The Librarian",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(92.dp).clip(RoundedCornerShape(24.dp))
            )
            Spacer(Modifier.height(12.dp))
            Text("The Librarian", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(4.dp))
            Text("Mit deinem Unraid-Server verbinden", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(20.dp))

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("Server-URL (LAN / Tailscale)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Benutzername") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Passwort") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            state.message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { onLogin(serverUrl, username, password) },
                enabled = !state.isSyncing && serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (state.isSyncing) "Verbinde…" else "Anmelden")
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
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            placeholder = { Text("Suche Titel, Autor, ISBN, Reihe…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.ownerFilter == "",
                onClick = { onOwnerFilter("") },
                label = { Text("Alle (${state.items.size})") }
            )
            FilterChip(
                selected = state.ownerFilter == "shared",
                onClick = { onOwnerFilter("shared") },
                label = { Text("Gemeinsam") }
            )
            state.users.forEach { u ->
                FilterChip(
                    selected = state.ownerFilter == u.id,
                    onClick = { onOwnerFilter(u.id) },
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
                    label = { Text("Alle Regale") }
                )
                state.locations.forEach { loc ->
                    FilterChip(
                        selected = state.locationFilter == loc.id,
                        onClick = { onLocationFilter(if (state.locationFilter == loc.id) "" else loc.id) },
                        label = { Text(loc.name) }
                    )
                }
            }
        }

        if (state.isSyncing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))
        }

        val list = state.filteredItems
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Keine Bücher gefunden")
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onSync) { Text("Neu synchronisieren") }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 88.dp)
            ) {
                items(list, key = { it.id }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelectBook(item) }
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
                                        .size(width = 56.dp, height = 84.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                                val authors = item.book?.authors?.joinToString(", ").orEmpty()
                                if (authors.isNotBlank()) {
                                    Text(authors, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    listOfNotNull(
                                        item.locationName.ifBlank { null },
                                        item.ownerName.ifBlank { "Gemeinsam" },
                                        item.myState?.rating?.takeIf { it > 0 }?.let { "★ $it" }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
    var locationId by remember { mutableStateOf<String?>(state.locations.firstOrNull()?.id) }
    var ownerId by remember { mutableStateOf<String?>(null) }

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
    var locationId by remember { mutableStateOf<String?>(state.locations.firstOrNull()?.id) }
    var ownerId by remember { mutableStateOf<String?>(null) }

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
                            modifier = Modifier.size(width = 72.dp, height = 108.dp).clip(RoundedCornerShape(8.dp))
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
                    OutlinedButton(onClick = onFetchCover) { Text("Cover automatisch laden") }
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
                                contentDescription = "$star Sterne"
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
    onLogout: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Einstellungen", style = MaterialTheme.typography.titleLarge)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Server: ${state.serverUrl}")
                Text("Angemeldet als: ${state.currentUserName}")
                Text("Bücher im Offline-Cache: ${state.items.size}")
                Text("Bekannte Autoren: ${state.authors.size}")
                Text("Letzter Sync: ${state.lastSyncAt.ifBlank { "Noch nie" }}")
                Spacer(Modifier.height(6.dp))
                Button(onClick = onSyncFull) { Text("Vollständig neu synchronisieren") }
            }
        }
        Text("Design", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.themeMode == mode,
                    onClick = { onThemeChange(mode) },
                    label = { Text(mode.name) }
                )
            }
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
            Text("Abmelden")
        }
    }
}
