package com.reelhouse.tv.data

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class DlState { QUEUED, RUNNING, DONE, FAILED }

/** A movie or episode saved (or being saved) to the device for watching without the server. */
data class DownloadItem(
    val key: String,
    val titleKey: String,
    val title: String,
    val subtitle: String?,
    val poster: String?,
    /** The stream URL, used to download and as a fallback if the saved file won't play. */
    val url: String,
    val fileName: String,
    val season: Int,
    val episode: Int,
    val added: Long,
    val state: DlState = DlState.QUEUED,
    val dmId: Long = -1,
    val bytes: Long = 0,
    val total: Long = 0,
    val error: String? = null,
    /** True while the system is holding the download, e.g. waiting for Wi-Fi or for the network to return. */
    val waiting: String? = null,
) {
    val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/**
 * Saves movies and episodes with Android's DownloadManager, one at a time so a download never
 * takes more than one of the provider's connections. Files live in the app's own storage and are
 * removed if the app is uninstalled.
 */
class Downloads(ctx: Context) {
    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    var allowMobileData: Boolean
        get() = sp.getBoolean("mobile_data", false)
        set(v) = sp.edit().putBoolean("mobile_data", v).apply()

    fun all(): List<DownloadItem> = synchronized(LOCK) { load() }

    fun get(key: String): DownloadItem? = all().firstOrNull { it.key == key }

    /** The saved file for [key], if it finished downloading and is still on the device. */
    fun localFile(key: String): File? {
        val d = get(key) ?: return null
        if (d.state != DlState.DONE) return null
        return file(d.fileName).takeIf { it.isFile && it.length() > 0 }
    }

    /** Adds to the queue. Already-saved or queued items are left alone; failed ones are retried. */
    fun enqueue(items: List<DownloadItem>) = synchronized(LOCK) {
        val list = load().toMutableList()
        for (item in items) {
            val i = list.indexOfFirst { it.key == item.key }
            if (i >= 0) {
                if (list[i].state == DlState.FAILED) list[i] = item.copy(added = list[i].added)
            } else {
                list += item
            }
        }
        save(list)
        pumpLocked()
    }

    fun retry(key: String) = synchronized(LOCK) {
        save(load().map { if (it.key == key && it.state == DlState.FAILED) it.copy(state = DlState.QUEUED, error = null, dmId = -1) else it })
        pumpLocked()
    }

    /** Cancels a download or deletes a saved file. */
    fun remove(key: String) = synchronized(LOCK) {
        val list = load()
        val d = list.firstOrNull { it.key == key } ?: return@synchronized
        if (d.dmId >= 0) runCatching { dm.remove(d.dmId) }
        file(d.fileName).delete()
        save(list.filter { it.key != key })
        pumpLocked()
    }

    /** Brings records up to date with DownloadManager, then starts the next queued item if nothing is running. */
    fun refresh(): List<DownloadItem> = synchronized(LOCK) {
        pumpLocked()
        load()
    }

    fun usedBytes(): Long = all().filter { it.state == DlState.DONE }.sumOf { file(it.fileName).length() }

    fun freeBytes(): Long = runCatching { StatFs(dir().path).availableBytes }.getOrDefault(0L)

    // ---------- internals ----------

    private fun pumpLocked() {
        var list = load().map {
            when {
                it.state == DlState.RUNNING -> reconcile(it)
                it.state == DlState.DONE && !file(it.fileName).isFile ->
                    it.copy(state = DlState.FAILED, dmId = -1, error = "The saved file was deleted.")
                else -> it
            }
        }
        if (list.none { it.state == DlState.RUNNING }) {
            val next = list.filter { it.state == DlState.QUEUED }.minByOrNull { it.added }
            if (next != null) list = list.map { if (it.key == next.key) start(it) else it }
        }
        save(list)
    }

    private fun start(d: DownloadItem): DownloadItem {
        return try {
            file(d.fileName).delete()
            val req = DownloadManager.Request(Uri.parse(d.url))
                .addRequestHeader("User-Agent", USER_AGENT)
                .setTitle(listOfNotNull(d.title, d.subtitle).joinToString(" · "))
                .setDescription("Reelhouse download")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationUri(Uri.fromFile(file(d.fileName)))
                .setAllowedOverMetered(allowMobileData)
                .setAllowedOverRoaming(false)
            d.copy(state = DlState.RUNNING, dmId = dm.enqueue(req), bytes = 0, total = 0, error = null, waiting = null)
        } catch (e: Exception) {
            d.copy(state = DlState.FAILED, error = "Couldn't start the download (${e.message ?: e.javaClass.simpleName})")
        }
    }

    private fun reconcile(d: DownloadItem): DownloadItem {
        val c = runCatching { dm.query(DownloadManager.Query().setFilterById(d.dmId)) }.getOrNull()
            ?: return d.copy(state = DlState.FAILED, error = "The download was cancelled.", dmId = -1)
        c.use {
            if (!it.moveToFirst()) return d.copy(state = DlState.FAILED, error = "The download was cancelled.", dmId = -1)
            val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            val bytes = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> d.copy(state = DlState.DONE, bytes = bytes, total = maxOf(total, bytes), waiting = null)
                DownloadManager.STATUS_FAILED -> {
                    runCatching { dm.remove(d.dmId) }
                    file(d.fileName).delete()
                    d.copy(state = DlState.FAILED, dmId = -1, error = failure(reason), waiting = null)
                }
                DownloadManager.STATUS_PAUSED -> d.copy(bytes = bytes, total = total, waiting = paused(reason))
                else -> d.copy(bytes = bytes, total = total, waiting = if (status == DownloadManager.STATUS_PENDING) "Starting…" else null)
            }
        }
    }

    private fun paused(reason: Int) = when (reason) {
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi"
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for a connection"
        DownloadManager.PAUSED_WAITING_TO_RETRY -> "Connection dropped, retrying"
        else -> "Paused"
    }

    private fun failure(reason: Int) = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage on this device."
        DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME -> "The connection broke and couldn't resume."
        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "The server redirected too many times."
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "The server refused the download."
        in 400..599 -> "The server refused the download (HTTP $reason)." +
            if (reason == 403 || reason == 429 || reason == 458) " Your plan may not allow another connection right now." else ""
        else -> "The download failed."
    }

    private fun dir(): File {
        val base = app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(app.filesDir, "movies")
        return File(base, "reelhouse").apply { mkdirs() }
    }

    private fun file(name: String) = File(dir(), name)

    private fun load(): List<DownloadItem> {
        val a = runCatching { JSONArray(sp.getString("items", "[]") ?: "[]") }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            DownloadItem(
                key = o.optString("key"),
                titleKey = o.optString("titleKey"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle").ifEmpty { null },
                poster = o.optString("poster").ifEmpty { null },
                url = o.optString("url"),
                fileName = o.optString("file"),
                season = o.optInt("season"),
                episode = o.optInt("episode"),
                added = o.optLong("added"),
                state = runCatching { DlState.valueOf(o.optString("state")) }.getOrDefault(DlState.FAILED),
                dmId = o.optLong("dmId", -1),
                bytes = o.optLong("bytes"),
                total = o.optLong("total"),
                error = o.optString("error").ifEmpty { null },
                waiting = o.optString("waiting").ifEmpty { null },
            )
        }
    }

    private fun save(list: List<DownloadItem>) {
        val a = JSONArray()
        list.forEach { d ->
            a.put(
                JSONObject()
                    .put("key", d.key).put("titleKey", d.titleKey).put("title", d.title)
                    .put("subtitle", d.subtitle ?: "").put("poster", d.poster ?: "").put("url", d.url)
                    .put("file", d.fileName).put("season", d.season).put("episode", d.episode)
                    .put("added", d.added).put("state", d.state.name).put("dmId", d.dmId)
                    .put("bytes", d.bytes).put("total", d.total).put("error", d.error ?: "")
                    .put("waiting", d.waiting ?: "")
            )
        }
        sp.edit().putString("items", a.toString()).commit()
    }

    companion object {
        private val LOCK = Any()

        /** A file name for [key] keeping the stream's extension, e.g. "E_4567.mkv". */
        fun fileNameFor(key: String, url: String): String {
            val ext = url.substringAfterLast('/').substringAfterLast('.', "").substringBefore('?')
                .lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) } ?: "mp4"
            return key.replace(Regex("[^A-Za-z0-9]"), "_") + "." + ext
        }
    }
}

/** Starts the next queued download when one finishes, even if the app isn't open. */
class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val pending = goAsync()
        Thread {
            try {
                Downloads(context).refresh()
            } finally {
                pending.finish()
            }
        }.start()
    }
}
