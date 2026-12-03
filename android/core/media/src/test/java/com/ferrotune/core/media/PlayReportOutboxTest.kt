package com.ferrotune.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PlayReportOutboxTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "play-reports.json") }

    private fun report(key: String, body: String = key, account: String = "sam@server") =
        PlayReport(account = account, path = "/api/listening", key = key, body = body)

    @Test
    fun reportsSurviveARestartAndAreSentInOrder() {
        PlayReportOutbox(file).apply {
            add(report("a"))
            add(report("b"))
        }

        val sent = mutableListOf<String>()
        PlayReportOutbox(file).flush("sam@server", send = { sent.add(it.key); 200 })

        assertEquals(listOf("a", "b"), sent)
        assertTrue(PlayReportOutbox(file).pending("sam@server").isEmpty())
    }

    @Test
    fun aNewerReportReplacesTheSamePlay() {
        val outbox = PlayReportOutbox(file)
        outbox.add(report("a", body = "30"))
        outbox.add(report("a", body = "60"))

        assertEquals(listOf("60"), outbox.pending("sam@server").map { it.body })
    }

    @Test
    fun unreachableServerKeepsEverythingNotYetSent() {
        val outbox = PlayReportOutbox(file)
        listOf("a", "b", "c").forEach { outbox.add(report(it)) }

        assertThrows(IOException::class.java) {
            outbox.flush("sam@server", send = { if (it.key == "b") throw IOException("offline") else 204 })
        }
        assertEquals(listOf("b", "c"), outbox.pending("sam@server").map { it.key })

        assertThrows(IOException::class.java) { outbox.flush("sam@server", send = { 503 }) }
        assertEquals(listOf("b", "c"), outbox.pending("sam@server").map { it.key })
    }

    @Test
    fun refusedReportsAreDroppedWithoutHoldingUpTheRest() {
        val outbox = PlayReportOutbox(file)
        listOf("deleted-song", "b").forEach { outbox.add(report(it)) }

        val sent = mutableListOf<String>()
        outbox.flush(
            "sam@server",
            send = { if (it.key == "b") 200 else 404 },
            onSent = { sent.add(it.key) },
        )

        assertEquals(listOf("b"), sent)
        assertTrue(outbox.pending("sam@server").isEmpty())
    }

    @Test
    fun anUpdateStoredWhileSendingIsKept() {
        val outbox = PlayReportOutbox(file)
        outbox.add(report("a", body = "30"))
        outbox.flush("sam@server", send = { outbox.add(report("a", body = "60")); 200 })

        assertEquals(listOf("60"), outbox.pending("sam@server").map { it.body })
    }

    @Test
    fun reportsWaitForTheirOwnAccount() {
        val outbox = PlayReportOutbox(file)
        outbox.add(report("a", account = "kim@server"))
        outbox.flush("sam@server", send = { error("must not send") })

        assertEquals(1, outbox.pending("kim@server").size)
    }
}
