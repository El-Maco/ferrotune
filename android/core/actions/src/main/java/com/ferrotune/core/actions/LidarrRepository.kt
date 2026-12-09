package com.ferrotune.core.actions

import com.ferrotune.core.network.FerrotuneApiProvider
import com.ferrotune.core.network.apiCall
import com.ferrotune.core.network.generated.AddLidarrArtistRequest
import com.ferrotune.core.network.generated.AddLidarrArtistResponse
import com.ferrotune.core.network.generated.LidarrAlbumMonitorRequest
import com.ferrotune.core.network.generated.LidarrArtistDetailResponse
import com.ferrotune.core.network.generated.LidarrArtistMonitorRequest
import com.ferrotune.core.network.generated.LidarrCommandRequest
import com.ferrotune.core.network.generated.LidarrCommandResponse
import com.ferrotune.core.network.generated.LidarrMatchResponse
import com.ferrotune.core.network.generated.LidarrProfilesResponse
import com.ferrotune.core.network.generated.LidarrRemovalPreviewResponse
import com.ferrotune.core.network.generated.LidarrRemovalRequest
import com.ferrotune.core.network.generated.LidarrRemovalResponse
import com.ferrotune.core.network.generated.LidarrSearchResponse
import com.ferrotune.core.network.generated.LidarrStatusResponse
import com.ferrotune.core.network.generated.LidarrTestMappingRequest
import com.ferrotune.core.network.generated.LidarrTestMappingResponse
import com.ferrotune.core.network.generated.LidarrTestRequest
import com.ferrotune.core.network.generated.LidarrTestResponse
import com.ferrotune.core.network.generated.UpdateLidarrConfigRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a removal dialog is currently acting on (a local Ferrotune id). */
data class LidarrRemovalTarget(
    val entityType: String,
    val entityId: String,
    val entityName: String,
)

/** Emitted after a successful destructive Lidarr action. */
data class LidarrRemovalEvent(
    val entityType: String,
    val entityId: String,
    val localFilesRemoved: Boolean,
)

/**
 * Optional Lidarr integration. Every call is admin-gated locally as well as on
 * the server, so non-admins never trigger a request. The status is cached for
 * 30s; mutations and config changes invalidate it.
 */
@Singleton
class LidarrRepository @Inject constructor(
    private val apiProvider: FerrotuneApiProvider,
) {
    private val statusMutex = Mutex()
    private var cachedStatus: LidarrStatusResponse? = null
    private var cachedAccountKey: String? = null
    private var cachedAtMillis: Long = 0L

    private val _mutations = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val mutations: SharedFlow<Unit> = _mutations.asSharedFlow()

    private val _removals = MutableSharedFlow<LidarrRemovalEvent>(extraBufferCapacity = 8)
    val removals: SharedFlow<LidarrRemovalEvent> = _removals.asSharedFlow()

    suspend fun status(force: Boolean = false): LidarrStatusResponse? {
        val account = runCatching { apiProvider.requireAccount() }.getOrNull() ?: return null
        if (!account.isAdmin) return null
        val accountKey = "${account.userId}@${account.serverUrl}"
        statusMutex.withLock {
            val now = System.currentTimeMillis()
            if (
                !force &&
                cachedStatus != null &&
                cachedAccountKey == accountKey &&
                now - cachedAtMillis < STATUS_TTL_MS
            ) {
                return cachedStatus
            }
            val next = runCatching {
                apiCall { apiProvider.requireApi().lidarrStatus() }
            }.getOrNull()
            cachedStatus = next
            cachedAccountKey = accountKey
            cachedAtMillis = now
            return next
        }
    }

    fun clearStatus() {
        cachedStatus = null
        cachedAccountKey = null
        cachedAtMillis = 0L
    }

    suspend fun profiles(): LidarrProfilesResponse =
        apiCall { apiProvider.requireApi().lidarrProfiles() }

    suspend fun updateConfig(request: UpdateLidarrConfigRequest): LidarrStatusResponse {
        val status = apiCall { apiProvider.requireApi().updateLidarrConfig(request) }
        clearStatus()
        _mutations.tryEmit(Unit)
        return status
    }

    suspend fun test(request: LidarrTestRequest): LidarrTestResponse =
        apiCall { apiProvider.requireApi().testLidarr(request) }

    suspend fun testMapping(request: LidarrTestMappingRequest): LidarrTestMappingResponse =
        apiCall { apiProvider.requireApi().testLidarrMapping(request) }

    suspend fun search(query: String, kind: String = "all"): LidarrSearchResponse =
        apiCall { apiProvider.requireApi().searchLidarr(query = query, kind = kind) }

    suspend fun artist(foreignArtistId: String): LidarrArtistDetailResponse =
        apiCall { apiProvider.requireApi().lidarrArtist(foreignArtistId) }

    suspend fun addArtist(request: AddLidarrArtistRequest): AddLidarrArtistResponse {
        val result = apiCall { apiProvider.requireApi().addLidarrArtist(request) }
        _mutations.tryEmit(Unit)
        return result
    }

    suspend fun setArtistsMonitored(artistIds: List<Long>, monitored: Boolean) {
        apiCall {
            apiProvider.requireApi()
                .setLidarrArtistsMonitored(LidarrArtistMonitorRequest(artistIds = artistIds, monitored = monitored))
        }
        _mutations.tryEmit(Unit)
    }

    suspend fun setAlbumsMonitored(albumIds: List<Long>, monitored: Boolean) {
        apiCall {
            apiProvider.requireApi()
                .setLidarrAlbumsMonitored(LidarrAlbumMonitorRequest(albumIds = albumIds, monitored = monitored))
        }
        _mutations.tryEmit(Unit)
    }

    suspend fun command(request: LidarrCommandRequest): LidarrCommandResponse =
        apiCall { apiProvider.requireApi().lidarrCommand(request) }

    suspend fun match(entityType: String, id: String): LidarrMatchResponse =
        apiCall { apiProvider.requireApi().lidarrMatch(entityType = entityType, id = id) }

    suspend fun removalPreview(entityType: String, id: String): LidarrRemovalPreviewResponse =
        apiCall { apiProvider.requireApi().lidarrRemovalPreview(entityType = entityType, id = id) }

    suspend fun remove(request: LidarrRemovalRequest): LidarrRemovalResponse {
        val result = apiCall { apiProvider.requireApi().removeLidarrEntity(request) }
        _mutations.tryEmit(Unit)
        if (result.success) {
            _removals.tryEmit(
                LidarrRemovalEvent(
                    entityType = request.entityType.name.lowercase(),
                    entityId = request.id,
                    localFilesRemoved = request.fileAction.name != "KEEP",
                ),
            )
        }
        return result
    }

    private companion object {
        const val STATUS_TTL_MS = 30_000L
    }
}

/** App-level removal target so the dialog survives its bottom sheet closing. */
@Singleton
class LidarrUiController @Inject constructor() {
    private val _removalTarget = MutableStateFlow<LidarrRemovalTarget?>(null)
    val removalTarget: StateFlow<LidarrRemovalTarget?> = _removalTarget.asStateFlow()

    fun showRemoval(target: LidarrRemovalTarget) {
        _removalTarget.value = target
    }

    fun dismissRemoval() {
        _removalTarget.value = null
    }
}
