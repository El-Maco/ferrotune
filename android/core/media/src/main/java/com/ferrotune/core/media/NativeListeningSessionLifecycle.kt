package com.ferrotune.core.media

import kotlin.math.roundToLong

internal data class NativeListeningUpdate(
    val songId: String,
    /** When the play began; with the song it identifies the play on the server. */
    val startedAtMs: Long,
    val durationSeconds: Long,
    val skipped: Boolean,
)

/**
 * Pure state machine for native listening-session accounting. Updates to send
 * come only at pauses and track changes, where the app reports to the server
 * anyway: a periodic update would wake the radio on its own every minute.
 * [checkpoint] hands out the same totals in between, to keep on the device in
 * case the app dies in the middle of a track.
 */
internal class NativeListeningSessionLifecycle(
    private val minimumDurationMs: Long = 5_000L,
    private val checkpointIntervalMs: Long = 30_000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var songId: String? = null
    private var startedAtMs = 0L
    private var accumulatedMs = 0L
    private var lastReportedMs = 0L
    private var lastCheckpointMs = 0L
    private var skipped = false

    /** The player moved to [nextSongId]; the same song again is a seek or reload. */
    fun changeTrack(nextSongId: String?): NativeListeningUpdate? {
        if (songId == nextSongId) return null
        return startPlay(nextSongId)
    }

    /** The song starts over as a new play (repeat one, or queued twice in a row). */
    fun repeatTrack(): NativeListeningUpdate? = startPlay(songId)

    /** The user skipped the current play. */
    fun markSkipped() {
        skipped = true
    }

    fun addProgress(elapsedMs: Long) {
        if (songId == null || elapsedMs <= 0) return
        if (accumulatedMs == 0L) startedAtMs = now() - elapsedMs
        accumulatedMs += elapsedMs
    }

    fun snapshot(): NativeListeningUpdate? {
        if (accumulatedMs <= lastReportedMs) return null
        return update()?.also { lastReportedMs = accumulatedMs }
    }

    fun checkpoint(): NativeListeningUpdate? {
        if (accumulatedMs - maxOf(lastCheckpointMs, lastReportedMs) < checkpointIntervalMs) return null
        return update()?.also { lastCheckpointMs = accumulatedMs }
    }

    fun finish(): NativeListeningUpdate? = startPlay(null)

    private fun startPlay(nextSongId: String?): NativeListeningUpdate? {
        val finalUpdate = update()
        songId = nextSongId
        accumulatedMs = 0
        lastReportedMs = 0
        lastCheckpointMs = 0
        skipped = false
        return finalUpdate
    }

    private fun update(): NativeListeningUpdate? {
        val currentSongId = songId ?: return null
        if (accumulatedMs < minimumDurationMs) return null
        return NativeListeningUpdate(
            songId = currentSongId,
            startedAtMs = startedAtMs,
            durationSeconds = (accumulatedMs / 1000.0).roundToLong(),
            skipped = skipped,
        )
    }
}
