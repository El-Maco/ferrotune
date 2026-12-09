package com.ferrotune.core.media.cast

import com.ferrotune.core.media.PlaybackState
import com.ferrotune.core.media.SessionEvent
import com.ferrotune.core.media.TrackInfo
import com.ferrotune.core.network.dto.SessionCommandRequest
import com.ferrotune.core.network.dto.SessionHeartbeatRequest
import com.ferrotune.core.network.dto.UpdateQueuePositionRequest
import com.ferrotune.core.network.generated.QueueSuccessResponse
import com.ferrotune.core.network.generated.SessionSuccessResponse
import com.ferrotune.core.testing.FakeAccounts
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakeCastSession
import com.ferrotune.core.testing.FakeFerrotuneApi
import com.ferrotune.core.testing.TEST_CLIENT_ID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class CastPlaybackHandoffTest {

    /** The server queue: song `s<i>` at display position i. */
    private class FakeQueue(var totalCount: Int, var currentIndex: Int, var positionMs: Long = 0, var repeatMode: String = "off") {
        var songIds: List<String> = List(totalCount) { "s$it" }
    }

    private class FakePlayback(initial: PlaybackState, val queue: FakeQueue) : CastHandoffPlayback {
        override val state = MutableStateFlow(initial)
        val events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 16)

        /** Emitting drops the receiver's session stream (the handoff reconnects). */
        val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var streamConnects = 0
        var paused = false
        var resyncs = 0
        var streamClientId: String? = null

        override suspend fun pauseLocal() {
            paused = true
        }

        override suspend fun castQueueRange(offset: Int, limit: Int): CastQueueSlice {
            val end = (offset + limit).coerceAtMost(queue.totalCount)
            return slice(if (offset >= end) emptyList() else (offset until end).toList())
        }

        override suspend fun castQueueAroundCurrent(behind: Int, ahead: Int): CastQueueSlice {
            val start = (queue.currentIndex - behind).coerceAtLeast(0)
            val end = (queue.currentIndex + ahead + 1).coerceAtMost(queue.totalCount)
            return slice((start until end).toList())
        }

        private fun slice(positions: List<Int>) = CastQueueSlice(
            items = positions.map { item(queue.songIds[it], it) },
            totalCount = queue.totalCount,
            currentIndex = queue.currentIndex,
            positionMs = queue.positionMs,
            repeatMode = queue.repeatMode,
            version = 0,
        )

        override fun sessionEvents(clientId: String, clientName: String, keepAliveSecs: Long): Flow<ReceiverStreamEvent> = flow {
            streamClientId = clientId
            streamConnects++
            emit(ReceiverStreamEvent.Connected)
            merge(
                events.map { ReceiverStreamEvent.Event(it) },
                drops.map { throw IOException("stream dropped") },
            ).collect { emit(it) }
        }

        override suspend fun resyncFromServer() {
            resyncs++
        }

        data class Listening(val songId: String, val startedAtMs: Long, val durationSeconds: Long, val skipped: Boolean)

        val listening = mutableListOf<Listening>()
        val scrobbles = mutableListOf<String>()

        override suspend fun reportCastListening(songId: String, startedAtMs: Long, durationSeconds: Long, skipped: Boolean) {
            listening += Listening(songId, startedAtMs, durationSeconds, skipped)
        }

        override suspend fun reportCastScrobble(songId: String, timestampMs: Long) {
            scrobbles += songId
        }
    }

    private class FakeSessionApi(val queue: FakeQueue) : FakeFerrotuneApi() {
        val commands = mutableListOf<SessionCommandRequest>()
        val heartbeats = mutableListOf<SessionHeartbeatRequest>()
        val positions = mutableListOf<UpdateQueuePositionRequest>()

        /** The phone is offline: every call fails. */
        var offline = false

        private fun checkOnline() {
            if (offline) throw IOException("offline")
        }

        override suspend fun updateQueuePosition(request: UpdateQueuePositionRequest): QueueSuccessResponse {
            checkOnline()
            positions += request
            queue.currentIndex = request.currentIndex
            return QueueSuccessResponse(success = true, newIndex = request.currentIndex.toLong())
        }

        override suspend fun sessionCommand(sessionId: String, request: SessionCommandRequest): SessionSuccessResponse {
            checkOnline()
            commands += request
            return SessionSuccessResponse(success = true)
        }

        override suspend fun sessionHeartbeat(sessionId: String, request: SessionHeartbeatRequest): SessionSuccessResponse {
            checkOnline()
            heartbeats += request
            return SessionSuccessResponse(success = true)
        }
    }

    private class FakeKeepAlive : CastKeepAlive {
        var running = false

        override fun start(deviceName: String?) {
            running = true
        }

        override fun stop() {
            running = false
        }
    }

    private class Harness(scope: TestScope, local: PlaybackState, val queue: FakeQueue) {
        val cast = FakeCastSession()
        val playback = FakePlayback(local, queue)
        val api = FakeSessionApi(queue)
        val route = CastRoute()
        val keepAlive = FakeKeepAlive()
        val handoff = CastPlaybackHandoff(
            cast,
            playback,
            FakeApiProvider(api),
            FakeAccounts(),
            route,
            keepAlive,
            UnconfinedTestDispatcher(scope.testScheduler),
            { scope.testScheduler.currentTime },
            { WALL_CLOCK_START + scope.testScheduler.currentTime },
            { _, _, _, _ -> },
        ).also { it.start() }
    }

    private val receiver = castClientId(TEST_CLIENT_ID)

    private companion object {
        const val WALL_CLOCK_START = 1_700_000_000_000L
    }

    private val phonePlaying = PlaybackState(
        sessionId = "session-1",
        queueIndex = 12,
        positionMs = 30_000,
        track = TrackInfo(id = "s12", url = "u", title = "Song", artist = "Artist", album = "Album", coverArtUrl = null, durationMs = 200_000),
        repeatMode = "off",
    )

    private suspend fun TestScope.casting(
        queue: FakeQueue = FakeQueue(totalCount = 100, currentIndex = 12, positionMs = 30_000),
        local: PlaybackState = phonePlaying,
        block: suspend TestScope.(Harness) -> Unit,
    ) {
        val harness = Harness(this, local, queue)
        try {
            harness.cast.connect()
            advanceTimeBy(2_000)
            block(harness)
        } finally {
            harness.handoff.stop()
        }
    }

    @Test
    fun `connecting claims the session for the receiver and loads a window of the server queue`() = runTest {
        casting { harness ->
            assertTrue(harness.playback.paused)
            val claim = harness.api.commands.single()
            assertEquals("takeOver", claim.action)
            assertEquals(receiver, claim.clientId)
            assertEquals(CAST_CLIENT_NAME, claim.clientName)
            assertEquals(30_000L, claim.positionMs)

            val (items, start) = harness.cast.loads.single()
            assertEquals((2..52).toList(), items.map { it.position })
            assertEquals(12, items[start].position)
            assertTrue(harness.route.isCasting.value)
            assertTrue(harness.keepAlive.running)
            assertEquals(receiver, harness.playback.streamClientId)
        }
    }

    @Test
    fun `a receiver that is already playing is adopted, not reloaded`() = runTest {
        val harness = Harness(this, phonePlaying, FakeQueue(totalCount = 100, currentIndex = 12))
        try {
            harness.cast.status.value = CastMediaStatus(isPlaying = true, positionMs = 90_000, songId = "s15", queuePosition = 15)
            harness.cast.connect()
            runCurrent()

            assertEquals(90_000L, harness.api.commands.single().positionMs)
            assertEquals(15, harness.api.positions.first().currentIndex)
            assertTrue(harness.cast.loads.isEmpty())
            assertEquals("s15", harness.cast.replacements.single().second.songId)
            assertEquals((5..55).toList(), harness.cast.receiverQueue.map { it.position })
        } finally {
            harness.handoff.stop()
        }
    }

    @Test
    fun `the receiver queue is extended before it runs out`() = runTest {
        casting(FakeQueue(totalCount = 100, currentIndex = 0)) { harness ->
            assertEquals((0..40).toList(), harness.cast.receiverQueue.map { it.position })

            harness.cast.playItem(30)
            runCurrent()
            assertTrue(harness.cast.appends.isEmpty())

            harness.cast.playItem(31)
            runCurrent()
            assertEquals((41..65).toList(), harness.cast.appends.single().map { it.position })
            assertEquals((0..65).toList(), harness.cast.receiverQueue.map { it.position })
        }
    }

    @Test
    fun `repeat all appends the start of the queue after its end`() = runTest {
        casting(FakeQueue(totalCount = 5, currentIndex = 0, repeatMode = "all")) { harness ->
            harness.cast.playItem(4)
            runCurrent()

            assertEquals((0..4).toList(), harness.cast.appends.single().map { it.position })
        }
    }

    @Test
    fun `the receiver is reported when its track, play state or position jumps, not on a timer`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, positionMs = 1_000)
            runCurrent()
            assertEquals(1, harness.api.heartbeats.size)
            assertEquals(12, harness.api.heartbeats.last().currentIndex)
            assertEquals(12, harness.api.positions.last().currentIndex)

            // Normal progress: nothing to report.
            advanceTimeBy(10_000)
            harness.cast.playItem(10, positionMs = 11_000)
            runCurrent()
            assertEquals(1, harness.api.heartbeats.size)

            // A seek.
            harness.cast.playItem(10, positionMs = 120_000)
            runCurrent()
            assertEquals(2, harness.api.heartbeats.size)

            // Pause.
            harness.cast.playItem(10, positionMs = 120_000, isPlaying = false)
            runCurrent()
            assertEquals(3, harness.api.heartbeats.size)
            assertFalse(harness.api.heartbeats.last().isPlaying)

            // Next track.
            harness.cast.playItem(11)
            runCurrent()
            assertEquals(4, harness.api.heartbeats.size)
            assertEquals(13, harness.api.positions.last().currentIndex)
            assertTrue(harness.api.heartbeats.all { it.clientId == receiver })
        }
    }

    /** The phone goes offline while the receiver plays on from item [from] to item [to]. */
    private fun TestScope.outage(harness: Harness, from: Int, to: Int, isPlaying: Boolean = true) {
        harness.cast.playItem(from)
        runCurrent()
        harness.api.offline = true
        harness.playback.drops.tryEmit(Unit)
        runCurrent()
        for (index in from + 1..to) {
            harness.cast.playItem(index, isPlaying = isPlaying || index < to)
            runCurrent()
        }
        harness.api.offline = false
        advanceTimeBy(5_001)
        assertEquals(2, harness.playback.streamConnects)
    }

    @Test
    fun `after an outage the server learns where the receiver is before its queue is synced`() = runTest {
        casting { harness ->
            outage(harness, from = 10, to = 12)
            assertEquals(12, harness.api.positions.last().currentIndex)

            // The server's snapshot on reconnect: the receiver still owns it.
            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = receiver, ownerClientName = CAST_CLIENT_NAME, resumePlayback = false, positionMs = null))
            runCurrent()

            assertEquals(14, harness.api.positions.last().currentIndex)
            assertEquals(14, harness.api.heartbeats.last().currentIndex)
            assertEquals(1, harness.cast.loads.size)
            assertEquals("s14", harness.cast.replacements.last().second.songId)
        }
    }

    @Test
    fun `a session the server let go during an outage is reclaimed, even while paused`() = runTest {
        casting { harness ->
            outage(harness, from = 10, to = 12, isPlaying = false)

            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = null, ownerClientName = null, resumePlayback = false, positionMs = null))
            runCurrent()

            val reclaim = harness.api.commands.last()
            assertEquals(2, harness.api.commands.size)
            assertEquals(receiver, reclaim.clientId)
            assertEquals(14, harness.api.positions.last().currentIndex)
            assertFalse(harness.api.heartbeats.last().isPlaying)
            assertEquals(1, harness.cast.loads.size)
            assertFalse(harness.cast.ended)
        }
    }

    @Test
    fun `a device that took over during an outage still ends the Cast session`() = runTest {
        casting { harness ->
            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = receiver, ownerClientName = CAST_CLIENT_NAME, resumePlayback = false, positionMs = null))
            runCurrent()
            outage(harness, from = 10, to = 11)

            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = "web-tab", ownerClientName = "ferrotune-web", resumePlayback = false, positionMs = null))
            runCurrent()

            assertTrue(harness.cast.ended)
            assertEquals(1, harness.api.commands.size)
        }
    }

    @Test
    fun `a failed report is sent again on the next status change`() = runTest {
        casting { harness ->
            harness.cast.playItem(10)
            runCurrent()
            val beats = harness.api.heartbeats.size
            harness.api.offline = true
            harness.cast.playItem(11)
            runCurrent()
            harness.api.offline = false

            harness.cast.playItem(11, positionMs = 1_000)
            runCurrent()

            assertEquals(beats + 1, harness.api.heartbeats.size)
            assertEquals(13, harness.api.positions.last().currentIndex)
        }
    }

    @Test
    fun `a receiver stuck buffering is asked for the stream again, then reloaded`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, positionMs = 60_000)
            runCurrent()
            val stuck = harness.cast.status.value.copy(isBuffering = true)
            harness.cast.status.value = stuck
            runCurrent()

            advanceTimeBy(11_000)
            assertTrue(harness.cast.commands.none { it.startsWith("seek") })
            advanceTimeBy(1_001)
            assertEquals(listOf("seek:60000"), harness.cast.commands)

            // Still stuck: another seek, then a reload with fresh URLs.
            harness.cast.status.value = stuck.copy(positionMs = 60_001)
            runCurrent()
            advanceTimeBy(12_001)
            assertEquals(listOf("seek:60000", "seek:60001"), harness.cast.commands)
            harness.cast.status.value = stuck.copy(positionMs = 60_002)
            runCurrent()
            advanceTimeBy(12_001)
            assertEquals(2, harness.cast.loads.size)
            assertEquals(60_002L, harness.cast.lastLoadStartMs)
        }
    }

    @Test
    fun `buffering that ends on its own is left alone`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, positionMs = 60_000)
            runCurrent()
            harness.cast.status.value = harness.cast.status.value.copy(isBuffering = true)
            runCurrent()
            advanceTimeBy(5_000)
            harness.cast.playItem(10, positionMs = 60_000)
            runCurrent()
            advanceTimeBy(30_000)

            assertTrue(harness.cast.commands.isEmpty())
            assertEquals(1, harness.cast.loads.size)
        }
    }

    @Test
    fun `a new queue started elsewhere is loaded on the receiver`() = runTest {
        casting { harness ->
            harness.queue.songIds = List(100) { "new$it" }
            harness.queue.currentIndex = 0
            harness.queue.positionMs = 0
            harness.playback.events.emit(SessionEvent.QueueChanged)
            runCurrent()

            val (items, start) = harness.cast.loads.last()
            assertEquals("new0", items[start].songId)
            assertEquals(2, harness.cast.loads.size)
        }
    }

    @Test
    fun `queue edits replace the receiver's queue around the playing track`() = runTest {
        casting { harness ->
            harness.cast.playItem(10)
            runCurrent()
            harness.queue.songIds = harness.queue.songIds.toMutableList().apply { add(13, "added") }.take(100)
            harness.playback.events.emit(SessionEvent.QueueUpdated(sourceClientId = null))
            runCurrent()

            val (_, current, after) = harness.cast.replacements.single()
            assertEquals("s12", current.songId)
            assertEquals("added", after.first().songId)
            assertEquals(1, harness.cast.loads.size)

            // The receiver's own position updates echo back; they change nothing.
            harness.playback.events.emit(SessionEvent.QueueUpdated(sourceClientId = receiver))
            runCurrent()
            assertEquals(1, harness.cast.replacements.size)
        }
    }

    @Test
    fun `an edit that removes the playing entry reloads the receiver at the server's current entry`() = runTest {
        casting { harness ->
            harness.cast.playItem(10)
            runCurrent()
            harness.queue.songIds = harness.queue.songIds.toMutableList().apply { removeAt(12) } + "tail"
            harness.playback.events.emit(SessionEvent.QueueUpdated(sourceClientId = null))
            runCurrent()

            val (items, start) = harness.cast.loads.last()
            assertEquals("s13", items[start].songId)
            assertTrue(harness.cast.replacements.isEmpty())
        }
    }

    @Test
    fun `remote commands drive the receiver`() = runTest {
        casting { harness ->
            harness.playback.events.emit(SessionEvent.PlaybackCommand("pause", clientId = null, positionMs = null, currentIndex = null))
            harness.playback.events.emit(SessionEvent.PlaybackCommand("next", clientId = null, positionMs = null, currentIndex = null))
            harness.playback.events.emit(SessionEvent.PlaybackCommand("seek", clientId = null, positionMs = 5_000, currentIndex = null))
            runCurrent()

            assertEquals(listOf("pause", "next", "seek:5000"), harness.cast.commands)
        }
    }

    @Test
    fun `the session is reclaimed when the server cleared it while the receiver plays`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, isPlaying = false)
            runCurrent()
            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = null, ownerClientName = null, resumePlayback = false, positionMs = null))
            runCurrent()
            assertEquals(1, harness.api.commands.size)

            advanceTimeBy(60_000)
            harness.cast.playItem(10, positionMs = 1_000)
            runCurrent()

            val reclaim = harness.api.commands.last()
            assertEquals(2, harness.api.commands.size)
            assertEquals(receiver, reclaim.clientId)
        }
    }

    @Test
    fun `another device taking over ends the Cast session without handing back to the phone`() = runTest {
        casting { harness ->
            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = receiver, ownerClientName = CAST_CLIENT_NAME, resumePlayback = false, positionMs = null))
            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = "web-tab", ownerClientName = "ferrotune-web", resumePlayback = true, positionMs = null))
            runCurrent()

            assertTrue(harness.cast.ended)
            assertEquals(1, harness.api.commands.size)
            assertEquals(0, harness.playback.resyncs)
            assertFalse(harness.route.isCasting.value)
            assertFalse(harness.keepAlive.running)
        }
    }

    @Test
    fun `disconnecting hands the session back to the phone, paused where the receiver stopped`() = runTest {
        casting { harness ->
            harness.cast.playItem(12, positionMs = 42_000)
            runCurrent()
            harness.cast.disconnect()
            runCurrent()

            val finalBeat = harness.api.heartbeats.last()
            assertEquals(receiver, finalBeat.clientId)
            assertFalse(finalBeat.isPlaying)
            val finalPosition = harness.api.positions.last()
            assertEquals(receiver, finalPosition.clientId)
            assertEquals(14, finalPosition.currentIndex)
            val handBack = harness.api.commands.last()
            assertEquals(TEST_CLIENT_ID, handBack.clientId)
            assertEquals(false, handBack.resumePlayback)
            assertEquals(false, handBack.wakeTarget)
            assertEquals(42_000L, handBack.positionMs)
            assertEquals(14, handBack.currentIndex)
            assertEquals(1, harness.playback.resyncs)
            assertFalse(harness.keepAlive.running)
        }
    }

    @Test
    fun `a suspended session keeps casting instead of handing back to the phone`() = runTest {
        casting { harness ->
            harness.cast.suspend()
            runCurrent()
            harness.cast.connect()
            advanceTimeBy(5_001)

            assertEquals(1, harness.api.commands.size)
            assertEquals(1, harness.cast.loads.size)
            assertEquals(0, harness.playback.resyncs)
        }
    }

    @Test
    fun `a session resumed before the playback session exists is claimed once it does`() = runTest {
        val harness = Harness(this, phonePlaying.copy(sessionId = null), FakeQueue(totalCount = 100, currentIndex = 12))
        try {
            harness.cast.status.value = CastMediaStatus(isPlaying = true, positionMs = 5_000, songId = "s13", queuePosition = 13)
            harness.cast.connect()
            runCurrent()
            assertTrue(harness.api.commands.isEmpty())

            harness.playback.state.value = phonePlaying
            runCurrent()

            assertEquals(receiver, harness.api.commands.single().clientId)
        } finally {
            harness.handoff.stop()
        }
    }

    @Test
    fun `a session that ends before it was claimed is not handed back`() = runTest {
        val harness = Harness(this, phonePlaying.copy(sessionId = null), FakeQueue(totalCount = 100, currentIndex = 12))
        try {
            harness.cast.connect()
            runCurrent()
            harness.cast.disconnect()
            runCurrent()

            assertTrue(harness.api.commands.isEmpty())
            assertEquals(0, harness.playback.resyncs)
        } finally {
            harness.handoff.stop()
        }
    }

    @Test
    fun `the app starting while not casting changes nothing`() = runTest {
        val harness = Harness(this, phonePlaying, FakeQueue(totalCount = 100, currentIndex = 12))
        try {
            runCurrent()
            assertTrue(harness.api.commands.isEmpty())
            assertEquals(0, harness.playback.resyncs)
            assertFalse(harness.playback.paused)
            assertFalse(harness.route.isCasting.value)
        } finally {
            harness.handoff.stop()
        }
    }

    @Test
    fun `plays on the receiver record listening time and scrobbles at track changes`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, durationMs = 200_000)
            runCurrent()
            val startedAt = WALL_CLOCK_START + testScheduler.currentTime
            advanceTimeBy(150_000)
            // The receiver moves on by itself; statuses come only on changes.
            harness.cast.playItem(11, durationMs = 180_000)
            runCurrent()

            val play = harness.playback.listening.single()
            assertEquals("s12", play.songId)
            assertEquals(startedAt, play.startedAtMs)
            assertEquals(150L, play.durationSeconds)
            assertFalse(play.skipped)
            assertEquals(listOf("s12"), harness.playback.scrobbles)
        }
    }

    @Test
    fun `a late status counts no more than the rest of the track`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, positionMs = 170_000, durationMs = 200_000)
            runCurrent()
            // The phone slept through the track change.
            advanceTimeBy(600_000)
            harness.cast.playItem(11, durationMs = 180_000)
            runCurrent()

            assertEquals(30L, harness.playback.listening.single().durationSeconds)
            assertTrue(harness.playback.scrobbles.isEmpty())
        }
    }

    @Test
    fun `pausing records the time so far and the play continues after resuming`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, durationMs = 200_000)
            runCurrent()
            advanceTimeBy(40_000)
            harness.cast.playItem(10, positionMs = 40_000, isPlaying = false, durationMs = 200_000)
            runCurrent()
            assertEquals(listOf(40L), harness.playback.listening.map { it.durationSeconds })

            advanceTimeBy(300_000)
            harness.cast.playItem(10, positionMs = 40_000, durationMs = 200_000)
            runCurrent()
            advanceTimeBy(80_000)
            harness.cast.playItem(10, positionMs = 120_000, isPlaying = false, durationMs = 200_000)
            runCurrent()

            val (first, second) = harness.playback.listening
            assertEquals(first.startedAtMs, second.startedAtMs)
            assertEquals(120L, second.durationSeconds)
            assertEquals(listOf("s12"), harness.playback.scrobbles)
        }
    }

    @Test
    fun `skipping from the phone marks the play skipped`() = runTest {
        casting { harness ->
            harness.cast.playItem(10, durationMs = 200_000)
            harness.playback.events.emit(SessionEvent.OwnerChanged(ownerClientId = receiver, ownerClientName = CAST_CLIENT_NAME, resumePlayback = false, positionMs = null))
            runCurrent()
            advanceTimeBy(20_000)
            harness.playback.events.emit(SessionEvent.PlaybackCommand("next", clientId = null, positionMs = null, currentIndex = null))
            runCurrent()
            harness.cast.playItem(11, durationMs = 180_000)
            runCurrent()

            val play = harness.playback.listening.single()
            assertEquals(20L, play.durationSeconds)
            assertTrue(play.skipped)
            assertTrue(harness.playback.scrobbles.isEmpty())
        }
    }

    @Test
    fun `ending the Cast session records the play in progress`() = runTest {
        casting { harness ->
            harness.cast.playItem(12, durationMs = 200_000)
            runCurrent()
            advanceTimeBy(120_000)
            harness.cast.disconnect()
            runCurrent()

            // Reports of one play may repeat (the server keeps one session per play).
            assertEquals(setOf(120L), harness.playback.listening.map { it.durationSeconds }.toSet())
            assertEquals(listOf("s14"), harness.playback.scrobbles)
        }
    }
}

private fun item(songId: String, position: Int) = CastMediaItem(
    songId = songId,
    url = "http://server/api/stream?id=$songId",
    contentType = "audio/ogg",
    title = "Song $songId",
    artist = "Artist",
    album = null,
    coverArtUrl = null,
    durationMs = 200_000,
    position = position,
)
