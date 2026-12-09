package com.ferrotune.feature.library.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.media.PlaybackStarter
import com.ferrotune.core.media.QueueStartSpec
import com.ferrotune.core.network.generated.SongResponse
import com.ferrotune.feature.library.data.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SongRadioUiState(
    val seed: SongResponse? = null,
    val similar: List<SongResponse> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class SongRadioViewModel @Inject constructor(
    private val repository: LibraryRepository,
    private val sessionStarter: PlaybackStarter,
    private val messages: UserMessages,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val seedSongId: String = checkNotNull(savedStateHandle["songId"])

    private val state = MutableStateFlow(SongRadioUiState())
    val uiState: StateFlow<SongRadioUiState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val seed = repository.song(seedSongId).song
                val similar = repository.similarSongs(seedSongId).songs
                state.update { it.copy(seed = seed, similar = similar, loading = false) }
            } catch (e: Exception) {
                state.update { it.copy(loading = false, error = e.message ?: "Failed to load radio") }
            }
        }
    }

    /**
     * Plays the radio as listed: the seed, then the similar songs on screen.
     * The server picks similar songs at random, so the queue gets these ids
     * rather than a fresh pick (web radio page).
     */
    fun play(startSongId: String? = null, shuffle: Boolean = false) {
        val current = state.value
        val ids = radioSongIds(current.seed, current.similar)
        if (ids.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                sessionStarter.startQueue(
                    QueueStartSpec(
                        sourceType = SOURCE_TYPE_SONG_RADIO,
                        sourceId = seedSongId,
                        sourceName = current.seed?.let { "${it.title} Radio" },
                        songIds = ids,
                        startSongId = startSongId,
                        startIndex = startSongId?.let { ids.indexOf(it).coerceAtLeast(0) } ?: 0,
                        shuffle = shuffle,
                    ),
                )
            }.onFailure { messages.failure("Couldn't start playback", it) }
        }
    }

    private companion object {
        const val SOURCE_TYPE_SONG_RADIO = "songRadio"
    }
}

/** The radio's queue: the seed first, then the similar songs without it. */
internal fun radioSongIds(seed: SongResponse?, similar: List<SongResponse>): List<String> =
    listOfNotNull(seed?.id) + similar.map { it.id }.filter { it != seed?.id }
