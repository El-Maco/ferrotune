package com.ferrotune.core.actions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ferrotune.core.network.generated.LidarrCommandKind
import com.ferrotune.core.network.generated.LidarrCommandRequest
import com.ferrotune.core.network.generated.LidarrFileAction
import com.ferrotune.core.network.generated.LidarrMatchResponse
import com.ferrotune.core.network.generated.LidarrRemovalPreviewResponse
import com.ferrotune.core.network.generated.LidarrRemovalRequest
import com.ferrotune.core.network.generated.LidarrStatusResponse
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Shared Lidarr state for menus, detail badges, and the removal dialog.
 * A new instance is cheap; the repository owns the network cache.
 */
@HiltViewModel
class LidarrViewModel @Inject constructor(
    private val repository: LidarrRepository,
    private val controller: LidarrUiController,
    private val messages: UserMessages,
) : ViewModel() {

    private val _status = MutableStateFlow<LidarrStatusResponse?>(null)
    val status: StateFlow<LidarrStatusResponse?> = _status.asStateFlow()

    private val _mutationVersion = MutableStateFlow(0)
    val mutationVersion: StateFlow<Int> = _mutationVersion.asStateFlow()

    private val _preview = MutableStateFlow<LidarrRemovalPreviewResponse?>(null)
    val preview: StateFlow<LidarrRemovalPreviewResponse?> = _preview.asStateFlow()

    private val _previewLoading = MutableStateFlow(false)
    val previewLoading: StateFlow<Boolean> = _previewLoading.asStateFlow()

    private val _removing = MutableStateFlow(false)
    val removing: StateFlow<Boolean> = _removing.asStateFlow()

    val removalTarget: StateFlow<LidarrRemovalTarget?> = controller.removalTarget

    /** Successful destructive changes, used by detail screens to pop. */
    val removals = repository.removals

    init {
        viewModelScope.launch { _status.value = repository.status() }
        viewModelScope.launch {
            repository.mutations.collect {
                _mutationVersion.value += 1
                _status.value = repository.status()
            }
        }
    }

    fun refreshStatus() {
        viewModelScope.launch { _status.value = repository.status(force = true) }
    }

    suspend fun match(entityType: String, entityId: String): LidarrMatchResponse? =
        runCatching { repository.match(entityType, entityId) }.getOrNull()

    fun setAlbumMonitored(albumId: Long, monitored: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setAlbumsMonitored(listOf(albumId), monitored) }
                .onSuccess {
                    messages.show(if (monitored) "Monitoring album in Lidarr" else "Unmonitored album in Lidarr")
                }
                .onFailure { messages.failure("Couldn't update Lidarr", it) }
        }
    }

    fun setArtistMonitored(artistId: Long, monitored: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setArtistsMonitored(listOf(artistId), monitored) }
                .onSuccess {
                    messages.show(if (monitored) "Monitoring artist in Lidarr" else "Unmonitored artist in Lidarr")
                }
                .onFailure { messages.failure("Couldn't update Lidarr", it) }
        }
    }

    fun searchAlbum(albumId: Long) {
        viewModelScope.launch {
            runCatching {
                repository.command(
                    LidarrCommandRequest(
                        kind = LidarrCommandKind.ALBUM_SEARCH,
                        artistId = null,
                        albumIds = listOf(albumId),
                    ),
                )
            }.onSuccess { messages.show("Search started in Lidarr") }
                .onFailure { messages.failure("Couldn't start Lidarr search", it) }
        }
    }

    fun searchArtist(artistId: Long, missing: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                repository.command(
                    LidarrCommandRequest(
                        kind = if (missing) LidarrCommandKind.MISSING_ALBUM_SEARCH else LidarrCommandKind.ARTIST_SEARCH,
                        artistId = artistId,
                        albumIds = emptyList(),
                    ),
                )
            }.onSuccess { messages.show("Search started in Lidarr") }
                .onFailure { messages.failure("Couldn't start Lidarr search", it) }
        }
    }

    fun showRemoval(entityType: String, entityId: String, entityName: String) {
        _preview.value = null
        controller.showRemoval(LidarrRemovalTarget(entityType, entityId, entityName))
    }

    fun dismissRemoval() {
        controller.dismissRemoval()
        _preview.value = null
    }

    fun loadRemovalPreview(target: LidarrRemovalTarget) {
        _previewLoading.value = true
        viewModelScope.launch {
            runCatching { repository.removalPreview(target.entityType, target.entityId) }
                .onSuccess { _preview.value = it }
                .onFailure { messages.failure("Couldn't load removal preview", it) }
            _previewLoading.value = false
        }
    }

    fun remove(
        target: LidarrRemovalTarget,
        removeFromLidarr: Boolean,
        fileAction: LidarrFileAction,
        addImportListExclusion: Boolean,
        unmonitorAlbum: Boolean,
        onDone: (Boolean) -> Unit,
    ) {
        if (_removing.value) return
        _removing.value = true
        viewModelScope.launch {
            runCatching {
                repository.remove(
                    LidarrRemovalRequest(
                        entityType = com.ferrotune.core.network.generated.LidarrRemovalEntity.valueOf(
                            target.entityType.uppercase(),
                        ),
                        id = target.entityId,
                        removeFromLidarr = removeFromLidarr,
                        fileAction = fileAction,
                        addImportListExclusion = addImportListExclusion,
                        unmonitorAlbum = unmonitorAlbum,
                    ),
                )
            }.onSuccess { result ->
                if (result.success) messages.show(result.message) else messages.error(result.message)
                if (!result.success && result.errors.isNotEmpty()) {
                    messages.error(result.errors.take(3).joinToString("\n"))
                }
                _removing.value = false
                onDone(result.success)
            }.onFailure {
                messages.failure("Lidarr removal failed", it)
                _removing.value = false
            }
        }
    }
}
