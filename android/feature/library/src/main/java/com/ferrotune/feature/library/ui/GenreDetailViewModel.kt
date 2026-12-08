package com.ferrotune.feature.library.ui

import com.ferrotune.core.network.sortFieldOf
import com.ferrotune.core.actions.SortOptions
import com.ferrotune.core.network.sortHasDirection
import com.ferrotune.core.network.apiValue
import com.ferrotune.core.network.SORT_PREFERENCES_TIMEOUT_MS
import com.ferrotune.core.network.waitFor
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.ferrotune.core.media.PlaybackStarter
import com.ferrotune.core.media.QueueStartSpec
import com.ferrotune.core.media.queueSort
import com.ferrotune.core.media.queueTextFilter
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.generated.SongResponse
import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.ViewSortKey
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.feature.library.data.LIBRARY_PAGE_SIZE
import com.ferrotune.feature.library.data.LibraryRepository
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.feature.library.data.SortDir
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val DEFAULT_GENRE_SONG_SORT = "name"

data class GenreDetailUiState(
    val albumCount: Long = 0,
    val songCount: Long = 0,
    val filter: String = "",
    val sort: String = DEFAULT_GENRE_SONG_SORT,
    val sortDir: SortDir = SortDir.ASC,
)

@HiltViewModel
class GenreDetailViewModel @Inject constructor(
    private val repository: LibraryRepository,
    private val sessionStarter: PlaybackStarter,
    private val viewSortPreferences: ViewSortPreferencesRepository,
    private val messages: UserMessages,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val genre: String = checkNotNull(savedStateHandle["genre"])

    private val state = MutableStateFlow(GenreDetailUiState())
    val uiState: StateFlow<GenreDetailUiState> = state.asStateFlow()

    private val filter = MutableStateFlow("")
    private val sortReady = MutableStateFlow(false)

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val songs: Flow<PagingData<SongResponse>> = combine(
        state.map { it.sort to it.sortDir }.distinctUntilChanged(),
        filter.debounce { if (it.isBlank()) 0L else 300L }.distinctUntilChanged(),
    ) { (sort, sortDir), filter -> Triple(sort, sortDir, filter) }
        .waitFor(sortReady)
        .flatMapLatest { (sort, sortDir, filter) ->
            Pager(PagingConfig(pageSize = LIBRARY_PAGE_SIZE)) {
                repository.songs(
                    genre = genre,
                    sort = sortFieldOf<SongSortField>(sort) ?: SongSortField.NAME,
                    sortDir = sortDir,
                    filter = filter.ifBlank { null },
                )
            }.flow
        }
        .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            try {
                val genreInfo = repository.genres().firstOrNull { it.value == genre }
                state.update {
                    it.copy(
                        albumCount = genreInfo?.albumCount ?: 0,
                        songCount = genreInfo?.songCount ?: 0,
                    )
                }
            } catch (_: Exception) {
                // Counts are decorative; the song list still loads.
            }
        }
        viewModelScope.launch {
            withTimeoutOrNull(SORT_PREFERENCES_TIMEOUT_MS) { viewSortPreferences.ensureLoaded() }
            val stored = viewSortPreferences.config(
                ViewSortKey.GENRE_DETAIL,
                ViewSortConfig(DEFAULT_GENRE_SONG_SORT, SortDir.ASC.apiValue),
            )
            state.update {
                it.copy(
                    sort = stored.field.takeIf { field ->
                        SortOptions.songs.any { it.key == field }
                    } ?: DEFAULT_GENRE_SONG_SORT,
                    sortDir = SortDir.fromApiValue(stored.direction) ?: SortDir.ASC,
                )
            }
            sortReady.value = true
        }
    }

    fun setFilter(value: String) {
        state.update { it.copy(filter = value) }
        filter.value = value
    }

    fun selectSort(key: String) {
        state.update { it.copy(sort = key, sortDir = SortDir.defaultFor(key)) }
        persistSort()
    }

    fun toggleSortDir() {
        state.update { it.copy(sortDir = it.sortDir.opposite()) }
        persistSort()
    }

    private fun persistSort() {
        val current = state.value
        viewModelScope.launch {
            viewSortPreferences.setSort(
                ViewSortKey.GENRE_DETAIL,
                current.sort,
                current.sortDir.apiValue,
            )
        }
    }

    /** Plays the genre as listed (filter and sort included), optionally from one song. */
    fun play(startSongId: String? = null, startIndex: Int = 0, shuffle: Boolean = false) {
        val current = state.value
        viewModelScope.launch {
            runCatching {
                sessionStarter.startQueue(
                    QueueStartSpec(
                        sourceType = "genre",
                        sourceId = genre,
                        sourceName = genre,
                        filters = queueTextFilter(current.filter),
                        sort = current.sort
                            .takeIf(::sortHasDirection)
                            ?.let { queueSort(it, current.sortDir.apiValue) }
                            ?: queueSort("name", "asc"),
                        startSongId = startSongId,
                        startIndex = startIndex,
                        shuffle = shuffle,
                    ),
                )
            }.onFailure { messages.failure("Couldn't start playback", it) }
        }
    }
}
