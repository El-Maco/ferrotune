package com.ferrotune.feature.library.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ferrotune.core.actions.LidarrRepository
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.generated.AddLidarrArtistRequest
import com.ferrotune.core.network.generated.LidarrAlbumResult
import com.ferrotune.core.network.generated.LidarrArtistDetailResponse
import com.ferrotune.core.network.generated.LidarrArtistResult
import com.ferrotune.core.network.generated.LidarrCommandKind
import com.ferrotune.core.network.generated.LidarrCommandRequest
import com.ferrotune.core.network.generated.LidarrMonitorMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LidarrSearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val artists: List<LidarrArtistResult> = emptyList(),
    val albums: List<LidarrAlbumResult> = emptyList(),
    val artistDetail: LidarrArtistDetailResponse? = null,
    val artistDetailLoading: Boolean = false,
)

@HiltViewModel
class LidarrSearchViewModel @Inject constructor(
    private val repository: LidarrRepository,
    private val messages: UserMessages,
) : ViewModel() {

    private val _state = MutableStateFlow(LidarrSearchUiState())
    val state: StateFlow<LidarrSearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            repository.mutations.collect {
                val query = _state.value.query
                if (query.length >= 2) search(query, immediate = true)
                _state.value.artistDetail?.artist?.foreignArtistId?.let { loadArtist(it) }
            }
        }
    }

    fun onQueryChanged(query: String) {
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _state.update { it.copy(loading = false, artists = emptyList(), albums = emptyList(), error = null) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(300)
            search(query.trim(), immediate = true)
        }
    }

    private fun search(query: String, immediate: Boolean) {
        if (query.trim().length < 2) return
        if (!immediate) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching { repository.search(query.trim()) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            loading = false,
                            artists = result.artists,
                            albums = result.albums,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            loading = false,
                            error = error.message ?: "Couldn't search Lidarr",
                        )
                    }
                }
        }
    }

    fun openArtist(foreignArtistId: String) {
        viewModelScope.launch { loadArtist(foreignArtistId) }
    }

    fun closeArtist() {
        _state.update { it.copy(artistDetail = null, artistDetailLoading = false) }
    }

    private suspend fun loadArtist(foreignArtistId: String) {
        _state.update { it.copy(artistDetailLoading = true) }
        runCatching { repository.artist(foreignArtistId) }
            .onSuccess { detail -> _state.update { it.copy(artistDetail = detail, artistDetailLoading = false) } }
            .onFailure {
                messages.failure("Couldn't load Lidarr artist", it)
                _state.update { it.copy(artistDetailLoading = false) }
            }
    }

    fun addRelease(album: LidarrAlbumResult) {
        viewModelScope.launch {
            runCatching {
                repository.addArtist(
                    AddLidarrArtistRequest(
                        foreignArtistId = album.foreignArtistId,
                        artistName = album.artistName,
                        monitor = LidarrMonitorMode.NONE,
                        albumsToMonitor = listOf(album.foreignAlbumId),
                        searchForMissingAlbums = true,
                    ),
                )
            }.onSuccess {
                messages.show(
                    if (it.added) "Artist added and release queued in Lidarr" else "Release monitoring enabled in Lidarr",
                )
            }.onFailure { messages.failure("Lidarr request failed", it) }
        }
    }

    fun addArtist(
        detail: LidarrArtistDetailResponse,
        mode: LidarrMonitorMode,
        selectedAlbums: List<String>,
    ) {
        viewModelScope.launch {
            runCatching {
                repository.addArtist(
                    AddLidarrArtistRequest(
                        foreignArtistId = detail.artist.foreignArtistId,
                        artistName = detail.artist.artistName,
                        monitor = if (selectedAlbums.isNotEmpty()) LidarrMonitorMode.NONE else mode,
                        albumsToMonitor = selectedAlbums,
                        searchForMissingAlbums = true,
                    ),
                )
            }.onSuccess {
                messages.show(
                    if (it.added) "${detail.artist.artistName} added to Lidarr" else "Lidarr updated",
                )
                loadArtist(detail.artist.foreignArtistId)
            }.onFailure { messages.failure("Couldn't add artist to Lidarr", it) }
        }
    }

    fun toggleAlbum(album: LidarrAlbumResult) {
        viewModelScope.launch {
            runCatching { repository.setAlbumsMonitored(listOf(album.lidarrId), !album.monitored) }
                .onSuccess {
                    messages.show(if (album.monitored) "Unmonitored in Lidarr" else "Monitoring in Lidarr")
                    _state.value.artistDetail?.artist?.foreignArtistId?.let { loadArtist(it) }
                }
                .onFailure { messages.failure("Couldn't update Lidarr", it) }
        }
    }

    fun toggleArtist(detail: LidarrArtistDetailResponse) {
        viewModelScope.launch {
            runCatching {
                repository.setArtistsMonitored(listOf(detail.artist.lidarrId), !detail.artist.monitored)
            }.onSuccess {
                messages.show(if (detail.artist.monitored) "Unmonitored artist in Lidarr" else "Monitoring artist in Lidarr")
                loadArtist(detail.artist.foreignArtistId)
            }.onFailure { messages.failure("Couldn't update Lidarr", it) }
        }
    }

    fun searchAlbum(album: LidarrAlbumResult) {
        viewModelScope.launch {
            runCatching {
                repository.command(
                    LidarrCommandRequest(
                        kind = LidarrCommandKind.ALBUM_SEARCH,
                        artistId = null,
                        albumIds = listOf(album.lidarrId),
                    ),
                )
            }.onSuccess { messages.show("Search started in Lidarr") }
                .onFailure { messages.failure("Couldn't start Lidarr search", it) }
        }
    }

    fun searchMissing(detail: LidarrArtistDetailResponse) {
        viewModelScope.launch {
            runCatching {
                repository.command(
                    LidarrCommandRequest(
                        kind = LidarrCommandKind.MISSING_ALBUM_SEARCH,
                        artistId = detail.artist.lidarrId,
                        albumIds = emptyList(),
                    ),
                )
            }.onSuccess { messages.show("Lidarr is searching for missing albums") }
                .onFailure { messages.failure("Couldn't start Lidarr search", it) }
        }
    }
}
