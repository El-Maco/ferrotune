package com.ferrotune.core.media.cast

import com.ferrotune.core.media.NativeListeningSessionLifecycle
import com.ferrotune.core.media.NativeListeningUpdate

/** A play of the receiver's that reached the scrobble threshold. */
internal data class CastScrobble(val songId: String, val timestampMs: Long)

/** What the phone should report for the receiver after a status change. */
internal data class CastPlayReports(
    val listening: List<NativeListeningUpdate> = emptyList(),
    val scrobbles: List<CastScrobble> = emptyList(),
) {
    val isEmpty: Boolean get() = listening.isEmpty() && scrobbles.isEmpty()
}

/**
 * Listening time and scrobbles for what the Cast receiver plays, worked out
 * from its media status. The local engine is paused while casting, so without
 * this nothing records plays on the TV.
 *
 * Status arrives on changes only (play, pause, seek, buffering, track
 * change), so the time between two statuses counts as listened while the
 * receiver was playing, but never past the end of the track: a status that
 * comes late, e.g. after the phone slept, can't count more than the rest of
 * the song. Positions alone can't tell a seek from a stall (and a restart
 * from the start is common), so they only bound the time.
 *
 * Reports come out only at pauses, track changes and [finish], where the
 * phone reports to the server anyway (see the battery rules in AGENTS.md).
 */
internal class CastListeningTracker(
    private val scrobbleThreshold: Float = 0.5f,
    private val elapsedClock: () -> Long,
    private val wallClock: () -> Long,
) {
    private val lifecycle = NativeListeningSessionLifecycle(now = wallClock)

    private var last: CastMediaStatus? = null
    private var lastAtMs = 0L

    /** Identifies the current play: the song and the receiver queue entry holding it. */
    private var playKey: Pair<String, Int?>? = null
    private var playListenedMs = 0L
    private var playDurationMs = 0L
    private var scrobbled = false
    private var pendingScrobble: CastScrobble? = null

    fun onStatus(status: CastMediaStatus): CastPlayReports {
        val now = elapsedClock()
        accrue(now)
        val listening = mutableListOf<NativeListeningUpdate>()
        val scrobbles = mutableListOf<CastScrobble>()

        val songId = status.songId
        val key = songId?.let { it to status.queuePosition }
        if (key != null && key != playKey) {
            val previous = playKey
            checkScrobble()
            val ended = if (previous != null && previous.first == songId) {
                // The same song again from another queue entry: a new play.
                lifecycle.repeatTrack()
            } else {
                lifecycle.changeTrack(songId)
            }
            ended?.let(listening::add)
            takeScrobble()?.let(scrobbles::add)
            playKey = key
            playListenedMs = 0
            scrobbled = false
        }
        if (status.durationMs > 0) playDurationMs = status.durationMs

        val wasPlaying = last?.isPlaying == true
        if (wasPlaying && !status.isPlaying) {
            checkScrobble()
            lifecycle.snapshot()?.let(listening::add)
            takeScrobble()?.let(scrobbles::add)
        }

        last = status
        lastAtMs = now
        return CastPlayReports(listening, scrobbles)
    }

    /** The user skipped the current play from this phone. */
    fun markSkipped() = lifecycle.markSkipped()

    /** The Cast session ended: the current play is over. */
    fun finish(): CastPlayReports {
        accrue(elapsedClock())
        checkScrobble()
        val listening = listOfNotNull(lifecycle.finish())
        val scrobbles = listOfNotNull(takeScrobble())
        last = null
        playKey = null
        playListenedMs = 0
        scrobbled = false
        return CastPlayReports(listening, scrobbles)
    }

    private fun accrue(now: Long) {
        val previous = last ?: return
        if (!previous.isPlaying || previous.songId == null) return
        val clockMs = (now - lastAtMs).coerceAtLeast(0)
        val remainingMs = if (previous.durationMs > 0) {
            (previous.durationMs - previous.positionMs).coerceAtLeast(0)
        } else {
            Long.MAX_VALUE
        }
        val elapsedMs = minOf(clockMs, remainingMs)
        if (elapsedMs <= 0) return
        lifecycle.addProgress(elapsedMs)
        playListenedMs += elapsedMs
    }

    private fun checkScrobble() {
        val songId = playKey?.first ?: return
        if (scrobbled || playDurationMs <= 0) return
        if (playListenedMs.toFloat() / playDurationMs >= scrobbleThreshold) {
            scrobbled = true
            pendingScrobble = CastScrobble(songId, wallClock())
        }
    }

    private fun takeScrobble(): CastScrobble? = pendingScrobble.also { pendingScrobble = null }
}
