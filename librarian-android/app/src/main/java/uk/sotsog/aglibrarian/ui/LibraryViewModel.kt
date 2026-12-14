package uk.sotsog.aglibrarian.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.sotsog.aglibrarian.data.*

object LibraryFilter {
    fun normalizeBarcode(raw: String): String =
        raw.uppercase().filter { it in '0'..'9' || it == 'X' }

    fun findByBarcode(items: List<MediaItemDto>, barcode: String): List<MediaItemDto> {
        val norm = normalizeBarcode(barcode)
        if (norm.isEmpty()) return emptyList()
        return items.filter { item ->
            normalizeBarcode(item.barcode) == norm ||
                normalizeBarcode(item.book?.isbn13.orEmpty()) == norm ||
                normalizeBarcode(item.book?.isbn10.orEmpty()) == norm
        }
    }

    fun filterItems(
        items: List<MediaItemDto>,
        query: String,
        ownerFilter: String,
        locationFilter: String
    ): List<MediaItemDto> {
        val q = query.trim().lowercase()
        return items.filter { item ->
            val matchesOwner = when (ownerFilter) {
                "" -> true
                "shared" -> item.ownerId == null
                else -> item.ownerId == ownerFilter
            }
            val matchesLoc = locationFilter.isEmpty() || item.locationId == locationFilter
            val matchesQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.barcode.lowercase().contains(q) ||
                item.book?.authors?.any { it.lowercase().contains(q) } == true ||
                item.book?.seriesName?.lowercase()?.contains(q) == true ||
                item.tags.any { it.lowercase().contains(q) }
            matchesOwner && matchesLoc && matchesQuery
        }
    }
}

data class ScanOutcome(
    val barcode: String,
    val title: String,
    val statusText: String,
    val isDuplicate: Boolean = false,
    val isError: Boolean = false
)

data class PendingBookDraft(
    val barcode: String,
    val lookup: BookLookupResultDto,
    val existing: List<MediaItemDto>
)

data class LibraryUiState(
    val isLoggedIn: Boolean = false,
    val serverUrl: String = "",
    val currentUserName: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentColor: AccentColor = AccentColor.AMBER,
    val items: List<MediaItemDto> = emptyList(),
    val locations: List<LocationDto> = emptyList(),
    val users: List<UserDto> = emptyList(),
    val authors: List<AuthorDto> = emptyList(),
    val lastSyncAt: String = "",
    val isOffline: Boolean = false,
    val isSyncing: Boolean = false,
    val query: String = "",
    val ownerFilter: String = "",
    val locationFilter: String = "",
    val message: String? = null,
    val pendingDraft: PendingBookDraft? = null,
    val batchMode: Boolean = false,
    val batchLocationId: String? = null,
    val batchOwnerId: String? = null,
    val recentScans: List<ScanOutcome> = emptyList()
) {
    val filteredItems: List<MediaItemDto>
        get() = LibraryFilter.filterItems(items, query, ownerFilter, locationFilter)
}

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    val cache = LocalCache(app)
    val api = ApiClient(cache)

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    init {
        val snap = cache.loadSnapshot()
        _uiState.update {
            it.copy(
                isLoggedIn = cache.authToken.isNotBlank() && cache.serverUrl.isNotBlank(),
                serverUrl = cache.serverUrl,
                currentUserName = cache.currentUserName,
                themeMode = cache.themeMode,
                accentColor = cache.accentColor,
                items = snap.items,
                locations = snap.locations,
                users = snap.users,
                authors = snap.authors,
                lastSyncAt = snap.lastSyncAt
            )
        }
        if (cache.authToken.isNotBlank() && cache.serverUrl.isNotBlank()) {
            syncNow(full = false)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        cache.themeMode = mode
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setAccentColor(color: AccentColor) {
        cache.accentColor = color
        _uiState.update { it.copy(accentColor = color) }
    }

    fun setQuery(q: String) = _uiState.update { it.copy(query = q) }
    fun setOwnerFilter(ownerId: String) = _uiState.update { it.copy(ownerFilter = ownerId) }
    fun setLocationFilter(locId: String) = _uiState.update { it.copy(locationFilter = locId) }
    fun setBatchMode(enabled: Boolean) = _uiState.update { it.copy(batchMode = enabled) }
    fun setBatchLocation(locId: String?) = _uiState.update { it.copy(batchLocationId = locId) }
    fun setBatchOwner(ownerId: String?) = _uiState.update { it.copy(batchOwnerId = ownerId) }
    fun clearMessage() = _uiState.update { it.copy(message = null) }
    fun dismissDraft() = _uiState.update { it.copy(pendingDraft = null) }

    fun login(serverUrl: String, username: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, message = null) }
            try {
                val res = api.login(serverUrl, username, password)
                cache.serverUrl = serverUrl
                cache.authToken = res.token
                cache.currentUserName = res.user.displayName
                _uiState.update {
                    it.copy(
                        isLoggedIn = true,
                        serverUrl = cache.serverUrl,
                        currentUserName = res.user.displayName,
                        isOffline = false
                    )
                }
                syncNow(full = true)
            } catch (e: Exception) {
                _uiState.update { it.copy(isSyncing = false, message = e.message ?: "Login fehlgeschlagen") }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            api.logout()
            cache.clearAuth()
            _uiState.update {
                it.copy(isLoggedIn = false, currentUserName = "", message = "Abgemeldet")
            }
        }
    }

    fun syncNow(full: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true) }
            try {
                val since = if (full) null else _uiState.value.lastSyncAt.ifBlank { null }
                val syncResp = api.sync(since)
                val users = runCatching { api.listUsers() }.getOrDefault(_uiState.value.users)

                val mergedMap = if (since == null) {
                    mutableMapOf()
                } else {
                    _uiState.value.items.associateBy { it.id }.toMutableMap()
                }
                syncResp.deletedIds.forEach { mergedMap.remove(it) }
                syncResp.items.forEach { mergedMap[it.id] = it }
                val mergedItems = mergedMap.values.sortedByDescending { it.updatedAt }

                val snap = LibrarySnapshot(
                    lastSyncAt = syncResp.serverTime,
                    items = mergedItems,
                    locations = syncResp.locations,
                    users = users,
                    authors = syncResp.authors
                )
                cache.saveSnapshot(snap)
                _uiState.update {
                    it.copy(
                        items = mergedItems,
                        locations = syncResp.locations,
                        users = users,
                        authors = syncResp.authors,
                        lastSyncAt = syncResp.serverTime,
                        isOffline = false,
                        isSyncing = false
                    )
                }
            } catch (_: Exception) {
                _uiState.update { it.copy(isOffline = true, isSyncing = false) }
            }
        }
    }

    fun handleScannedBarcode(rawBarcode: String) {
        val norm = LibraryFilter.normalizeBarcode(rawBarcode)
        if (norm.length != 13 && norm.length != 10) return

        viewModelScope.launch {
            // Instant local duplicate check (works even completely offline in a bookstore!)
            val localMatches = LibraryFilter.findByBarcode(_uiState.value.items, norm)

            if (_uiState.value.batchMode) {
                if (localMatches.isNotEmpty()) {
                    val first = localMatches.first()
                    recordScan(
                        ScanOutcome(
                            barcode = norm,
                            title = first.title,
                            statusText = "Bereits vorhanden (${first.locationName.ifBlank { "Ohne Regal" }})",
                            isDuplicate = true
                        )
                    )
                    return@launch
                }
                try {
                    val lookup = api.lookupIsbn(norm)
                    if (lookup.existingItems.isNotEmpty()) {
                        val first = lookup.existingItems.first()
                        recordScan(ScanOutcome(norm, first.title, "Bereits auf Server vorhanden", isDuplicate = true))
                        return@launch
                    }
                    val title = lookup.result.title.ifBlank { "ISBN $norm" }
                    val created = api.createItem(
                        CreateItemRequestDto(
                            title = title,
                            subtitle = lookup.result.subtitle,
                            barcode = norm,
                            coverUrl = lookup.result.coverUrl,
                            locationId = _uiState.value.batchLocationId,
                            ownerId = _uiState.value.batchOwnerId,
                            book = BookDetailsDto(
                                authors = lookup.result.authors,
                                isbn10 = lookup.result.isbn10,
                                isbn13 = lookup.result.isbn13.ifBlank { norm },
                                publisher = lookup.result.publisher,
                                publishedYear = lookup.result.publishedYear,
                                pageCount = lookup.result.pageCount,
                                language = lookup.result.language,
                                seriesName = lookup.result.seriesName,
                                seriesIndex = lookup.result.seriesIndex,
                                description = lookup.result.description,
                                genre = lookup.result.genre
                            )
                        )
                    )
                    mergeLocalItem(created)
                    recordScan(ScanOutcome(norm, created.title, "Hinzugefügt"))
                } catch (e: Exception) {
                    recordScan(ScanOutcome(norm, norm, e.message ?: "Offline / Fehler", isError = true))
                }
            } else {
                // Single-scan mode: check offline first, enrich from server when online
                try {
                    val lookup = api.lookupIsbn(norm)
                    val existing = lookup.existingItems.ifEmpty { localMatches }
                    _uiState.update {
                        it.copy(pendingDraft = PendingBookDraft(norm, lookup.result, existing))
                    }
                } catch (_: Exception) {
                    if (localMatches.isNotEmpty()) {
                        _uiState.update {
                            it.copy(
                                pendingDraft = PendingBookDraft(
                                    barcode = norm,
                                    lookup = BookLookupResultDto(isbn13 = norm, title = localMatches.first().title),
                                    existing = localMatches
                                )
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(message = "Offline: ISBN $norm nicht im Cache gefunden.")
                        }
                    }
                }
            }
        }
    }

    fun saveDraft(
        title: String,
        authorsText: String,
        locationId: String?,
        ownerId: String?,
        status: String
    ) {
        val draft = _uiState.value.pendingDraft ?: return
        viewModelScope.launch {
            try {
                val authors = authorsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val created = api.createItem(
                    CreateItemRequestDto(
                        title = title.trim(),
                        subtitle = draft.lookup.subtitle,
                        barcode = draft.barcode,
                        coverUrl = draft.lookup.coverUrl,
                        locationId = locationId,
                        ownerId = ownerId,
                        status = status,
                        book = BookDetailsDto(
                            authors = authors,
                            isbn10 = draft.lookup.isbn10,
                            isbn13 = draft.lookup.isbn13.ifBlank { draft.barcode },
                            publisher = draft.lookup.publisher,
                            publishedYear = draft.lookup.publishedYear,
                            pageCount = draft.lookup.pageCount,
                            language = draft.lookup.language,
                            seriesName = draft.lookup.seriesName,
                            seriesIndex = draft.lookup.seriesIndex,
                            description = draft.lookup.description,
                            genre = draft.lookup.genre
                        )
                    )
                )
                mergeLocalItem(created)
                _uiState.update { it.copy(pendingDraft = null, message = "„${created.title}“ gespeichert") }
            } catch (e: Exception) {
                _uiState.update { it.copy(message = e.message ?: "Speichern fehlgeschlagen") }
            }
        }
    }

    fun createManualBook(
        title: String,
        authorsText: String,
        isbn: String,
        locationId: String?,
        ownerId: String?,
        tagsText: String
    ) {
        viewModelScope.launch {
            try {
                val authors = authorsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val tags = tagsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val cleanIsbn = LibraryFilter.normalizeBarcode(isbn)
                val created = api.createItem(
                    CreateItemRequestDto(
                        title = title.trim(),
                        barcode = cleanIsbn,
                        locationId = locationId,
                        ownerId = ownerId,
                        tags = tags,
                        book = BookDetailsDto(
                            authors = authors,
                            isbn13 = if (cleanIsbn.length == 13) cleanIsbn else "",
                            isbn10 = if (cleanIsbn.length == 10) cleanIsbn else ""
                        )
                    )
                )
                mergeLocalItem(created)
                _uiState.update { it.copy(message = "„${created.title}“ gespeichert") }
            } catch (e: Exception) {
                _uiState.update { it.copy(message = e.message ?: "Speichern fehlgeschlagen") }
            }
        }
    }

    fun fetchCoverForItem(itemId: String) {
        viewModelScope.launch {
            try {
                api.fetchCover(itemId)
                _uiState.update { it.copy(message = "Cover heruntergeladen") }
                syncNow(full = false)
            } catch (e: Exception) {
                _uiState.update { it.copy(message = e.message ?: "Kein Cover gefunden") }
            }
        }
    }

    fun deleteItem(itemId: String) {
        viewModelScope.launch {
            try {
                api.deleteItem(itemId)
                _uiState.update { st ->
                    val next = st.items.filterNot { it.id == itemId }
                    cache.saveSnapshot(LibrarySnapshot(st.lastSyncAt, next, st.locations, st.users, st.authors))
                    st.copy(items = next, message = "Buch gelöscht")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(message = e.message ?: "Löschen fehlgeschlagen") }
            }
        }
    }

    fun updateReadingState(itemId: String, progressStatus: String, rating: Int) {
        viewModelScope.launch {
            try {
                val newState = UserItemStateDto(progressStatus = progressStatus, rating = rating)
                api.updateState(itemId, newState)
                _uiState.update { st ->
                    val updated = st.items.map { item ->
                        if (item.id == itemId) item.copy(myState = newState) else item
                    }
                    cache.saveSnapshot(LibrarySnapshot(st.lastSyncAt, updated, st.locations, st.users, st.authors))
                    st.copy(items = updated, message = "Lesestatus aktualisiert")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(message = e.message ?: "Offline – Änderung nicht möglich") }
            }
        }
    }

    private fun mergeLocalItem(item: MediaItemDto) {
        _uiState.update { st ->
            val next = listOf(item) + st.items.filterNot { it.id == item.id }
            cache.saveSnapshot(LibrarySnapshot(st.lastSyncAt, next, st.locations, st.users, st.authors))
            st.copy(items = next)
        }
    }

    private fun recordScan(outcome: ScanOutcome) {
        _uiState.update { st ->
            st.copy(recentScans = (listOf(outcome) + st.recentScans).take(25))
        }
    }
}
