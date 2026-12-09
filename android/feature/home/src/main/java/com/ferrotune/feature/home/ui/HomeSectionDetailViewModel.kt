package com.ferrotune.feature.home.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.media.PlaybackStarter
import kotlinx.serialization.json.JsonElement
import com.ferrotune.core.media.QueueStartSpec
import com.ferrotune.core.network.KeyedViewSortKey
import com.ferrotune.core.network.SORT_PREFERENCES_TIMEOUT_MS
import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.network.select
import com.ferrotune.core.network.generated.AlbumResponse
import com.ferrotune.core.network.generated.ContinueListeningEntry
import com.ferrotune.core.network.generated.SongResponse
import com.ferrotune.feature.home.data.DEFAULT_HOME_SECTIONS
import com.ferrotune.feature.home.data.HomeLayoutPreferencesRepository
import com.ferrotune.feature.home.data.HomeRepository
import com.ferrotune.feature.home.data.HomeSectionConfig
import com.ferrotune.feature.home.data.HomeSectionData
import com.ferrotune.feature.home.data.HomeSectionLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class HomeSectionDetailUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val section: HomeSectionConfig? = null,
    val songs: List<SongResponse> = emptyList(),
    val albums: List<AlbumResponse> = emptyList(),
    val entries: List<ContinueListeningEntry> = emptyList(),
    val queueFilters: Map<String, JsonElement> = emptyMap(),
    /** The section's chosen order; null while loading or for sections without a sort. */
    val sort: ViewSortConfig? = null,
    /** Items in the whole section, when the server reports it. */
    val total: Long? = null,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
) {
    val itemCount: Int get() = songs.size + albums.size + entries.size
}

@HiltViewModel
class HomeSectionDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: HomeRepository,
    private val layoutRepository: HomeLayoutPreferencesRepository,
    private val sectionLoader: HomeSectionLoader,
    private val sessionStarter: PlaybackStarter,
    private val messages: UserMessages,
    private val viewSortPreferences: ViewSortPreferencesRepository,
) : ViewModel() {

    private val sectionId: String = checkNotNull(savedStateHandle["sectionId"]) {
        "sectionId is required"
    }

    private val state = MutableStateFlow(HomeSectionDetailUiState())
    val uiState: StateFlow<HomeSectionDetailUiState> = state.asStateFlow()

    init {
        load()
    }

    /** The first page, kept so later pages continue its seeded order. */
    private var firstPage: HomeSectionData? = null

    /** Bumped by every reload, so a page that arrives after one is dropped. */
    private var generation = 0

    fun load() {
        val loadGeneration = ++generation
        firstPage = null
        state.update { it.copy(loading = true, error = null, loadingMore = false, endReached = false) }
        viewModelScope.launch {
            try {
                layoutRepository.ensureLoaded()
                val section = layoutRepository.sections.value.firstOrNull { it.id == sectionId }
                    ?: DEFAULT_HOME_SECTIONS.firstOrNull { it.id == sectionId }
                if (section == null) {
                    state.update { it.copy(loading = false, error = "Section not found") }
                    return@launch
                }
                val sort = state.value.sort ?: homeSectionSort(section)?.let { spec ->
                    withTimeoutOrNull(SORT_PREFERENCES_TIMEOUT_MS) { viewSortPreferences.ensureLoaded() }
                    viewSortPreferences.config(KeyedViewSortKey.HOME_SECTION, section.id, spec.default)
                        .takeIf { stored -> spec.options.any { it.key == stored.field } }
                        ?: spec.default
                }
                val data = sectionLoader.load(section, size = PAGE_SIZE, sort = sort)
                if (loadGeneration != generation) return@launch
                firstPage = data
                state.update {
                    it.copy(
                        loading = false,
                        section = section,
                        sort = sort,
                        songs = data.songs,
                        albums = data.albums,
                        entries = data.entries,
                        queueFilters = data.queueFilters,
                        total = data.total,
                        endReached = data.isLastPage(loaded = data.itemCount, requested = PAGE_SIZE),
                    )
                }
            } catch (e: Exception) {
                if (loadGeneration != generation) return@launch
                state.update {
                    it.copy(loading = false, error = e.message ?: "Failed to load section")
                }
            }
        }
    }

    /** Loads the next page; the screen calls it as the list nears its end. */
    fun loadMore() {
        val current = state.value
        val section = current.section ?: return
        val first = firstPage ?: return
        if (current.loading || current.loadingMore || current.endReached || current.error != null) return
        val loadGeneration = generation
        state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            try {
                val page = sectionLoader.load(
                    section,
                    size = PAGE_SIZE,
                    sort = current.sort,
                    offset = current.itemCount.toLong(),
                    first = first,
                )
                if (loadGeneration != generation) return@launch
                state.update {
                    val loaded = it.itemCount + page.itemCount
                    it.copy(
                        loadingMore = false,
                        songs = it.songs + page.songs,
                        albums = it.albums + page.albums,
                        entries = it.entries + page.entries,
                        total = page.total ?: it.total,
                        endReached = page.isLastPage(loaded = loaded, requested = PAGE_SIZE),
                    )
                }
            } catch (e: Exception) {
                if (loadGeneration != generation) return@launch
                // Keep what is loaded; scrolling back to the end retries.
                state.update { it.copy(loadingMore = false) }
                messages.failure("Couldn't load more", e)
            }
        }
    }

    /** Picks a sort field: a new one starts in its default direction, the active one flips. */
    fun selectSort(field: String) {
        val current = state.value
        val section = current.section ?: return
        val spec = homeSectionSort(section) ?: return
        val next = (current.sort ?: spec.default).select(field)
        state.update { it.copy(sort = next) }
        viewModelScope.launch {
            viewSortPreferences.setSort(KeyedViewSortKey.HOME_SECTION, section.id, next, spec.default)
        }
        load()
    }

    fun playAll(shuffle: Boolean) {
        val current = state.value
        val section = current.section ?: return
        startQueue(homeSectionQueueSpec(section, shuffle, current.queueFilters, current.sort))
    }

    fun playSong(song: SongResponse, position: Int) {
        val current = state.value
        val section = current.section ?: return
        startQueue(homeSectionSongQueueSpec(section, current.queueFilters, song.id, position, current.sort))
    }

    fun playAlbum(album: AlbumResponse) {
        startQueue(
            QueueStartSpec(
                sourceType = "album",
                sourceId = album.id,
                sourceName = album.name,
            ),
        )
    }

    fun playEntry(entry: ContinueListeningEntry) {
        val spec = when (entry.type) {
            "album" -> QueueStartSpec(
                sourceType = "album",
                sourceId = entry.album?.id,
                sourceName = entry.album?.name,
            )

            "playlist", "smartPlaylist" -> QueueStartSpec(
                sourceType = entry.type,
                sourceId = entry.playlist?.id,
                sourceName = entry.playlist?.name,
            )

            else -> QueueStartSpec(
                sourceType = entry.source?.sourceType ?: entry.type,
                sourceId = entry.source?.id,
                sourceName = entry.source?.name,
            )
        }
        startQueue(spec)
    }

    private fun startQueue(spec: QueueStartSpec) {
        viewModelScope.launch {
            runCatching { sessionStarter.startQueue(spec) }
                .onFailure { messages.failure("Couldn't start playback", it) }
        }
    }

    companion object {
        const val PAGE_SIZE = 100L
    }
}

private val HomeSectionData.itemCount: Int get() = songs.size + albums.size + entries.size

/** Whether [this] page ends the section: a short page, or everything the server counts. */
private fun HomeSectionData.isLastPage(loaded: Int, requested: Long): Boolean =
    itemCount < requested || (total != null && loaded >= total)
