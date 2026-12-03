package com.ferrotune.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeListeningSessionLifecycleTest {
    private var nowMs = 1_000_000L
    private val lifecycle = NativeListeningSessionLifecycle(now = { nowMs })

    private fun listen(ms: Long) {
        nowMs += ms
        lifecycle.addProgress(ms)
    }

    @Test
    fun playbackIsReportedOnceWhenTheTrackChanges() {
        assertNull(lifecycle.changeTrack("song-a"))
        // Loaded but not playing yet: the play starts with its first second.
        nowMs += 60_000
        listen(185_000)
        listen(1_000)

        assertEquals(
            NativeListeningUpdate("song-a", startedAtMs = 1_060_000, durationSeconds = 186, skipped = false),
            lifecycle.changeTrack("song-b"),
        )
    }

    @Test
    fun pauseSnapshotsAndResumeKeepTheSamePlay() {
        lifecycle.changeTrack("song-a")
        listen(12_400)

        val paused = lifecycle.snapshot()
        assertEquals(12L, paused?.durationSeconds)
        assertNull(lifecycle.snapshot())

        nowMs += 600_000
        listen(7_600)
        val final = lifecycle.finish()
        assertEquals(paused?.startedAtMs, final?.startedAtMs)
        assertEquals(20L, final?.durationSeconds)
    }

    @Test
    fun repeatingASongStartsANewPlay() {
        lifecycle.changeTrack("song-a")
        listen(200_000)
        val first = lifecycle.repeatTrack()
        listen(30_000)
        val second = lifecycle.finish()

        assertEquals(200L, first?.durationSeconds)
        assertEquals("song-a", second?.songId)
        assertEquals(30L, second?.durationSeconds)
        assertNotEquals(first?.startedAtMs, second?.startedAtMs)
    }

    @Test
    fun onlyTheSkippedPlayIsMarked() {
        lifecycle.changeTrack("song-a")
        listen(20_000)
        lifecycle.markSkipped()
        assertEquals(true, lifecycle.changeTrack("song-b")?.skipped)
        listen(20_000)
        assertEquals(false, lifecycle.changeTrack("song-c")?.skipped)
    }

    @Test
    fun checkpointsComeEveryThirtySecondsAndDoNotReplaceReports() {
        lifecycle.changeTrack("song-a")
        listen(29_000)
        assertNull(lifecycle.checkpoint())
        listen(1_000)
        assertEquals(30L, lifecycle.checkpoint()?.durationSeconds)
        assertNull(lifecycle.checkpoint())
        assertEquals(30L, lifecycle.snapshot()?.durationSeconds)
    }

    @Test
    fun shortPlaybackDoesNotCreateAListeningSession() {
        lifecycle.changeTrack("song-a")
        listen(4_999)

        assertNull(lifecycle.finish())
    }
}
