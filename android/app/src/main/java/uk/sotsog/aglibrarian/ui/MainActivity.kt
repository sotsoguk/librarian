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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import uk.sotsog.aglibrarian.R
import uk.sotsog.aglibrarian.data.AccentColor
import uk.sotsog.aglibrarian.data.MediaItemDto
import uk.sotsog.aglibrarian.data.ThemeMode
import uk.sotsog.aglibrarian.ui.scanner.BarcodeScannerScreen
import uk.sotsog.aglibrarian.ui.theme.AgLibrarianTheme
import uk.sotsog.aglibrarian.ui.theme.swatchColor
import kotlin.math.roundToInt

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
    // Provide theme onBackground contentColor at the root so Dark Mode text never falls back to Black!
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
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

    // Keep selectedBook in sync after updates/deletes
    LaunchedEffect(state.items) {
        selectedBook?.let { sel ->
            selectedBook = state.items.firstOrNull { it.id == sel.id }
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearMessage()
        }
    }

    val tabContent: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.fillMaxSize()) {
            when (currentTab) {
                AppTab.LIBRARY -> if (isTablet) {
                    TabletLibraryScreen(
                        state = state,
                        selectedBook = selectedBook ?: state.filteredItems.firstOrNull(),
                        resolveUrl = vm.api::resolveUrl,
                        imageLoader = imageLoader,
                        onQueryChange = vm::setQuery,
                        onOwnerFilter = vm::setOwnerFilter,
                        onLocationFilter = vm::setLocationFilter,
                        onSync = { vm.syncNow(full = false) },
                        onSelectBook = { selectedBook = it },
                        onFetchCover = { vm.fetchCoverForItem(it.id) },
                        onDelete = {
                            vm.deleteItem(it.id)
                            selectedBook = null
                        },
                        onUpdateState = { item, prog, rating ->
                            vm.updateReadingState(item.id, prog, rating)
                        }
                    )
                } else {
                    PhoneLibraryScreen(
                        state = state,
                        resolveUrl = vm.api::resolveUrl,
                        imageLoader = imageLoader,
                        onQueryChange = vm::setQuery,
                        onOwnerFilter = vm::setOwnerFilter,
                        onLocationFilter = vm::setLocationFilter,
                        onSync = { vm.syncNow(full = false) },
                        onSelectBook = { selectedBook = it }
                    )
                }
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
        contentColor = MaterialTheme.colorScheme.onBackground,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = if (isTablet) 12.dp else 82.dp)
            )
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(R.drawable.librarian_logo),
                            contentDescription = "The Librarian",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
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
                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Floating Glass Icon-Only Navigation Rail on Tablet
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            shadowElevation = 8.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AppTab.entries.forEach { tab ->
                                    val selected = currentTab == tab
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .clickable { currentTab = tab }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) { TabIcon(tab) }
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
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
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

    // Detail dialog only on Phone (Tablet shows persistent split detail pane!)
    if (!isTablet) {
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
}

@Composable
private fun TabIcon(tab: AppTab) {
    when (tab) {
        AppTab.LIBRARY -> Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = tab.label, modifier = Modifier.size(22.dp))
        AppTab.SCANNER -> Icon(Icons.Default.QrCodeScanner, contentDescription = tab.label, modifier = Modifier.size(22.dp))
        AppTab.SETTINGS -> Icon(Icons.Default.Settings, contentDescription = tab.label, modifier = Modifier.size(22.dp))
    }
}

// Compact Search + 1-row Dropdown Filter Bar
@Composable
private fun CompactSearchAndFilterBar(
    state: LibraryUiState,
    onQueryChange: (String) -> Unit,
    onOwnerFilter: (String) -> Unit,
    onLocationFilter: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Slim 44.dp Glass Search Pill
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().height(44.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.query.isEmpty()) {
                        Text(
                            "Suche Titel, Autor, ISBN, Reihe…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Leeren",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        // Single ultra-compact filter row (Owner dropdown + Location dropdown + clear)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            var ownerMenu by remember { mutableStateOf(false) }
            val ownerText = when (state.ownerFilter) {
                "" -> "Besitzer: Alle"
                "shared" -> "Gemeinsam"
                else -> state.users.firstOrNull { it.id == state.ownerFilter }?.displayName ?: "Besitzer"
            }
            Box {
                FilterChip(
                    selected = state.ownerFilter.isNotEmpty(),
                    onClick = { ownerMenu = true },
                    shape = CircleShape,
                    modifier = Modifier.height(32.dp),
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(ownerText, style = MaterialTheme.typography.labelMedium) }
                )
                DropdownMenu(expanded = ownerMenu, onDismissRequest = { ownerMenu = false }) {
                    DropdownMenuItem(text = { Text("Alle Besitzer") }, onClick = { onOwnerFilter(""); ownerMenu = false })
                    DropdownMenuItem(text = { Text("Gemeinsam") }, onClick = { onOwnerFilter("shared"); ownerMenu = false })
                    state.users.forEach { u ->
                        DropdownMenuItem(text = { Text(u.displayName) }, onClick = { onOwnerFilter(u.id); ownerMenu = false })
                    }
                }
            }

            if (state.locations.isNotEmpty()) {
                var locMenu by remember { mutableStateOf(false) }
                val locText = state.locations.firstOrNull { it.id == state.locationFilter }?.name ?: "Regal: Alle"
                Box {
                    FilterChip(
                        selected = state.locationFilter.isNotEmpty(),
                        onClick = { locMenu = true },
                        shape = CircleShape,
                        modifier = Modifier.height(32.dp),
                        leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(locText, style = MaterialTheme.typography.labelMedium) }
                    )
                    DropdownMenu(expanded = locMenu, onDismissRequest = { locMenu = false }) {
                        DropdownMenuItem(text = { Text("Alle Regale") }, onClick = { onLocationFilter(""); locMenu = false })
                        state.locations.forEach { loc ->
                            DropdownMenuItem(text = { Text(loc.name) }, onClick = { onLocationFilter(loc.id); locMenu = false })
                        }
                    }
                }
            }

            if (state.ownerFilter.isNotEmpty() || state.locationFilter.isNotEmpty()) {
                AssistChip(
                    onClick = { onOwnerFilter(""); onLocationFilter("") },
                    shape = CircleShape,
                    modifier = Modifier.height(32.dp),
                    label = { Text("Reset", style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    }
}

// Phone Library with Smooth Collapsing Search/Filter Header
@Composable
private fun PhoneLibraryScreen(
    state: LibraryUiState,
    resolveUrl: (String) -> String,
    imageLoader: ImageLoader,
    onQueryChange: (String) -> Unit,
    onOwnerFilter: (String) -> Unit,
    onLocationFilter: (String) -> Unit,
    onSync: () -> Unit,
    onSelectBook: (MediaItemDto) -> Unit
) {
    val density = LocalDensity.current
    var headerHeightPx by remember { mutableFloatStateOf(with(density) { 92.dp.toPx() }) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val delta = available.y
                val next = (headerOffsetPx + delta).coerceIn(-headerHeightPx, 0f)
                headerOffsetPx = next
                return Offset.Zero
            }
        }
    }

    val headerHeightDp = with(density) { headerHeightPx.toDp() }
    val collapseFraction = if (headerHeightPx > 0f) (1f + headerOffsetPx / headerHeightPx).coerceIn(0f, 1f) else 1f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection)
    ) {
        val list = state.filteredItems
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = headerHeightDp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Keine Bücher gefunden")
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = onSync) { Text("Neu synchronisieren") }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = headerHeightDp + 6.dp, bottom = 104.dp)
            ) {
                items(list, key = { it.id }) { item ->
                    BookListCard(
                        item = item,
                        selected = false,
                        resolveUrl = resolveUrl,
                        imageLoader = imageLoader,
                        onClick = { onSelectBook(item) }
                    )
                }
            }
        }

        // Collapsing Glass Search & Filter Header gliding smoothly over the list
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { headerHeightPx = it.height.toFloat() }
                .offset { IntOffset(0, headerOffsetPx.roundToInt()) }
                .graphicsLayer {
                    alpha = 0.25f + 0.75f * collapseFraction
                    scaleX = 0.96f + 0.04f * collapseFraction
                    scaleY = 0.96f + 0.04f * collapseFraction
                }
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            CompactSearchAndFilterBar(
                state = state,
                onQueryChange = onQueryChange,
                onOwnerFilter = onOwnerFilter,
                onLocationFilter = onLocationFilter
            )
            if (state.isSyncing) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp).clip(CircleShape))
            }
        }
    }
}

// Tablet Master-Detail Library Screen (2-Column Grid + Persistent Glass Detail Pane)
@Composable
private fun TabletLibraryScreen(
    state: LibraryUiState,
    selectedBook: MediaItemDto?,
    resolveUrl: (String) -> String,
    imageLoader: ImageLoader,
    onQueryChange: (String) -> Unit,
    onOwnerFilter: (String) -> Unit,
    onLocationFilter: (String) -> Unit,
    onSync: () -> Unit,
    onSelectBook: (MediaItemDto) -> Unit,
    onFetchCover: (MediaItemDto) -> Unit,
    onDelete: (MediaItemDto) -> Unit,
    onUpdateState: (MediaItemDto, String, Int) -> Unit
) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // Left Master Pane: Search/Filter + Responsive Cover Grid
        Column(Modifier.weight(0.56f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompactSearchAndFilterBar(
                state = state,
                onQueryChange = onQueryChange,
                onOwnerFilter = onOwnerFilter,
                onLocationFilter = onLocationFilter
            )
            if (state.isSyncing) {
                LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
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
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 155.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(list, key = { it.id }) { item ->
                        val isSelected = selectedBook?.id == item.id
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (isSelected) 0.92f else 0.72f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { onSelectBook(item) }
                        ) {
                            Column {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(175.dp)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (item.coverUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(LocalContext.current)
                                                .data(resolveUrl(item.coverUrl))
                                                .crossfade(true)
                                                .build(),
                                            imageLoader = imageLoader,
                                            contentDescription = item.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            Icons.AutoMirrored.Filled.MenuBook,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }
                                }
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                    val authors = item.book?.authors?.joinToString(", ").orEmpty()
                                    if (authors.isNotBlank()) {
                                        Text(authors, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    Text(
                                        item.locationName.ifBlank { item.ownerName.ifBlank { "Gemeinsam" } },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Right Detail Pane: Persistent Glass Book Inspector
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.weight(0.44f).fillMaxHeight().padding(bottom = 12.dp)
        ) {
            if (selectedBook == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Wähle ein Buch aus der Bibliothek", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                TabletBookDetailPane(
                    item = selectedBook,
                    resolveUrl = resolveUrl,
                    imageLoader = imageLoader,
                    onFetchCover = { onFetchCover(selectedBook) },
                    onDelete = { onDelete(selectedBook) },
                    onUpdateState = { prog, rating -> onUpdateState(selectedBook, prog, rating) }
                )
            }
        }
    }
}

@Composable
private fun TabletBookDetailPane(
    item: MediaItemDto,
    resolveUrl: (String) -> String,
    imageLoader: ImageLoader,
    onFetchCover: () -> Unit,
    onDelete: () -> Unit,
    onUpdateState: (String, Int) -> Unit
) {
    var progress by remember(item.id, item.myState) { mutableStateOf(item.myState?.progressStatus ?: "unread") }
    var rating by remember(item.id, item.myState) { mutableIntStateOf(item.myState?.rating ?: 0) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (item.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(resolveUrl(item.coverUrl))
                        .crossfade(true)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 104.dp, height = 156.dp).clip(RoundedCornerShape(14.dp))
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(width = 104.dp, height = 156.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(36.dp))
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                item.book?.authors?.takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Text("Regal: ${item.locationName.ifBlank { "Kein Regal" }}", style = MaterialTheme.typography.bodyMedium)
                Text("Eigentümer: ${item.ownerName.ifBlank { "Gemeinsam" }}", style = MaterialTheme.typography.bodyMedium)
                if (item.barcode.isNotBlank()) {
                    Text("ISBN: ${item.barcode}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (item.barcode.isNotBlank()) {
            FilledTonalButton(onClick = onFetchCover, shape = CircleShape) {
                Text("Cover automatisch laden")
            }
        }

        item.book?.description?.takeIf { it.isNotBlank() }?.let {
            Text("Klappentext", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        Text("Mein Lesestatus & Bewertung", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("unread" to "Ungelesen", "reading" to "Lese", "finished" to "Gelesen").forEach { (key, label) ->
                FilterChip(selected = progress == key, onClick = { progress = key }, shape = CircleShape, label = { Text(label) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            (1..5).forEach { star ->
                IconButton(onClick = { rating = star }) {
                    Icon(
                        if (star <= rating) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = "$star Sterne",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = { onUpdateState(progress, rating) }, shape = CircleShape) {
                Text("Speichern")
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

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
}

@Composable
private fun BookListCard(
    item: MediaItemDto,
    selected: Boolean,
    resolveUrl: (String) -> String,
    imageLoader: ImageLoader,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (selected) 0.92f else 0.76f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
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
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(width = 56.dp, height = 84.dp)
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
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2
                )
                val authors = item.book?.authors?.joinToString(", ").orEmpty()
                if (authors.isNotBlank()) {
                    Text(authors, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.locationName.isNotBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ) {
                            Text(
                                item.locationName,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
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

@Composable
private fun LoginScreen(state: LibraryUiState, onLogin: (String, String, String) -> Unit) {
    var serverUrl by remember { mutableStateOf(state.serverUrl.ifBlank { "http://192.168.1.159:8088" }) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            shadowElevation = 12.dp,
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth()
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
    imageLoader: ImageLoader,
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
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
            contentColor = MaterialTheme.colorScheme.onSurface,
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
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
            contentColor = MaterialTheme.colorScheme.onSurface,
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
        Spacer(Modifier.height(84.dp))
    }
}
