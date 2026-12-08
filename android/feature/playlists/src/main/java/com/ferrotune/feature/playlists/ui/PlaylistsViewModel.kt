package com.ferrotune.feature.playlists.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.media.PlaybackStarter
import com.ferrotune.core.media.QueueStartSpec
import com.ferrotune.core.network.SORT_ASC
import com.ferrotune.core.network.SORT_DESC
import com.ferrotune.core.network.SORT_PREFERENCES_TIMEOUT_MS
import com.ferrotune.core.network.ViewMode
import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.ViewSortKey
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.network.apiValue
import com.ferrotune.core.network.defaultSortDirection
import com.ferrotune.core.network.sortFieldOf
import com.ferrotune.core.network.waitFor
import com.ferrotune.core.network.generated.PlaylistBrowseResponse
import com.ferrotune.core.network.generated.PlaylistsSortField
import com.ferrotune.core.network.ViewModeKey
import com.ferrotune.core.network.ViewModePreferencesRepository
import com.ferrotune.core.network.generated.PlaylistInFolder
import com.ferrotune.core.network.generated.QueueSourceRequest
import com.ferrotune.core.network.generated.SmartPlaylistInfo
import com.ferrotune.core.network.mapState
import com.ferrotune.feature.playlists.data.PlaylistFolderNode
import com.ferrotune.feature.playlists.data.PlaylistRepository
import com.ferrotune.feature.playlists.data.PlaylistTree
import com.ferrotune.feature.playlists.data.buildPlaylistTree
import com.ferrotune.feature.playlists.data.folderById
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

data class PlaylistsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val serverUrl: String? = null,
    val tree: PlaylistTree = PlaylistTree(rootPlaylists = emptyList(), folders = emptyList()),
    val smartPlaylists: List<SmartPlaylistInfo> = emptyList(),
    val currentFolderId: String? = null,
    val filter: String = "",
    val sort: PlaylistsSortField = PlaylistsSortField.NAME,
    val ascending: Boolean = true,
    /** The open folder level, filtered and sorted by the server. */
    val listing: PlaylistBrowseResponse? = null,
)

/** One tile in the playlists browser grid. */
sealed interface PlaylistBrowserItem {
    val key: String

    data class Folder(val node: PlaylistFolderNode, val playlistCount: Int) : PlaylistBrowserItem {
        override val key = "folder-${node.folder.id}"
    }

    data class Playlist(val playlist: PlaylistInFolder) : PlaylistBrowserItem {
        override val key = "playlist-${playlist.id}"
    }

    data class Smart(val smartPlaylist: SmartPlaylistInfo) : PlaylistBrowserItem {
        override val key = "smart-${smartPlaylist.id}"
    }
}

/**
 * The open folder's contents as the web shows them: subfolders first, then
 * playlists and smart playlists together, filtered by name and sorted by the
 * toolbar sort on the server (`GET /api/playlists/browse`).
 */
fun PlaylistsUiState.browserItems(): List<PlaylistBrowserItem> {
    val listing = listing ?: return emptyList()
    val folders = listing.folders.mapNotNull { folder ->
        tree.folderById(folder.id)?.let { node ->
            PlaylistBrowserItem.Folder(
                node = node,
                playlistCount = node.playlists.size + smartPlaylists.count { it.folderId == node.folder.id },
            )
        }
    }
    val items = listing.items.mapNotNull { item ->
        item.playlist?.let(PlaylistBrowserItem::Playlist)
            ?: item.smartPlaylist?.let(PlaylistBrowserItem::Smart)
    }
    return folders + items
}

@OptIn(FlowPreview::class)
@HiltViewModel
class PlaylistsViewModel @Inject constructor(
    private val repository: PlaylistRepository,
    private val sessionStarter: PlaybackStarter,
    private val messages: UserMessages,
    private val viewModePreferences: ViewModePreferencesRepository,
    private val viewSortPreferences: ViewSortPreferencesRepository,
) : ViewModel() {

    private val state = MutableStateFlow(PlaylistsUiState())
    val uiState: StateFlow<PlaylistsUiState> = state.asStateFlow()

    /** Web playlists grid/list toggle, server-synced. */
    val asList: StateFlow<Boolean> = viewModePreferences.modes.mapState { it[ViewModeKey.PLAYLISTS] == ViewMode.LIST }

    private val sortReady = MutableStateFlow(false)
    private val listingReload = MutableStateFlow(0)

    init {
        load()
        viewModelScope.launch { viewModePreferences.ensureLoaded() }
        viewModelScope.launch {
            withTimeoutOrNull(SORT_PREFERENCES_TIMEOUT_MS) { viewSortPreferences.ensureLoaded() }
            val stored = viewSortPreferences.config(ViewSortKey.PLAYLISTS, DEFAULT_SORT)
            state.update {
                it.copy(
                    sort = sortFieldOf<PlaylistsSortField>(stored.field) ?: PlaylistsSortField.NAME,
                    ascending = stored.direction != SORT_DESC,
                )
            }
            sortReady.value = true
        }
        viewModelScope.launch {
            combine(
                state.map { ListingKey(it.currentFolderId, it.sort, it.ascending) }.distinctUntilChanged(),
                state.map { it.filter.trim() }.distinctUntilChanged().debounce { if (it.isEmpty()) 0L else 300L },
                listingReload,
            ) { key, filter, _ -> key to filter }
                .waitFor(sortReady)
                .collectLatest { (key, filter) -> fetchListing(key, filter) }
        }
    }

    private suspend fun fetchListing(key: ListingKey, filter: String) {
        try {
            val listing = repository.browse(
                folderId = key.folderId,
                filter = filter.ifEmpty { null },
                sort = key.sort,
                sortDir = if (key.ascending) SORT_ASC else SORT_DESC,
            )
            state.update { it.copy(listing = listing) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.update { it.copy(error = e.message ?: "Failed to load playlists") }
        }
    }

    fun setListMode(list: Boolean) {
        viewModelScope.launch {
            viewModePreferences.setMode(ViewModeKey.PLAYLISTS, if (list) ViewMode.LIST else ViewMode.GRID)
        }
    }

    fun load() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val loaded = coroutineScope {
                    val foldersDeferred = async { repository.folders() }
                    val smartDeferred = async { repository.smartPlaylists() }
                    val serverUrlDeferred = async { repository.activeServerUrl() }
                    Triple(foldersDeferred.await(), smartDeferred.await(), serverUrlDeferred.await())
                }
                val (folders, smart, serverUrl) = loaded
                state.update {
                    val tree = buildPlaylistTree(folders.folders, folders.playlists)
                    it.copy(
                        loading = false,
                        serverUrl = serverUrl,
                        tree = tree,
                        smartPlaylists = smart.smartPlaylists,
                        // Fall back to the root when the open folder disappeared.
                        currentFolderId = it.currentFolderId?.takeIf { id ->
                            tree.folderById(id) != null
                        },
                    )
                }
                listingReload.update { it + 1 }
            } catch (e: Exception) {
                state.update {
                    it.copy(loading = false, error = e.message ?: "Failed to load playlists")
                }
            }
        }
    }

    /** Opens a folder for browsing; `null` navigates back to the root. */
    fun openFolder(folderId: String?) = state.update { it.copy(currentFolderId = folderId, filter = "") }

    /** Navigates one level up from the open folder; false when already at the root. */
    fun navigateUp(): Boolean {
        val current = state.value.tree.folderById(state.value.currentFolderId) ?: return false
        openFolder(current.folder.parentId)
        return true
    }

    fun setFilter(value: String) = state.update { it.copy(filter = value) }

    fun selectSort(sort: PlaylistsSortField) {
        state.update { it.copy(sort = sort, ascending = defaultSortDirection(sort.apiValue) == SORT_ASC) }
        persistSort()
    }

    fun toggleSortDirection() {
        state.update { it.copy(ascending = !it.ascending) }
        persistSort()
    }

    private fun persistSort() {
        val current = state.value
        viewModelScope.launch {
            viewSortPreferences.setSort(
                ViewSortKey.PLAYLISTS,
                current.sort.apiValue,
                if (current.ascending) SORT_ASC else SORT_DESC,
            )
        }
    }

    fun createFolder(name: String, parentId: String? = null) = mutate("Couldn't create folder") {
        repository.createFolder(name, parentId)
    }

    fun renameFolder(folderId: String, name: String) = mutate("Couldn't rename folder") {
        repository.updateFolder(folderId, name = name)
    }

    fun moveFolder(folderId: String, parentId: String?) = mutate("Couldn't move folder") {
        repository.updateFolder(
            folderId,
            parentId = parentId?.let { JsonPrimitive(it) } ?: JsonNull,
        )
    }

    fun deleteFolder(folderId: String) = mutate("Couldn't delete folder") {
        repository.deleteFolder(folderId)
    }

    fun createPlaylist(name: String, folderId: String? = null) = mutate("Couldn't create playlist") {
        repository.createPlaylist(name = name, folderId = folderId)
    }

    fun renamePlaylist(playlistId: String, name: String) = mutate("Couldn't rename playlist") {
        repository.updatePlaylist(playlistId, name = name)
    }

    fun movePlaylist(playlistId: String, folderId: String?) = mutate("Couldn't move playlist") {
        repository.movePlaylist(playlistId, folderId)
    }

    fun deletePlaylist(playlistId: String) = mutate("Couldn't delete playlist") {
        repository.deletePlaylist(playlistId)
    }

    /**
     * Plays every playlist shown in the open folder back to back (the web
     * action bar's play/shuffle with nothing selected); the server
     * concatenates the sources and drops duplicate songs.
     */
    fun playAll(shuffle: Boolean) {
        val sources = state.value.browserItems().mapNotNull { item ->
            when (item) {
                is PlaylistBrowserItem.Playlist -> QueueSourceRequest(
                    sourceType = SOURCE_TYPE_PLAYLIST,
                    sourceId = item.playlist.id,
                )

                is PlaylistBrowserItem.Smart -> QueueSourceRequest(
                    sourceType = SOURCE_TYPE_SMART_PLAYLIST,
                    sourceId = item.smartPlaylist.id,
                )

                is PlaylistBrowserItem.Folder -> null
            }
        }
        if (sources.isEmpty()) return
        val folderName = state.value.tree.folderById(state.value.currentFolderId)?.folder?.name
        viewModelScope.launch {
            runCatching {
                sessionStarter.startQueue(
                    QueueStartSpec(
                        sourceType = "other",
                        sourceName = folderName ?: "Playlists",
                        sources = sources,
                        shuffle = shuffle,
                    ),
                )
            }.onFailure { messages.failure("Couldn't start playback", it) }
        }
    }

    private fun mutate(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { load() }
                .onFailure { messages.failure(failure, it) }
        }
    }

    private data class ListingKey(val folderId: String?, val sort: PlaylistsSortField, val ascending: Boolean)

    private companion object {
        val DEFAULT_SORT = ViewSortConfig(PlaylistsSortField.NAME.apiValue, SORT_ASC)
        const val SOURCE_TYPE_PLAYLIST = "playlist"
        const val SOURCE_TYPE_SMART_PLAYLIST = "smartPlaylist"
    }
}
