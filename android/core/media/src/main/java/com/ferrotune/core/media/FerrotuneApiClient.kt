package com.ferrotune.core.media

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit

/**
 * Session configuration for connecting to the Ferrotune server.
 */
data class SessionConfig(
    val serverUrl: String,
    val username: String? = null,
    val sessionToken: String? = null,
    val sessionExpiresAt: String? = null,
    val sessionId: String? = null,
    val clientId: String? = null,
)

/**
 * Playback settings that affect how tracks are prepared.
 */
/** Applies playback settings to the live engine; implemented by PlaybackRepository. */
interface PlaybackSettingsApplier {
    suspend fun applySettings(settings: PlaybackSettings)
}

data class PlaybackSettings(
    val replayGainMode: String = "disabled",
    val replayGainOffset: Float = 0f,
    val scrobbleThreshold: Float = 0.5f,
    val transcodingEnabled: Boolean = false,
    val transcodingBitrate: Int = 128,
    val progressBarStyle: String = "waveform",
)

/**
 * Parsed song data from server queue window response.
 */
data class QueueSong(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverArt: String?,
    val coverArtData: String?,
    val duration: Int,
    val computedReplayGainTrackGain: Float?,
    val originalReplayGainTrackGain: Float?,
    val starred: String? = null,
    val artistId: String? = null,
    val albumId: String? = null,
    val likeCount: Int = 0,
    val lastLiked: String? = null,
)

/**
 * A single entry in a queue window.
 */
data class QueueWindowEntry(
    val entryId: String,
    val position: Int,
    val song: QueueSong,
)

/**
 * Queue window returned by the server.
 */
data class QueueWindow(
    val offset: Int,
    val songs: List<QueueWindowEntry>,
)

/**
 * Response from GET /api/queue/current-window.
 */
data class GetQueueResponse(
    val sourceType: String? = null,
    val sourceId: String? = null,
    val sourceName: String? = null,
    val totalCount: Int,
    val currentIndex: Int,
    val positionMs: Long,
    val isShuffled: Boolean,
    val repeatMode: String,
    val window: QueueWindow,
    /** Optimistic concurrency version — incremented on each queue mutation. */
    val version: Long = 0,
)

/**
 * Response from POST /api/queue/position, /shuffle, /repeat.
 */
data class QueueSuccessResponse(
    val success: Boolean,
    val newIndex: Int? = null,
    val totalCount: Int? = null,
)

/**
 * HTTP client for communicating with the Ferrotune server API.
 * Uses OkHttp (already available via ExoPlayer/Media3 dependency).
 */
class FerrotuneApiClient {

    companion object {
        private const val TAG = "FerrotuneApiClient"
        private const val CLIENT_NAME = "ferrotune-mobile"
        private const val API_VERSION = "1.16.1"
        // Session stream keep-alive interval asked of the server; it allows
        // up to 240 s, under Envoy's 5-minute stream idle timeout.
        private const val SSE_KEEP_ALIVE_SECS = 240L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Server URL tokens live for 4 hours; refresh well before expiry. */
        private const val URL_TOKEN_TTL_MS = 3L * 60L * 60L * 1000L
        private const val URL_TOKEN_REFRESH_MARGIN_MS = 10L * 60L * 1000L
    }

    @Volatile
    private var mediaUrlToken: String? = null

    @Volatile
    private var mediaUrlTokenExpiresAtMs: Long = 0L

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var sessionConfig: SessionConfig? = null

    fun setSessionConfig(config: SessionConfig) {
        Log.d(TAG, "Session configured: serverUrl=${config.serverUrl}, " +
            "username=${config.username}, hasSessionToken=${config.sessionToken != null}, " +
            "hasSessionExpiresAt=${config.sessionExpiresAt != null}, sessionId=${config.sessionId}")
        NativeAudioLogger.info(
            TAG,
            "api_session_configured",
            "Ferrotune API session configured",
            mapOf(
                "serverUrl" to config.serverUrl,
                "username" to config.username,
                "hasSessionToken" to (config.sessionToken != null),
                "hasSessionExpiresAt" to (config.sessionExpiresAt != null),
                "sessionId" to config.sessionId,
                "clientId" to config.clientId,
            ),
        )
        sessionConfig = config
    }

    fun clearSessionConfig() {
        NativeAudioLogger.info(TAG, "api_session_cleared", "Ferrotune API session config cleared")
        sessionConfig = null
    }

    fun hasSessionConfig(): Boolean = sessionConfig != null

    fun getSessionConfigSnapshot(): SessionConfig? = sessionConfig

    fun getClientId(): String? = sessionConfig?.clientId

    fun currentSessionId(): String? = sessionConfig?.sessionId

    fun updateSessionId(sessionId: String) {
        val config = sessionConfig
        if (config != null) {
            Log.d(TAG, "Updating sessionId: ${config.sessionId} -> $sessionId")
            NativeAudioLogger.info(
                TAG,
                "api_session_id_updated",
                "Ferrotune API session id updated",
                mapOf("oldSessionId" to config.sessionId, "newSessionId" to sessionId),
            )
            sessionConfig = config.copy(sessionId = sessionId)
        } else {
            Log.w(TAG, "updateSessionId called but no session config set yet")
            NativeAudioLogger.warn(TAG, "api_session_id_update_ignored", "updateSessionId called without session config")
        }
    }

    private fun getConfig(): SessionConfig {
        return sessionConfig ?: throw IllegalStateException("Session not configured - call initSession first")
    }

    /**
     * Build non-auth query parameters for URLs (streaming, cover art).
     * Auth is sent via HTTP headers instead of query params to avoid
     * credentials leaking into logs, proxies, and cache keys.
     */
    private fun appendCommonParams(uriBuilder: Uri.Builder) {
        uriBuilder.appendQueryParameter("v", API_VERSION)
        uriBuilder.appendQueryParameter("c", CLIENT_NAME)
    }

    /**
    * Return auth headers for HTTP requests.
     * Used by ExoPlayer's data source factory for streaming/cover art.
     */
    fun getAuthHeaders(): Map<String, String> {
        val config = getConfig()
        return if (config.sessionToken != null) {
            mapOf("Authorization" to "Bearer ${config.sessionToken}")
        } else {
            emptyMap()
        }
    }

    /**
     * Build a streaming URL for a song.
     */
    fun buildStreamUrl(songId: String, settings: PlaybackSettings, timeOffsetMs: Long = 0): String {
        val config = getConfig()
        val uriBuilder = Uri.parse("${config.serverUrl}/api/stream").buildUpon()
        appendCommonParams(uriBuilder)
        uriBuilder.appendQueryParameter("id", songId)
        if (settings.transcodingEnabled) {
            uriBuilder.appendQueryParameter("maxBitRate", settings.transcodingBitrate.toString())
            uriBuilder.appendQueryParameter("format", "opus")
        }
        if (timeOffsetMs > 0) {
            // Millisecond precision with an accurate server-side seek, so a
            // reload resumes exactly where playback was.
            uriBuilder.appendQueryParameter("timeOffset", formatTimeOffsetSeconds(timeOffsetMs))
            uriBuilder.appendQueryParameter("seekMode", "accurate")
        }
        // Every queue window builds ~100 of these; only seek reloads are worth a
        // diagnostics line (writing them all cost flash writes and CPU).
        if (timeOffsetMs > 0) {
            NativeAudioLogger.debug(
                TAG,
                "stream_url_built",
                "Built native stream URL metadata",
                mapOf(
                    "songId" to songId,
                    "transcoding" to settings.transcodingEnabled,
                    "bitrate" to settings.transcodingBitrate,
                    "format" to if (settings.transcodingEnabled) "opus" else null,
                    "timeOffsetMs" to timeOffsetMs,
                    "hasAuthHeader" to (config.sessionToken != null),
                ),
            )
        }
        return uriBuilder.build().toString()
    }

    /**
     * Build a cover art URL for a song.
     */
    fun buildCoverArtUrl(coverArtId: String, size: Int = 1024): String {
        val config = getConfig()
        val uriBuilder = Uri.parse("${config.serverUrl}/api/cover-art").buildUpon()
        appendCommonParams(uriBuilder)
        uriBuilder.appendQueryParameter("id", coverArtId)
        uriBuilder.appendQueryParameter("size", size.toString())
        return uriBuilder.build().toString()
    }

    /**
     * Fetch a media-scoped URL token so URLs handed to external players (e.g.
     * the Cast receiver) can authenticate without a Bearer header. Cached
     * until shortly before expiry; returns null when no session is available.
     */
    fun ensureMediaUrlToken(forceRefresh: Boolean = false): String? {
        val config = getConfig()
        if (config.serverUrl.isBlank() || config.sessionToken == null) return null
        val now = System.currentTimeMillis()
        val cached = mediaUrlToken
        if (!forceRefresh && cached != null && mediaUrlTokenExpiresAtMs - now > URL_TOKEN_REFRESH_MARGIN_MS) {
            return cached
        }
        return try {
            val body = JSONObject().put("scope", "media").toString()
            val request = Request.Builder()
                .url(buildApiUrl("/api/auth/url-token"))
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .also { addAuthHeaders(it) }
                .build()
            executeRequest(request) { responseBody ->
                val token = JSONObject(responseBody).getString("urlToken")
                mediaUrlToken = token
                mediaUrlTokenExpiresAtMs = now + URL_TOKEN_TTL_MS
                token
            }
        } catch (e: Exception) {
            NativeAudioLogger.warn(
                TAG,
                "url_token_failed",
                "Failed to fetch media URL token",
                throwable = e,
            )
            null
        }
    }

    /**
     * Build a stream URL for an external player (Cast), authenticating via the
     * media URL token query parameter.
     */
    fun buildCastStreamUrl(
        songId: String,
        settings: PlaybackSettings,
        urlToken: String?,
    ): String = appendUrlToken(buildStreamUrl(songId, settings), urlToken)

    /**
     * Build a cover art URL for an external player (Cast), authenticating via
     * the media URL token query parameter.
     */
    fun buildCastCoverArtUrl(
        coverArtId: String,
        size: Int,
        urlToken: String?,
    ): String = appendUrlToken(buildCoverArtUrl(coverArtId, size), urlToken)

    /**
     * Build a stream URL for offline download.
     *
     * Unlike [buildStreamUrl], this honors the user's download-quality settings
     * (independent of the streaming transcoding settings). When [format] is
     * "opus", the URL carries `format=opus` and `maxBitRate=<maxBitRate>` so
     * the backend serves a single complete transcoded Opus file. When
     * [format] is "original", no transcoding parameters are appended and the
     * backend serves the source file as-is.
     */
    fun buildDownloadStreamUrl(songId: String, format: String, maxBitRate: Int?): String {
        val config = getConfig()
        val uriBuilder = Uri.parse("${config.serverUrl}/api/stream").buildUpon()
        appendCommonParams(uriBuilder)
        uriBuilder.appendQueryParameter("id", songId)
        if (format.lowercase() == "opus" && maxBitRate != null) {
            uriBuilder.appendQueryParameter("maxBitRate", maxBitRate.toString())
            uriBuilder.appendQueryParameter("format", "opus")
        }
        NativeAudioLogger.debug(
            TAG,
            "download_stream_url_built",
            "Built download stream URL metadata",
            mapOf(
                "songId" to songId,
                "format" to format,
                "maxBitRate" to maxBitRate,
                "hasAuthHeader" to (config.sessionToken != null),
            ),
        )
        return uriBuilder.build().toString()
    }

    /**
    * Add auth headers for JSON API calls.
     */
    private fun addAuthHeaders(
        requestBuilder: Request.Builder,
        config: SessionConfig = getConfig(),
    ) {
        if (config.sessionToken != null) {
            requestBuilder.addHeader("Authorization", "Bearer ${config.sessionToken}")
        }
    }

    /**
    * Build a URL for API calls.
     */
    private fun buildApiUrl(
        path: String,
        queryParams: Map<String, String> = emptyMap(),
        config: SessionConfig = getConfig(),
    ): String {
        val uriBuilder = Uri.parse("${config.serverUrl}$path").buildUpon()
        queryParams.forEach { (k, v) -> uriBuilder.appendQueryParameter(k, v) }
        return uriBuilder.build().toString()
    }

    /**
     * GET /api/queue/current-window?radius=N
     */
    fun getQueueWindow(radius: Int = 20): GetQueueResponse {
        val config = getConfig()
        val params = mutableMapOf("radius" to radius.toString())
        config.sessionId?.let { params["sessionId"] = it }
        val url = buildApiUrl("/api/queue/current-window", params)
        val request = Request.Builder().url(url).get().also { addAuthHeaders(it) }.build()
        return executeRequest(request) { body -> parseGetQueueResponse(JSONObject(body)) }
    }

    /**
     * GET /api/queue?offset=N&limit=M: the queue entries at display positions
     * offset until offset + limit, plus the queue's current index and totals.
     */
    fun getQueueRange(offset: Int, limit: Int): GetQueueResponse {
        val config = getConfig()
        val params = mutableMapOf(
            "offset" to offset.coerceAtLeast(0).toString(),
            "limit" to limit.coerceAtLeast(0).toString(),
        )
        config.sessionId?.let { params["sessionId"] = it }
        val url = buildApiUrl("/api/queue", params)
        val request = Request.Builder().url(url).get().also { addAuthHeaders(it) }.build()
        return executeRequest(request) { body -> parseGetQueueResponse(JSONObject(body)) }
    }

    /**
     * POST /api/queue/position
     */
    fun updatePosition(currentIndex: Int, positionMs: Long, reshuffle: Boolean = false): QueueSuccessResponse {
        val json = JSONObject().apply {
            put("currentIndex", currentIndex)
            put("positionMs", positionMs)
            put("reshuffle", reshuffle)
            val config = getConfig()
            config.sessionId?.let { put("sessionId", it) }
            config.clientId?.let { put("clientId", it) }
        }
        val url = buildApiUrl("/api/queue/position")
        val request = Request.Builder()
            .url(url)
            .post(json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it) }
            .build()
        return executeRequest(request) { body ->
            val obj = JSONObject(body)
            QueueSuccessResponse(
                success = obj.optBoolean("success", true),
                newIndex = if (obj.has("newIndex")) obj.getInt("newIndex") else null,
                totalCount = if (obj.has("totalCount")) obj.getInt("totalCount") else null,
            )
        }
    }

    /**
     * POST /api/queue/shuffle
     */
    fun toggleShuffle(enabled: Boolean): QueueSuccessResponse {
        val json = JSONObject().apply {
            put("enabled", enabled)
            getConfig().sessionId?.let { put("sessionId", it) }
        }
        val url = buildApiUrl("/api/queue/shuffle")
        val request = Request.Builder()
            .url(url)
            .post(json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it) }
            .build()
        return executeRequest(request) { body ->
            val obj = JSONObject(body)
            QueueSuccessResponse(
                success = obj.optBoolean("success", true),
                newIndex = if (obj.has("newIndex")) obj.getInt("newIndex") else null,
                totalCount = if (obj.has("totalCount")) obj.getInt("totalCount") else null,
            )
        }
    }

    /**
     * POST /api/queue/repeat
     */
    fun setRepeatMode(mode: String): QueueSuccessResponse {
        val json = JSONObject().apply {
            put("mode", mode)
            getConfig().sessionId?.let { put("sessionId", it) }
        }
        val url = buildApiUrl("/api/queue/repeat")
        val request = Request.Builder()
            .url(url)
            .post(json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it) }
            .build()
        return executeRequest(request) { body ->
            val obj = JSONObject(body)
            QueueSuccessResponse(
                success = obj.optBoolean("success", true),
            )
        }
    }

    /** Posts a [PlayReport] body and returns the HTTP status. */
    fun postPlayReport(path: String, body: String, config: SessionConfig): Int {
        val request = Request.Builder()
            .url(buildApiUrl(path, config = config))
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it, config) }
            .build()
        return httpClient.newCall(request).execute().use { it.code }
    }

    /**
     * POST /api/sessions/:id/heartbeat
     * Sends playback state to the server so followers see correct is_playing.
     */
    fun sendHeartbeat(
        isPlaying: Boolean,
        currentIndex: Int? = null,
        positionMs: Long? = null,
        currentSongId: String? = null,
        currentSongTitle: String? = null,
        currentSongArtist: String? = null,
    ) {
        val config = getConfig()
        val sessionId = config.sessionId ?: return
        val json = JSONObject().apply {
            config.clientId?.let { put("clientId", it) }
            put("isPlaying", isPlaying)
            if (currentIndex != null) put("currentIndex", currentIndex)
            if (positionMs != null) put("positionMs", positionMs)
            if (currentSongId != null) put("currentSongId", currentSongId)
            if (currentSongTitle != null) put("currentSongTitle", currentSongTitle)
            if (currentSongArtist != null) put("currentSongArtist", currentSongArtist)
        }
        val url = buildApiUrl("/api/sessions/$sessionId/heartbeat")
        val request = Request.Builder()
            .url(url)
            .post(json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it) }
            .build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Heartbeat failed: ${response.code}")
                    NativeAudioLogger.warn(
                        TAG,
                        "heartbeat_failed",
                        "Playback heartbeat failed",
                        mapOf(
                            "sessionId" to sessionId,
                            "httpStatus" to response.code,
                            "currentIndex" to currentIndex,
                            "positionMs" to positionMs,
                            "currentSongId" to currentSongId,
                        ),
                    )
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Heartbeat network error", e)
            NativeAudioLogger.warn(
                TAG,
                "heartbeat_network_error",
                "Playback heartbeat network error",
                mapOf(
                    "sessionId" to sessionId,
                    "currentIndex" to currentIndex,
                    "positionMs" to positionMs,
                    "currentSongId" to currentSongId,
                ),
                e,
            )
        }
    }

    /**
     * DELETE /api/sessions/:id/clients/:clientId.
     *
     * Explicitly disconnect this client from the session so the server removes
     * it from the connected-clients list immediately, instead of waiting for
     * the ~90s heartbeat grace period to elapse after the SSE stream drops.
     *
     * Best-effort fire-and-forget during service teardown.
     */
    fun disconnectClient(config: SessionConfig? = sessionConfig) {
        config ?: return
        val sessionId = config.sessionId ?: return
        val clientId = config.clientId ?: return
        val encodedSessionId = Uri.encode(sessionId)
        val encodedClientId = Uri.encode(clientId)
        val url = buildApiUrl(
            "/api/sessions/$encodedSessionId/clients/$encodedClientId",
            mapOf("clientId" to clientId),
            config,
        )
        val request = Request.Builder()
            .url(url)
            .delete()
            .also { addAuthHeaders(it, config) }
            .build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "disconnectClient failed: ${response.code}")
                    NativeAudioLogger.warn(
                        TAG,
                        "disconnect_client_failed",
                        "Session client disconnect failed",
                        mapOf(
                            "sessionId" to sessionId,
                            "clientId" to clientId,
                            "httpStatus" to response.code,
                        ),
                    )
                } else {
                    NativeAudioLogger.info(
                        TAG,
                        "disconnect_client_succeeded",
                        "Session client disconnected",
                        mapOf(
                            "sessionId" to sessionId,
                            "clientId" to clientId,
                        ),
                    )
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "disconnectClient network error", e)
            NativeAudioLogger.warn(
                TAG,
                "disconnect_client_network_error",
                "Session client disconnect network error",
                mapOf(
                    "sessionId" to sessionId,
                    "clientId" to clientId,
                ),
                e,
            )
        }
    }

    /**
     * POST /api/sessions/:id/command with action=takeOver.
     * Used by native media controls when the WebView is not initiating playback.
     */
    fun takeOver(positionMs: Long? = null, currentIndex: Int? = null) {
        val config = sessionConfig ?: return
        val sessionId = config.sessionId ?: return
        val clientId = config.clientId ?: return
        val json = JSONObject().apply {
            put("action", "takeOver")
            put("clientName", "ferrotune-mobile")
            put("clientId", clientId)
            if (positionMs != null) put("positionMs", positionMs)
            if (currentIndex != null) put("currentIndex", currentIndex)
        }
        val url = buildApiUrl("/api/sessions/$sessionId/command")
        val request = Request.Builder()
            .url(url)
            .post(json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it) }
            .build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "takeOver failed: ${response.code}")
                    NativeAudioLogger.warn(
                        TAG,
                        "takeover_failed",
                        "Session takeOver command failed",
                        mapOf(
                            "sessionId" to sessionId,
                            "clientId" to clientId,
                            "httpStatus" to response.code,
                            "positionMs" to positionMs,
                            "currentIndex" to currentIndex,
                        ),
                    )
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "takeOver network error", e)
            NativeAudioLogger.warn(
                TAG,
                "takeover_network_error",
                "Session takeOver network error",
                mapOf(
                    "sessionId" to sessionId,
                    "clientId" to clientId,
                    "positionMs" to positionMs,
                    "currentIndex" to currentIndex,
                ),
                e,
            )
        }
    }

    private fun <T> executeRequest(request: Request, parser: (String) -> T): T {
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                NativeAudioLogger.warn(
                    TAG,
                    "api_request_failed",
                    "Ferrotune API request failed",
                    mapOf(
                        "method" to request.method,
                        "path" to request.url.encodedPath,
                        "httpStatus" to response.code,
                        "message" to response.message,
                    ),
                )
                throw IOException("API request failed: ${response.code} ${response.message} for ${request.url}")
            }
            val body = response.body.string()
            return parser(body)
        }
    }

    private fun parseGetQueueResponse(json: JSONObject): GetQueueResponse {
        val windowJson = json.getJSONObject("window")
        val songsArray = windowJson.getJSONArray("songs")
        val songs = mutableListOf<QueueWindowEntry>()
        for (i in 0 until songsArray.length()) {
            val entry = songsArray.getJSONObject(i)
            val songJson = entry.getJSONObject("song")
            songs.add(QueueWindowEntry(
                entryId = entry.getString("entryId"),
                position = entry.getInt("position"),
                song = parseSong(songJson),
            ))
        }
        val sourceJson = json.optJSONObject("source")
        return GetQueueResponse(
            sourceType = sourceJson?.optNullableString("type")?.ifEmpty { null },
            sourceId = sourceJson?.optNullableString("id")?.ifEmpty { null },
            sourceName = sourceJson?.optNullableString("name")?.ifEmpty { null },
            totalCount = json.getInt("totalCount"),
            currentIndex = json.getInt("currentIndex"),
            positionMs = json.optLong("positionMs", 0),
            isShuffled = json.optBoolean("isShuffled", false),
            repeatMode = json.optString("repeatMode", "off"),
            window = QueueWindow(
                offset = windowJson.getInt("offset"),
                songs = songs,
            ),
            version = json.optLong("version", 0),
        )
    }

    private fun parseSong(json: JSONObject): QueueSong {
        return QueueSong(
            id = json.getString("id"),
            title = json.optString("title", "Unknown"),
            artist = json.optString("artist", "Unknown Artist"),
            album = json.optString("album", "Unknown Album"),
            coverArt = json.optString("coverArt").ifEmpty { null },
            coverArtData = json.optString("coverArtData").ifEmpty { null },
            duration = json.optInt("duration", 0),
            computedReplayGainTrackGain = if (json.has("computedReplayGainTrackGain") && !json.isNull("computedReplayGainTrackGain"))
                json.getDouble("computedReplayGainTrackGain").toFloat() else null,
            originalReplayGainTrackGain = if (json.has("originalReplayGainTrackGain") && !json.isNull("originalReplayGainTrackGain"))
                json.getDouble("originalReplayGainTrackGain").toFloat() else null,
            starred = json.optString("starred").ifEmpty { null },
            artistId = json.optNullableString("artistId"),
            albumId = json.optNullableString("albumId"),
            likeCount = json.optInt("likeCount", 0),
            lastLiked = json.optNullableString("lastLiked"),
        )
    }

    /**
     * Convert a QueueSong to a TrackInfo with computed ReplayGain and URLs.
     */
    fun songToTrackInfo(song: QueueSong, settings: PlaybackSettings): TrackInfo {
        val replayGainDb = computeReplayGainDb(song, settings)
        return TrackInfo(
            id = song.id,
            url = buildStreamUrl(song.id, settings),
            title = song.title,
            artist = song.artist,
            album = song.album,
            coverArtUrl = song.coverArt?.let { buildCoverArtUrl(it) },
            coverArtData = song.coverArtData,
            durationMs = song.duration.toLong() * 1000,
            replayGainDb = replayGainDb,
            starred = song.starred,
            artistId = song.artistId,
            albumId = song.albumId,
            likeCount = song.likeCount,
            lastLiked = song.lastLiked,
        )
    }

    /**
     * Compute ReplayGain dB value from song data and user settings.
     * Same logic as JS: computed preferred → original fallback → 0, plus offset.
     */
    fun computeReplayGainDb(song: QueueSong, settings: PlaybackSettings): Float? {
        if (settings.replayGainMode == "disabled") return null
        val trackGain = if (settings.replayGainMode == "original") {
            song.originalReplayGainTrackGain ?: 0f
        } else {
            song.computedReplayGainTrackGain
                ?: song.originalReplayGainTrackGain
                ?: 0f
        }
        return trackGain + settings.replayGainOffset
    }

    /**
     * Upload sanitized native-audio diagnostics (gzipped) in response to a
     * server request on the session stream.
     */
    fun uploadDiagnostics(requestId: String, maxBytes: Long?): Boolean {
        val config = getConfig()
        val sessionId = config.sessionId ?: return false
        val clientId = config.clientId ?: return false
        val payload = NativeAudioLogger.gzippedDiagnosticsPayload(requestId, clientId, maxBytes)
        val url = buildApiUrl("/api/sessions/$sessionId/diagnostics/$requestId")
        val request = Request.Builder()
            .url(url)
            .header("Content-Encoding", "gzip")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .also { addAuthHeaders(it) }
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Diagnostics upload failed: ${response.code}")
                    NativeAudioLogger.warn(
                        TAG,
                        "diagnostics_upload_failed",
                        "Diagnostics upload failed",
                        mapOf("requestId" to requestId, "httpStatus" to response.code),
                    )
                    false
                } else {
                    NativeAudioLogger.info(
                        TAG,
                        "diagnostics_uploaded",
                        "Diagnostics uploaded to server",
                        mapOf("requestId" to requestId),
                    )
                    true
                }
            }
        } catch (exception: Exception) {
            Log.w(TAG, "Diagnostics upload failed", exception)
            NativeAudioLogger.warn(
                TAG,
                "diagnostics_upload_failed",
                "Diagnostics upload failed",
                mapOf("requestId" to requestId),
                exception,
            )
            false
        }
    }

    // =========================================================================
    // SSE — real-time session events
    // =========================================================================

    // The server's default 15 s keep-alive would wake the radio four times a
    // minute while playing. A connection a carrier NAT silently dropped shows
    // up as no keep-alive within the read timeout, and is then reconnected.
    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(SSE_KEEP_ALIVE_SECS * 5 / 2, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var currentEventSource: EventSource? = null
    private val sseConnectionGeneration = SseConnectionGeneration()

    fun isSSEActive(): Boolean = currentEventSource != null

    /**
     * Connect to the SSE stream for the configured session.
     * Delivers parsed [SessionEvent]s to [listener].
     * Call [disconnectSSE] to close.
     */
    fun connectSSE(listener: SessionEventListener) {
        val config = getConfig()
        val sessionId = config.sessionId ?: run {
            Log.w(TAG, "connectSSE: no sessionId configured, skipping")
            NativeAudioLogger.warn(TAG, "sse_connect_skipped", "connectSSE skipped: no sessionId configured")
            return
        }

        // Invalidate the previous listener before cancelling it. OkHttp reports
        // cancellation through onFailure/onClosed; without a generation gate,
        // that stale callback can mark the replacement disconnected and start
        // another competing reconnect loop.
        val generation = sseConnectionGeneration.advance()
        val previousEventSource = currentEventSource
        currentEventSource = null
        previousEventSource?.cancel()

        var sseUrl = buildApiUrl("/api/sessions/$sessionId/events")
        // Append clientId and clientName as query params for client registration
        val separator = if (sseUrl.contains("?")) "&" else "?"
        val params = mutableListOf<String>()
        config.clientId?.let { params.add("clientId=${java.net.URLEncoder.encode(it, "UTF-8")}") }
        params.add("clientName=ferrotune-mobile")
        params.add("keepAliveSecs=$SSE_KEEP_ALIVE_SECS")
        sseUrl += separator + params.joinToString("&")

        val request = Request.Builder().url(sseUrl).get().also { addAuthHeaders(it) }.build()

        val factory = EventSources.createFactory(sseClient)
        val connectionStartedAtElapsedRealtimeMs = SystemClock.elapsedRealtime()
        val connectionOpenedAtElapsedRealtimeMs = AtomicLong(0L)
        val disconnectDelivered = AtomicBoolean(false)
        currentEventSource = factory.newEventSource(request, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                if (!sseConnectionGeneration.isCurrent(generation)) return
                val openedAtElapsedRealtimeMs = SystemClock.elapsedRealtime()
                connectionOpenedAtElapsedRealtimeMs.set(openedAtElapsedRealtimeMs)
                Log.d(TAG, "SSE connected for session $sessionId")
                NativeAudioLogger.info(
                    TAG,
                    "sse_open",
                    "SSE connected",
                    mapOf(
                        "sessionId" to sessionId,
                        "httpStatus" to response.code,
                        "connectionGeneration" to generation,
                        "connectDurationMs" to
                            (openedAtElapsedRealtimeMs - connectionStartedAtElapsedRealtimeMs),
                    ),
                )
                listener.onConnected()
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (!sseConnectionGeneration.isCurrent(generation)) return
                if (data == "keep-alive" || data.isBlank()) return
                try {
                    val event = parseSessionEvent(JSONObject(data))
                    if (event != null) {
                        listener.onEvent(event)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "SSE: failed to parse event: $data", e)
                    NativeAudioLogger.warn(
                        TAG,
                        "sse_parse_failed",
                        "SSE event parse failed",
                        mapOf("sessionId" to sessionId, "eventType" to type, "eventId" to id),
                        e,
                    )
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (
                    !sseConnectionGeneration.isCurrent(generation) ||
                    !disconnectDelivered.compareAndSet(false, true)
                ) return
                if (currentEventSource === eventSource) {
                    currentEventSource = null
                }
                Log.w(TAG, "SSE disconnected (code=${response?.code})", t)
                val nowElapsedRealtimeMs = SystemClock.elapsedRealtime()
                val openedAtElapsedRealtimeMs = connectionOpenedAtElapsedRealtimeMs.get()
                NativeAudioLogger.warn(
                    TAG,
                    "sse_failure",
                    "SSE disconnected",
                    mapOf(
                        "sessionId" to sessionId,
                        "httpStatus" to response?.code,
                        "connectionGeneration" to generation,
                        "connectionDurationMs" to if (openedAtElapsedRealtimeMs > 0L) {
                            nowElapsedRealtimeMs - openedAtElapsedRealtimeMs
                        } else {
                            null
                        },
                    ),
                    t,
                )
                listener.onDisconnected()
            }

            override fun onClosed(eventSource: EventSource) {
                if (
                    !sseConnectionGeneration.isCurrent(generation) ||
                    !disconnectDelivered.compareAndSet(false, true)
                ) return
                if (currentEventSource === eventSource) {
                    currentEventSource = null
                }
                Log.d(TAG, "SSE closed for session $sessionId")
                val nowElapsedRealtimeMs = SystemClock.elapsedRealtime()
                val openedAtElapsedRealtimeMs = connectionOpenedAtElapsedRealtimeMs.get()
                NativeAudioLogger.info(
                    TAG,
                    "sse_closed",
                    "SSE closed",
                    mapOf(
                        "sessionId" to sessionId,
                        "connectionGeneration" to generation,
                        "connectionDurationMs" to if (openedAtElapsedRealtimeMs > 0L) {
                            nowElapsedRealtimeMs - openedAtElapsedRealtimeMs
                        } else {
                            null
                        },
                    ),
                )
                listener.onDisconnected()
            }
        })
    }

    /**
     * Opens an extra session event stream registered as another client of
     * this session (the Cast receiver's virtual client). Independent of the
     * app's own stream ([connectSSE]); the caller reconnects. Returns null
     * when no session is configured.
     */
    fun openSessionEventStream(
        clientId: String,
        clientName: String,
        keepAliveSecs: Long,
        listener: SessionEventListener,
    ): EventSource? {
        val sessionId = getConfig().sessionId ?: return null
        val url = buildApiUrl(
            "/api/sessions/$sessionId/events",
            mapOf(
                "clientId" to clientId,
                "clientName" to clientName,
                "keepAliveSecs" to keepAliveSecs.toString(),
            ),
        )
        val request = Request.Builder().url(url).get().also { addAuthHeaders(it) }.build()
        val client = sseClient.newBuilder()
            .readTimeout(keepAliveSecs * 5 / 2, TimeUnit.SECONDS)
            .build()
        val closed = AtomicBoolean(false)
        return EventSources.createFactory(client).newEventSource(request, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) = listener.onConnected()

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (data == "keep-alive" || data.isBlank()) return
                val event = try {
                    parseSessionEvent(JSONObject(data))
                } catch (e: Exception) {
                    Log.w(TAG, "SSE ($clientName): failed to parse event: $data", e)
                    null
                }
                event?.let(listener::onEvent)
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (!closed.compareAndSet(false, true)) return
                NativeAudioLogger.warn(
                    TAG,
                    "sse_extra_failure",
                    "Extra session stream disconnected",
                    mapOf("clientName" to clientName, "httpStatus" to response?.code),
                    t,
                )
                listener.onDisconnected()
            }

            override fun onClosed(eventSource: EventSource) {
                if (closed.compareAndSet(false, true)) listener.onDisconnected()
            }
        })
    }

    fun disconnectSSE() {
        sseConnectionGeneration.advance()
        val eventSource = currentEventSource
        currentEventSource = null
        eventSource?.cancel()
    }

    private fun parseSessionEvent(json: JSONObject): SessionEvent? {
        return when (json.optString("type")) {
            "queueChanged" -> SessionEvent.QueueChanged
            "queueUpdated" -> SessionEvent.QueueUpdated(
                sourceClientId = json.optString("sourceClientId").ifEmpty { null },
            )
            "playbackCommand" -> SessionEvent.PlaybackCommand(
                action = json.getString("action"),
                clientId = json.optString("clientId").ifEmpty { null },
                positionMs = if (json.has("positionMs") && !json.isNull("positionMs"))
                    json.getLong("positionMs") else null,
                currentIndex = if (json.has("currentIndex") && !json.isNull("currentIndex"))
                    json.getInt("currentIndex") else null,
            )
            "positionUpdate" -> SessionEvent.PositionUpdate(
                currentIndex = json.getInt("currentIndex"),
                positionMs = json.getLong("positionMs"),
                isPlaying = json.getBoolean("isPlaying"),
                currentSongId = json.optString("currentSongId").ifEmpty { null },
            )
            "sessionEnded" -> null // No longer emitted; sessions are permanent
            "sessionListChanged" -> null // Replaced by clientListChanged
            "clientListChanged" -> SessionEvent.ClientListChanged
            "ownerChanged" -> SessionEvent.OwnerChanged(
                ownerClientId = json.optNullableString("ownerClientId"),
                ownerClientName = json.optNullableString("ownerClientName"),
                resumePlayback = if (json.has("resumePlayback") && !json.isNull("resumePlayback"))
                    json.getBoolean("resumePlayback") else false,
                positionMs = if (json.has("positionMs") && !json.isNull("positionMs"))
                    json.getLong("positionMs") else null,
            )
            "diagnosticsRequest" -> SessionEvent.DiagnosticsRequest(
                requestId = json.getString("requestId"),
                clientId = json.getString("clientId"),
                maxBytes = if (json.has("maxBytes") && !json.isNull("maxBytes"))
                    json.getLong("maxBytes") else null,
            )
            "volumeChange" -> SessionEvent.VolumeChange(
                volume = json.getDouble("volume").toFloat(),
                isMuted = json.getBoolean("isMuted"),
            )
            else -> {
                Log.w(TAG, "SSE: unknown event type: ${json.optString("type")}")
                null
            }
        }
    }
}

internal fun JSONObject.optNullableString(name: String): String? =
    normalizeNullableJsonString(opt(name))

internal fun normalizeNullableJsonString(value: Any?): String? =
    when {
        value == null || value === JSONObject.NULL -> null
        else -> value.toString().ifEmpty { null }
    }

/** Stream `timeOffset` value: seconds with millisecond precision, e.g. 83456 → "83.456". */
internal fun formatTimeOffsetSeconds(timeOffsetMs: Long): String =
    "${timeOffsetMs / 1000}.${(timeOffsetMs % 1000).toString().padStart(3, '0')}"

/**
 * Parsed session events from the SSE stream.
 */
sealed class SessionEvent {
    object QueueChanged : SessionEvent()
    /** [sourceClientId] is set when that client's own position update caused it. */
    data class QueueUpdated(val sourceClientId: String?) : SessionEvent()
    data class PlaybackCommand(
        val action: String,
        val clientId: String?,
        val positionMs: Long?,
        val currentIndex: Int?,
    ) : SessionEvent()
    data class PositionUpdate(
        val currentIndex: Int,
        val positionMs: Long,
        val isPlaying: Boolean,
        val currentSongId: String?,
    ) : SessionEvent()
    object ClientListChanged : SessionEvent()
    data class OwnerChanged(
        val ownerClientId: String?,
        val ownerClientName: String?,
        val resumePlayback: Boolean,
        val positionMs: Long?,
    ) : SessionEvent()
    data class DiagnosticsRequest(
        val requestId: String,
        val clientId: String,
        val maxBytes: Long? = null,
    ) : SessionEvent()
    data class VolumeChange(val volume: Float, val isMuted: Boolean) : SessionEvent()
}

/**
 * Listener for SSE session events.
 */
interface SessionEventListener {
    fun onConnected()
    fun onEvent(event: SessionEvent)
    fun onDisconnected()
}
