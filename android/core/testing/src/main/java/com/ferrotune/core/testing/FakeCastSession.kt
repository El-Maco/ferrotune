package com.ferrotune.core.testing

import com.ferrotune.core.media.cast.CastConnectionState
import com.ferrotune.core.media.cast.CastMediaItem
import com.ferrotune.core.media.cast.CastMediaStatus
import com.ferrotune.core.media.cast.CastSessionPort
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * [CastSessionPort] whose connection and receiver status tests set directly.
 * Keeps the receiver queue as the list of items loaded, appended and replaced.
 */
class FakeCastSession : CastSessionPort {
    override val state = MutableStateFlow(CastConnectionState())
    override val status = MutableStateFlow(CastMediaStatus())

    /** Every `loadQueue` call: the items and the start index. */
    val loads = mutableListOf<Pair<List<CastMediaItem>, Int>>()

    /** The start position of the last `loadQueue` call. */
    var lastLoadStartMs: Long? = null
    val appends = mutableListOf<List<CastMediaItem>>()
    val replacements = mutableListOf<Triple<List<CastMediaItem>, CastMediaItem, List<CastMediaItem>>>()
    val commands = mutableListOf<String>()
    var receiverQueue: List<CastMediaItem> = emptyList()
    var canReplaceInPlace = true
    var ended = false

    override suspend fun loadQueue(items: List<CastMediaItem>, startIndex: Int, startTimeMs: Long, repeatMode: String): Boolean {
        loads += items to startIndex
        lastLoadStartMs = startTimeMs
        receiverQueue = items
        return true
    }

    override suspend fun appendItems(items: List<CastMediaItem>): Boolean {
        appends += items
        receiverQueue = receiverQueue + items
        return true
    }

    override suspend fun replaceAroundCurrent(
        before: List<CastMediaItem>,
        current: CastMediaItem,
        after: List<CastMediaItem>,
    ): Boolean {
        if (!canReplaceInPlace) return false
        replacements += Triple(before, current, after)
        receiverQueue = before + current + after
        return true
    }

    override suspend fun setRepeatMode(repeatMode: String): Boolean {
        commands += "repeat:$repeatMode"
        return true
    }

    override fun play() {
        commands += "play"
    }

    override fun pause() {
        commands += "pause"
    }

    override fun next() {
        commands += "next"
    }

    override fun previous() {
        commands += "previous"
    }

    override fun seek(positionMs: Long) {
        commands += "seek:$positionMs"
    }

    override fun endCasting() {
        ended = true
        disconnect()
    }

    fun connect(deviceName: String = "Living Room") {
        state.value = CastConnectionState(
            available = true,
            connectionState = CastConnectionState.STATE_CONNECTED,
            deviceName = deviceName,
            sessionActive = true,
        )
    }

    /** The connection drops while the Cast session lives on (the SDK reconnects). */
    fun suspend() {
        state.value = state.value.copy(connectionState = CastConnectionState.STATE_CONNECTING)
    }

    fun disconnect() {
        state.value = CastConnectionState(available = true, connectionState = CastConnectionState.STATE_AVAILABLE)
        status.value = CastMediaStatus()
    }

    /** The receiver plays its queue item at [index] (an index into [receiverQueue]). */
    fun playItem(index: Int, positionMs: Long = 0, isPlaying: Boolean = true, durationMs: Long = 0) {
        val item = receiverQueue[index]
        status.value = CastMediaStatus(
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            songId = item.songId,
            queuePosition = item.position,
            title = item.title,
            artist = item.artist,
        )
    }
}
