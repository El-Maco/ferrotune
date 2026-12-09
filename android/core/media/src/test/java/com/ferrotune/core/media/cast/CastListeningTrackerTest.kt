package com.ferrotune.core.media.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CastListeningTrackerTest {
    private var now = 0L
    private val tracker = CastListeningTracker(elapsedClock = { now }, wallClock = { 1_000_000L + now })

    private fun status(songId: String?, position: Int? = 0, positionMs: Long = 0, playing: Boolean = true, durationMs: Long = 100_000) =
        CastMediaStatus(isPlaying = playing, positionMs = positionMs, durationMs = durationMs, songId = songId, queuePosition = position)

    @Test
    fun `nothing is reported while a track plays without changes`() {
        assertTrue(tracker.onStatus(status("a")).isEmpty)
        now = 30_000
        assertTrue(tracker.onStatus(status("a", positionMs = 30_000)).isEmpty)
    }

    @Test
    fun `a track change reports the finished play and its scrobble`() {
        tracker.onStatus(status("a"))
        now = 60_000
        val reports = tracker.onStatus(status("b", position = 1))

        val play = reports.listening.single()
        assertEquals("a", play.songId)
        assertEquals(60L, play.durationSeconds)
        assertEquals(1_000_000L, play.startedAtMs)
        assertEquals(listOf(CastScrobble("a", 1_060_000L)), reports.scrobbles)
    }

    @Test
    fun `a play under the scrobble threshold is not scrobbled`() {
        tracker.onStatus(status("a"))
        now = 40_000
        val reports = tracker.onStatus(status("b", position = 1))
        assertEquals(40L, reports.listening.single().durationSeconds)
        assertTrue(reports.scrobbles.isEmpty())
    }

    @Test
    fun `a seek back keeps the time listened before it`() {
        tracker.onStatus(status("a"))
        now = 30_000
        tracker.onStatus(status("a", positionMs = 0))
        now = 50_000
        val reports = tracker.onStatus(status("a", positionMs = 20_000, playing = false))
        assertEquals(50L, reports.listening.single().durationSeconds)
    }

    @Test
    fun `time while paused does not count`() {
        tracker.onStatus(status("a"))
        now = 10_000
        tracker.onStatus(status("a", positionMs = 10_000, playing = false))
        now = 500_000
        tracker.onStatus(status("a", positionMs = 10_000))
        now = 505_000
        val reports = tracker.onStatus(status("b", position = 1))
        assertEquals(15L, reports.listening.single().durationSeconds)
    }

    @Test
    fun `the same song from the next queue entry is a new play`() {
        tracker.onStatus(status("a", position = 0))
        now = 60_000
        val reports = tracker.onStatus(status("a", position = 1))
        assertEquals(60L, reports.listening.single().durationSeconds)
        now = 120_000
        val second = tracker.onStatus(status("b", position = 2)).listening.single()
        assertEquals(1_060_000L, second.startedAtMs)
        assertEquals(60L, second.durationSeconds)
    }

    @Test
    fun `the receiver going idle after the queue ends finishes the play`() {
        tracker.onStatus(status("a", positionMs = 50_000))
        now = 70_000
        val reports = tracker.onStatus(CastMediaStatus())
        // Counted up to the track's end, not the late status.
        assertEquals(50L, reports.listening.single().durationSeconds)
        assertEquals("a", reports.scrobbles.single().songId)
    }

    @Test
    fun `finish reports the play in progress`() {
        tracker.onStatus(status("a"))
        now = 20_000
        val reports = tracker.finish()
        assertEquals(20L, reports.listening.single().durationSeconds)
        assertTrue(tracker.finish().isEmpty)
    }

    @Test
    fun `plays shorter than five seconds are not reported`() {
        tracker.onStatus(status("a"))
        now = 3_000
        assertTrue(tracker.onStatus(status("b", position = 1)).listening.isEmpty())
    }
}
