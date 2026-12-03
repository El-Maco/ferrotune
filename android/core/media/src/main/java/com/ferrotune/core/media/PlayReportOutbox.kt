package com.ferrotune.core.media

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * A listening session or scrobble on its way to the server. The server treats
 * a repeated report as the same play, so it can be sent again whenever it is
 * unclear whether it arrived.
 */
internal data class PlayReport(
    /** Who listened ([playReportAccount]); reports are only sent as that account. */
    val account: String,
    val path: String,
    /** Identifies the play: a newer report with the same key replaces this one. */
    val key: String,
    val body: String,
)

internal fun playReportAccount(config: SessionConfig): String =
    "${config.username.orEmpty()}@${config.serverUrl}"

internal fun listeningReport(account: String, update: NativeListeningUpdate) = PlayReport(
    account = account,
    path = "/api/listening",
    key = "listening:${update.songId}:${update.startedAtMs}",
    body = JSONObject()
        .put("songId", update.songId)
        .put("startedAt", update.startedAtMs)
        .put("durationSeconds", update.durationSeconds)
        .put("skipped", update.skipped)
        .toString(),
)

/**
 * Play reports kept on disk until the server has them, so listening offline or
 * through a dead spot still counts, and so does a track the app died in.
 */
internal class PlayReportOutbox(
    private val file: File,
    private val maxReports: Int = 5_000,
) {
    private val reports = load()

    @Synchronized
    fun add(report: PlayReport) {
        reports.removeAll { it.account == report.account && it.key == report.key }
        reports.add(report)
        while (reports.size > maxReports) reports.removeAt(0)
        save()
    }

    /**
     * Sends [account]'s reports, oldest first. [send] returns the HTTP status
     * or throws when the server can't be reached; the rest then waits for the
     * next flush. Reports the server refuses for good are dropped.
     */
    fun flush(account: String, send: (PlayReport) -> Int, onSent: (PlayReport) -> Unit = {}) {
        for (report in pending(account)) {
            val status = send(report)
            if (status !in 200..299 && isRetryable(status)) {
                throw IOException("Play report ${report.path} failed with HTTP $status")
            }
            remove(report)
            if (status in 200..299) onSent(report)
        }
    }

    @Synchronized
    fun pending(account: String): List<PlayReport> = reports.filter { it.account == account }

    /** By identity: a newer report of the same play must stay. */
    @Synchronized
    private fun remove(report: PlayReport) {
        if (reports.removeAll { it === report }) save()
    }

    companion object {
        @Volatile
        private var instance: PlayReportOutbox? = null

        /** One per process: a stopping service may still be sending when the next one starts. */
        fun get(context: Context): PlayReportOutbox = instance ?: synchronized(this) {
            instance ?: PlayReportOutbox(File(context.filesDir, "play-reports.json")).also { instance = it }
        }
    }

    private fun isRetryable(status: Int): Boolean =
        status >= 500 || status in setOf(401, 403, 408, 429)

    private fun load(): MutableList<PlayReport> = try {
        val array = JSONArray(file.readText())
        MutableList(array.length()) { index ->
            val json = array.getJSONObject(index)
            PlayReport(
                account = json.getString("account"),
                path = json.getString("path"),
                key = json.getString("key"),
                body = json.getString("body"),
            )
        }
    } catch (_: Exception) {
        // No file yet, or one that can't be read.
        mutableListOf()
    }

    private fun save() {
        val array = JSONArray()
        reports.forEach { report ->
            array.put(
                JSONObject()
                    .put("account", report.account)
                    .put("path", report.path)
                    .put("key", report.key)
                    .put("body", report.body),
            )
        }
        try {
            val temporary = File(file.path + ".tmp")
            temporary.writeText(array.toString())
            if (!temporary.renameTo(file)) throw IOException("rename failed")
        } catch (e: IOException) {
            NativeAudioLogger.warn(
                "PlayReportOutbox",
                "play_report_save_failed",
                "Failed to store play reports",
                mapOf("reports" to reports.size),
                e,
            )
        }
    }
}
