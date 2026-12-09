package com.ferrotune.core.media.cast

import android.os.SystemClock
import com.ferrotune.core.datastore.Accounts
import com.ferrotune.core.media.NativeAudioLogger
import com.ferrotune.core.media.PlaybackState
import com.ferrotune.core.media.SessionEvent
import com.ferrotune.core.network.FerrotuneApiProvider
import com.ferrotune.core.network.apiCall
import com.ferrotune.core.network.dto.SessionCommandRequest
import com.ferrotune.core.network.dto.SessionHeartbeatRequest
import com.ferrotune.core.network.dto.UpdateQueuePositionRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Client name the server and every client use for Cast receivers. */
const val CAST_CLIENT_NAME = "ferrotune-cast"

/** The virtual session client that stands for this device's Cast receiver (web `getCastClientId`). */
fun castClientId(myClientId: String): String = "$CAST_CLIENT_NAME:$myClientId"

/** The Cast sender, as seen by [CastPlaybackHandoff]; implemented by [CastManager]. */
interface CastSessionPort {
    val state: StateFlow<CastConnectionState>
    val status: StateFlow<CastMediaStatus>

    /** Replaces the receiver's queue (the current track restarts). */
    suspend fun loadQueue(items: List<CastMediaItem>, startIndex: Int, startTimeMs: Long, repeatMode: String): Boolean

    /** Adds items at the end of the receiver's queue. */
    suspend fun appendItems(items: List<CastMediaItem>): Boolean

    /**
     * Replaces every receiver queue item except the playing one, which keeps
     * playing and takes [current]'s queue position. False when the receiver's
     * queue can't be edited in place (the caller then reloads it).
     */
    suspend fun replaceAroundCurrent(before: List<CastMediaItem>, current: CastMediaItem, after: List<CastMediaItem>): Boolean

    suspend fun setRepeatMode(repeatMode: String): Boolean

    fun play()

    fun pause()

    fun next()

    fun previous()

    fun seek(positionMs: Long)

    /** Stops the receiver and ends the Cast session. */
    fun endCasting()
}

/** Server queue entries prepared for the receiver, with the queue's state. */
data class CastQueueSlice(
    val items: List<CastMediaItem>,
    val totalCount: Int,
    val currentIndex: Int,
    val positionMs: Long,
    val repeatMode: String,
    val version: Long,
)

/** What the receiver's session event stream delivers. */
sealed interface ReceiverStreamEvent {
    data object Connected : ReceiverStreamEvent

    data class Event(val event: SessionEvent) : ReceiverStreamEvent
}

/** The local engine and server, as seen by [CastPlaybackHandoff]; implemented by `PlaybackSessionStarter`. */
interface CastHandoffPlayback {
    val state: StateFlow<PlaybackState>

    suspend fun pauseLocal()

    /** Queue entries at display positions offset until offset + limit. */
    suspend fun castQueueRange(offset: Int, limit: Int): CastQueueSlice

    /** Up to [behind] entries before the server's current one, it, and up to [ahead] after it. */
    suspend fun castQueueAroundCurrent(behind: Int, ahead: Int): CastQueueSlice

    /** The session's events as client [clientId]; completes when the stream drops. */
    fun sessionEvents(clientId: String, clientName: String, keepAliveSecs: Long): Flow<ReceiverStreamEvent>

    /** Reloads the local engine, paused, at the server's current track and position. */
    suspend fun resyncFromServer()

    /**
     * Records listening time of one play on the receiver; [startedAtMs] (wall
     * clock) with the song identifies the play, so a repeated report updates it.
     * Kept on the device until the server has it, like local plays.
     */
    suspend fun reportCastListening(songId: String, startedAtMs: Long, durationSeconds: Long, skipped: Boolean)

    /** Records a scrobble of a play on the receiver. */
    suspend fun reportCastScrobble(songId: String, timestampMs: Long)
}

/** Whether this phone is casting. Queue starts then play on the receiver instead of the phone. */
@Singleton
class CastRoute @Inject constructor() {
    private val casting = MutableStateFlow(false)
    val isCasting: StateFlow<Boolean> = casting.asStateFlow()

    fun setCasting(value: Boolean) {
        casting.value = value
    }
}

/**
 * Moves the shared session's audio to a Cast receiver and back, like the
 * web client's `use-cast`. While the Cast session lives, this phone speaks for
 * the receiver's virtual session client:
 *
 * - It claims the session for that client and loads the receiver with a
 *   window of the server queue around the current entry, appending more as
 *   the receiver gets near the end (the server queue can be any length).
 * - It holds a session event stream as that client, so the server counts the
 *   receiver as connected (a queue start on the phone no longer takes
 *   ownership) and so remote commands, new queues and queue edits reach the
 *   receiver.
 * - It reports the receiver's track, play state and seeks when they change,
 *   not on a timer, and reclaims the session when the server dropped it while
 *   the receiver kept playing (an idle owner is cleared after 10 minutes).
 * - It records the receiver's plays (listening time and scrobbles) with
 *   [CastListeningTracker]: the phone's own engine is paused meanwhile, so
 *   nothing else would.
 * - When another device takes playback over, it stops the receiver and ends
 *   the Cast session. When the Cast session ends otherwise, it hands the
 *   session back to this phone, paused where the receiver stopped.
 *
 * A foreground service ([CastKeepAlive]) keeps the app running meanwhile.
 * App-scoped because a Cast session outlives any screen.
 */
@Singleton
class CastPlaybackHandoff internal constructor(
    private val cast: CastSessionPort,
    private val playback: CastHandoffPlayback,
    private val apiProvider: FerrotuneApiProvider,
    private val accounts: Accounts,
    private val route: CastRoute,
    private val keepAlive: CastKeepAlive,
    dispatcher: CoroutineDispatcher,
    private val clock: () -> Long,
    private val wallClock: () -> Long,
    private val log: (level: String, event: String, message: String, fields: Map<String, Any?>) -> Unit,
) {
    @Inject
    constructor(
        cast: CastSessionPort,
        playback: CastHandoffPlayback,
        apiProvider: FerrotuneApiProvider,
        accounts: Accounts,
        route: CastRoute,
        keepAlive: CastKeepAlive,
    ) : this(
        cast,
        playback,
        apiProvider,
        accounts,
        route,
        keepAlive,
        Dispatchers.Main.immediate,
        { SystemClock.elapsedRealtime() },
        System::currentTimeMillis,
        { level, event, message, fields ->
            if (level == "warn") {
                NativeAudioLogger.warn(TAG, event, message, fields)
            } else {
                NativeAudioLogger.info(TAG, event, message, fields)
            }
        },
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var started = false

    /** The session this handoff gave to the receiver; only that one is handed back. */
    private var claimedSessionId: String? = null

    /** The receiver's last reported state, for the hand-back after it disconnects. */
    private var lastStatus: CastMediaStatus? = null

    fun start() {
        if (started) return
        started = true
        scope.launch {
            // Follows the Cast session, not the connection: a suspended session
            // (Wi-Fi blip, dozing phone) keeps casting while the SDK reconnects.
            cast.state.map { it.sessionActive }.distinctUntilChanged().collectLatest { active ->
                if (active) {
                    runCastSession()
                } else {
                    handBackToPhone()
                }
            }
        }
    }

    /** Stops following the Cast session (tests; the app keeps it for its lifetime). */
    fun stop() {
        scope.cancel()
    }

    private suspend fun runCastSession() {
        // A Cast session resumed at app start can come up before the playback
        // session does; wait for it rather than never claiming.
        val local = playback.state.first { it.sessionId != null }
        val sessionId = local.sessionId ?: return
        val myClientId = accounts.clientId()
        val listening = CastListeningTracker(elapsedClock = clock, wallClock = wallClock)
        route.setCasting(true)
        keepAlive.start(cast.state.value.deviceName)
        try {
            coroutineScope {
                ReceiverSession(this, sessionId, myClientId, listening).run(local)
            }
        } finally {
            route.setCasting(false)
            keepAlive.stop()
            // The Cast session ended: the play in progress is over.
            withContext(NonCancellable) { reportPlays(listening.finish()) }
        }
    }

    private suspend fun reportPlays(reports: CastPlayReports) {
        if (reports.isEmpty) return
        val result = runCatching {
            reports.listening.forEach {
                playback.reportCastListening(it.songId, it.startedAtMs, it.durationSeconds, it.skipped)
            }
            reports.scrobbles.forEach { playback.reportCastScrobble(it.songId, it.timestampMs) }
        }
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        log(
            if (result.isSuccess) "info" else "warn",
            "cast_play_reported",
            "Recorded the receiver's plays",
            mapOf(
                "listening" to reports.listening.size,
                "scrobbles" to reports.scrobbles.size,
                "error" to result.exceptionOrNull()?.toString(),
            ),
        )
    }

    /** One Cast session's state; lives until the session ends (its scope is cancelled). */
    private inner class ReceiverSession(
        private val scope: CoroutineScope,
        private val sessionId: String,
        private val myClientId: String,
        private val listening: CastListeningTracker,
    ) {
        private val receiverId = castClientId(myClientId)
        private val queueOps = Mutex()

        /** Server queue positions of the receiver's items, in receiver order. */
        private var receiverPositions: List<Int> = emptyList()

        /** Index in [receiverPositions] of the receiver's current item. */
        private var pointer = 0

        /** The next server position to append to the receiver. */
        private var nextOffset = 0
        private var totalCount = 0
        private var repeatMode = "off"
        private var lastSyncAtMs = 0L
        private var extending = false

        /** Whether the server lists the receiver as owner, as far as we know. */
        private var owned = false
        private var lastClaimAtMs: Long? = null
        private var streamConnectedBefore = false

        /**
         * The stream reconnected: the server may have missed reports and
         * cleared ownership meanwhile. Handled on the ownership snapshot the
         * server sends first on every connect.
         */
        private var catchUpPending = false

        /** Waits out a buffering receiver; see [watchStall]. */
        private var stallJob: Job? = null
        private var stallRecoveries = 0

        /** The last status reported to the server, and when. */
        private var reported: CastMediaStatus? = null
        private var reportedAtMs = 0L

        suspend fun run(local: PlaybackState) {
            runCatching { playback.pauseLocal() }
            // A resumed Cast session (e.g. reopening the app) may already be
            // playing our queue, possibly songs ahead of the paused phone:
            // adopt it instead of reloading it (web `claimCastAndAdopt`).
            val playing = withTimeoutOrNull(RECEIVER_STATUS_WAIT_MS) { cast.status.first { it.songId != null } }
            claim(positionMs = playing?.positionMs ?: local.positionMs.coerceAtLeast(0), reason = "cast started")
            claimedSessionId = sessionId
            queueOps.withLock {
                guarded("initial load") {
                    if (playing == null) {
                        reloadFromServer("cast started")
                    } else {
                        playing.queuePosition?.let { updatePosition(it, playing.positionMs) }
                        syncReceiver("adopted playing receiver")
                    }
                }
            }
            scope.launch { followStream() }
            scope.launch { cast.status.collect { onStatus(it) } }
        }

        private suspend fun followStream() {
            while (true) {
                try {
                    playback.sessionEvents(receiverId, CAST_CLIENT_NAME, STREAM_KEEP_ALIVE_SECS).collect { item ->
                        when (item) {
                            ReceiverStreamEvent.Connected -> onStreamConnected()
                            is ReceiverStreamEvent.Event -> onEvent(item.event)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("warn", "cast_stream_failed", "Receiver session stream failed", mapOf("error" to e.toString()))
                }
                delay(STREAM_RETRY_MS)
            }
        }

        private fun onStreamConnected() {
            log("info", "cast_stream_connected", "Receiver session stream connected", emptyMap())
            // Events may have been missed while the stream was down.
            if (streamConnectedBefore) catchUpPending = true
            streamConnectedBefore = true
        }

        private suspend fun onEvent(event: SessionEvent) {
            when (event) {
                is SessionEvent.OwnerChanged -> onOwnerChanged(event.ownerClientId)
                SessionEvent.QueueChanged -> launchQueueOp("queue changed") { reloadFromServer("queue changed") }
                is SessionEvent.QueueUpdated -> if (event.sourceClientId != receiverId) {
                    launchQueueOp("queue edited") { syncReceiver("queue edited") }
                }
                is SessionEvent.PlaybackCommand -> onCommand(event)
                else -> Unit
            }
        }

        private suspend fun onOwnerChanged(ownerClientId: String?) {
            val catchUp = catchUpPending
            catchUpPending = false
            when {
                ownerClientId == receiverId -> {
                    owned = true
                    if (catchUp) launchQueueOp("stream reconnected") { catchUp(reclaim = false) }
                }
                ownerClientId == null && owned && catchUp -> {
                    // The server let the session go while the phone was offline
                    // (the receiver's stream closed); nobody else took it.
                    owned = false
                    launchQueueOp("stream reconnected") { catchUp(reclaim = true) }
                }
                ownerClientId != null && owned -> {
                    // Another device (or this phone, from the clients menu)
                    // took playback over: the receiver stops, like on the web.
                    log("info", "cast_taken_over", "Another client took the session; ending the Cast session", mapOf("owner" to ownerClientId))
                    owned = false
                    claimedSessionId = null
                    cast.endCasting()
                }
                else -> {
                    // Cleared (idle owner) or never ours: reclaim once the receiver plays.
                    owned = false
                    ensureOwned(cast.status.value)
                    if (catchUp) launchQueueOp("stream reconnected") { syncReceiver("stream reconnected") }
                }
            }
        }

        /**
         * After the phone was offline: tells the server where the receiver
         * is first (it kept playing; the reports in between were lost), then
         * brings the receiver's queue in line with edits made meanwhile.
         * Syncing first would reload the receiver at the server's stale entry.
         */
        private suspend fun catchUp(reclaim: Boolean) {
            val status = cast.status.value
            if (status.songId != null) {
                if (reclaim) claim(status.positionMs, reason = "stream reconnected without an owner")
                if (owned) {
                    reported = null
                    report(status)
                }
            }
            syncReceiver("stream reconnected")
        }

        private fun onCommand(command: SessionEvent.PlaybackCommand) {
            if (!owned) return
            when (command.action) {
                "play" -> cast.play()
                "pause", "stop" -> cast.pause()
                "next" -> {
                    listening.markSkipped()
                    cast.next()
                }
                "previous" -> {
                    listening.markSkipped()
                    cast.previous()
                }
                "seek" -> command.positionMs?.let(cast::seek)
                "playAtIndex" -> command.currentIndex?.let { index ->
                    listening.markSkipped()
                    launchQueueOp("play at index") {
                        updatePosition(index, 0)
                        reloadFromServer("play at index", startPositionMs = 0)
                    }
                }
            }
        }

        private suspend fun onStatus(status: CastMediaStatus) {
            reportPlays(listening.onStatus(status))
            watchStall(status)
            if (status.songId == null) return
            lastStatus = status
            ensureOwned(status)
            val trackChanged = reported?.let { it.songId != status.songId || it.queuePosition != status.queuePosition } ?: true
            if (owned) report(status)
            val position = status.queuePosition ?: return
            advancePointer(position)
            if (trackChanged && clock() - lastSyncAtMs > TOKEN_REFRESH_MS) {
                // Queued items carry media tokens that expire; renew them.
                launchQueueOp("token refresh") { syncReceiver("refresh media tokens") }
            } else {
                extendIfNeeded()
            }
        }

        /**
         * The receiver never retries a stream whose connection dropped (a
         * server restart, a network blip): it stays buffering forever. A seek
         * to where it stands makes it request the stream again; if that keeps
         * failing, the queue is reloaded with fresh URLs.
         */
        private fun watchStall(status: CastMediaStatus) {
            if (!status.isBuffering || status.songId == null) {
                stallJob?.cancel()
                stallJob = null
                if (status.isPlaying && !status.isBuffering) stallRecoveries = 0
                return
            }
            if (stallJob?.isActive == true) return
            val songId = status.songId
            stallJob = scope.launch {
                delay(STALL_MS)
                val now = cast.status.value
                if (!now.isBuffering || now.songId != songId) return@launch
                stallRecoveries++
                log(
                    "warn",
                    "cast_stall_recovery",
                    "Receiver stuck buffering; requesting the stream again",
                    mapOf("songId" to songId, "positionMs" to now.positionMs, "attempt" to stallRecoveries),
                )
                stallJob = null
                if (stallRecoveries <= MAX_STALL_SEEKS) {
                    cast.seek(now.positionMs)
                } else {
                    launchQueueOp("receiver stalled") {
                        reloadFromServer("receiver stuck buffering", startPositionMs = now.positionMs)
                    }
                }
            }
        }

        private suspend fun ensureOwned(status: CastMediaStatus) {
            if (owned || status.songId == null || !status.isPlaying) return
            val last = lastClaimAtMs
            if (last != null && clock() - last < CLAIM_RETRY_MS) return
            claim(status.positionMs, reason = "receiver playing without owning the session")
            if (owned) status.queuePosition?.let { updatePosition(it, status.positionMs) }
        }

        /** Heartbeats when the track, play state or position (a seek) changed; never on a timer. */
        private suspend fun report(status: CastMediaStatus) {
            val previous = reported
            val now = clock()
            val trackChanged = previous == null ||
                previous.songId != status.songId ||
                previous.queuePosition != status.queuePosition
            val playChanged = previous == null || previous.isPlaying != status.isPlaying
            val expectedMs = previous?.let { it.positionMs + if (it.isPlaying) now - reportedAtMs else 0 }
            val jumped = expectedMs != null && abs(status.positionMs - expectedMs) > SEEK_JUMP_MS
            if (!trackChanged && !playChanged && !jumped) return
            reported = status
            reportedAtMs = now
            if (!heartbeat(status, status.isPlaying)) {
                // Offline: report again on the next status change.
                reported = null
                return
            }
            val index = status.queuePosition
            if (trackChanged && index != null) {
                val newIndex = updatePosition(index, status.positionMs)
                if (newIndex == null) reported = null
                if (newIndex != null && newIndex != index) {
                    // The server placed the entry elsewhere (up next moved):
                    // relabel the receiver's queue.
                    launchQueueOp("position moved") { syncReceiver("server moved the current entry") }
                }
            }
        }

        private fun advancePointer(position: Int) {
            val from = pointer.coerceIn(0, (receiverPositions.size - 1).coerceAtLeast(0))
            val index = (from until receiverPositions.size).firstOrNull { receiverPositions[it] == position }
                ?: receiverPositions.indexOf(position)
            if (index >= 0) pointer = index
        }

        private fun extendIfNeeded() {
            if (extending || receiverPositions.isEmpty()) return
            if (receiverPositions.size - 1 - pointer >= LOW_WATER) return
            val offset = when {
                nextOffset < totalCount -> nextOffset
                repeatMode == "all" && totalCount > 0 -> 0
                else -> return
            }
            extending = true
            launchQueueOp("extend receiver queue") {
                try {
                    val slice = playback.castQueueRange(offset, APPEND_BATCH)
                    totalCount = slice.totalCount
                    repeatMode = slice.repeatMode
                    if (slice.items.isNotEmpty() && cast.appendItems(slice.items)) {
                        receiverPositions = receiverPositions + slice.items.map { it.position }
                        nextOffset = slice.items.last().position + 1
                        log("info", "cast_queue_extended", "Appended to the receiver queue", mapOf("from" to offset, "count" to slice.items.size))
                    }
                } finally {
                    extending = false
                }
            }
        }

        /** Loads the receiver with the server queue around its current entry (the current track restarts). */
        private suspend fun reloadFromServer(reason: String, startPositionMs: Long? = null) {
            val slice = playback.castQueueAroundCurrent(LOAD_BEHIND, LOAD_AHEAD)
            if (slice.items.isEmpty()) return
            val start = slice.items.indexOfFirst { it.position == slice.currentIndex }.coerceAtLeast(0)
            val loaded = cast.loadQueue(slice.items, start, startPositionMs ?: slice.positionMs, receiverRepeatMode(slice.repeatMode))
            log("info", "cast_queue_loaded", "Loaded the receiver queue", mapOf("reason" to reason, "items" to slice.items.size, "currentIndex" to slice.currentIndex, "ok" to loaded))
            if (loaded) applySlice(slice, start)
        }

        /**
         * Brings the receiver's queue in line with the server's around the
         * current entry without interrupting the playing track; reloads
         * instead when the receiver plays a different song than the server's
         * current entry (or can't be edited in place).
         */
        private suspend fun syncReceiver(reason: String) {
            val slice = playback.castQueueAroundCurrent(LOAD_BEHIND, LOAD_AHEAD)
            val start = slice.items.indexOfFirst { it.position == slice.currentIndex }
            if (start < 0) return
            val current = slice.items[start]
            val receiverSong = cast.status.value.songId
            if (receiverSong != current.songId) {
                log("info", "cast_queue_mismatch", "Receiver plays another song than the server's current entry", mapOf("reason" to reason, "receiverSong" to receiverSong, "serverSong" to current.songId))
                reloadFromServer(reason)
                return
            }
            val replaced = cast.replaceAroundCurrent(
                before = slice.items.subList(0, start),
                current = current,
                after = slice.items.subList(start + 1, slice.items.size),
            )
            val ok = replaced || cast.loadQueue(slice.items, start, cast.status.value.positionMs, receiverRepeatMode(slice.repeatMode))
            log("info", "cast_queue_synced", "Synced the receiver queue", mapOf("reason" to reason, "inPlace" to replaced, "ok" to ok, "items" to slice.items.size))
            if (!ok) return
            if (replaced && receiverRepeatMode(slice.repeatMode) != receiverRepeatMode(repeatMode)) {
                cast.setRepeatMode(receiverRepeatMode(slice.repeatMode))
            }
            applySlice(slice, start)
        }

        private fun applySlice(slice: CastQueueSlice, start: Int) {
            receiverPositions = slice.items.map { it.position }
            pointer = start
            nextOffset = slice.items.last().position + 1
            totalCount = slice.totalCount
            repeatMode = slice.repeatMode
            lastSyncAtMs = clock()
        }

        private fun launchQueueOp(what: String, block: suspend () -> Unit) {
            scope.launch { queueOps.withLock { guarded(what, block) } }
        }

        private suspend fun guarded(what: String, block: suspend () -> Unit) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("warn", "cast_queue_op_failed", "Receiver queue update failed", mapOf("what" to what, "error" to e.toString()))
            }
        }

        private suspend fun claim(positionMs: Long, reason: String) {
            lastClaimAtMs = clock()
            val result = runCatching {
                apiCall {
                    apiProvider.requireApi().sessionCommand(
                        sessionId,
                        SessionCommandRequest(
                            action = "takeOver",
                            positionMs = positionMs.coerceAtLeast(0),
                            clientName = CAST_CLIENT_NAME,
                            clientId = receiverId,
                            resumePlayback = true,
                        ),
                    )
                }
            }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            if (result.isSuccess) {
                owned = true
                reported = null
            }
            log(
                if (result.isSuccess) "info" else "warn",
                "cast_claim",
                "Claimed the session for the receiver",
                mapOf("reason" to reason, "ok" to result.isSuccess, "error" to result.exceptionOrNull()?.toString()),
            )
        }

        private suspend fun heartbeat(status: CastMediaStatus, isPlaying: Boolean) =
            sendHeartbeat(sessionId, receiverId, status, isPlaying)

        private suspend fun updatePosition(index: Int, positionMs: Long): Int? =
            sendPosition(sessionId, receiverId, index, positionMs)
    }

    private suspend fun handBackToPhone() {
        val sessionId = claimedSessionId ?: return
        claimedSessionId = null
        val myClientId = accounts.clientId()
        val status = lastStatus
        lastStatus = null
        if (status != null) {
            // The receiver's final entry and position, written while it still owns the session.
            val receiverId = castClientId(myClientId)
            sendHeartbeat(sessionId, receiverId, status, isPlaying = false)
            status.queuePosition?.let { sendPosition(sessionId, receiverId, it, status.positionMs) }
        }
        val result = runCatching {
            apiCall {
                apiProvider.requireApi().sessionCommand(
                    sessionId,
                    SessionCommandRequest(
                        action = "takeOver",
                        positionMs = status?.positionMs,
                        currentIndex = status?.queuePosition,
                        clientName = PHONE_CLIENT_NAME,
                        clientId = myClientId,
                        resumePlayback = false,
                    ),
                )
            }
        }
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        log(
            if (result.isSuccess) "info" else "warn",
            "cast_hand_back",
            "Handed the session back to the phone",
            mapOf("ok" to result.isSuccess, "error" to result.exceptionOrNull()?.toString()),
        )
        runCatching { playback.resyncFromServer() }
    }

    /** Returns whether the server took the heartbeat. */
    private suspend fun sendHeartbeat(sessionId: String, clientId: String, status: CastMediaStatus, isPlaying: Boolean): Boolean {
        val result = runCatching {
            apiCall {
                apiProvider.requireApi().sessionHeartbeat(
                    sessionId,
                    SessionHeartbeatRequest(
                        clientId = clientId,
                        clientName = CAST_CLIENT_NAME,
                        isPlaying = isPlaying,
                        currentIndex = status.queuePosition,
                        positionMs = status.positionMs,
                        currentSongId = status.songId,
                        currentSongTitle = status.title,
                        currentSongArtist = status.artist,
                    ),
                )
            }
        }
        result.exceptionOrNull()?.let {
            if (it is CancellationException) throw it
            log("warn", "cast_heartbeat_failed", "Receiver heartbeat failed", mapOf("error" to it.toString()))
        }
        return result.isSuccess
    }

    /** Moves the server's current entry as the receiver; returns the server's index for it. */
    private suspend fun sendPosition(sessionId: String, clientId: String, index: Int, positionMs: Long): Int? {
        val result = runCatching {
            apiCall {
                apiProvider.requireApi().updateQueuePosition(
                    UpdateQueuePositionRequest(
                        sessionId = sessionId,
                        clientId = clientId,
                        currentIndex = index,
                        positionMs = positionMs.coerceAtLeast(0),
                    ),
                )
            }
        }
        result.exceptionOrNull()?.let {
            if (it is CancellationException) throw it
            log("warn", "cast_position_failed", "Receiver position update failed", mapOf("index" to index, "error" to it.toString()))
        }
        return result.getOrNull()?.newIndex?.toInt()
    }

    private companion object {
        const val TAG = "CastHandoff"
        const val PHONE_CLIENT_NAME = "ferrotune-mobile"
        const val RECEIVER_STATUS_WAIT_MS = 1_500L

        /** Receiver queue window: entries kept before the current one, and loaded after it. */
        const val LOAD_BEHIND = 10
        const val LOAD_AHEAD = 40

        /** More entries are appended when fewer than this many are left after the current one. */
        const val LOW_WATER = 10
        const val APPEND_BATCH = 25

        /** Media URL tokens last 4 hours; queued items are renewed after 3. */
        const val TOKEN_REFRESH_MS = 3 * 60 * 60 * 1000L
        const val SEEK_JUMP_MS = 5_000L
        const val CLAIM_RETRY_MS = 10_000L
        const val STREAM_RETRY_MS = 5_000L

        /** Each keep-alive wakes the radio; 240 s stays below Envoy's 5-minute idle timeout. */
        const val STREAM_KEEP_ALIVE_SECS = 240L

        /** A receiver buffering this long without starting is treated as stuck. */
        const val STALL_MS = 12_000L

        /** Seeks tried on a stuck receiver before its queue is reloaded. */
        const val MAX_STALL_SEEKS = 2
    }
}

/** The receiver repeats a single track itself; "all" is done by appending the queue's start again. */
internal fun receiverRepeatMode(repeatMode: String): String = if (repeatMode == "one") "one" else "off"
