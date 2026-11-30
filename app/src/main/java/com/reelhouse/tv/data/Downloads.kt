package com.reelhouse.tv.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

enum class DlState { QUEUED, RUNNING, DONE, FAILED }

/** A movie or episode saved (or being saved) for watching without the server. */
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
    /** Where this item is saved ("file:/storage/…" or "tree:content://…"), fixed when it was queued. */
    val target: String,
    val state: DlState = DlState.QUEUED,
    val bytes: Long = 0,
    val total: Long = 0,
    val error: String? = null,
    /** Why a running download is held up, e.g. waiting for Wi-Fi or for the drive. */
    val waiting: String? = null,
) {
    val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** A place downloads can go: a drive the app found, or a folder the person picked. */
data class DownloadLocation(
    val id: String,
    val label: String,
    val detail: String,
    val removable: Boolean,
    val freeBytes: Long,
)

/** Reads and writes files in one download location. */
interface DownloadStore {
    val available: Boolean
    fun length(name: String): Long
    /** Opens [name] for writing, appending if [append], otherwise from empty. */
    fun open(name: String, append: Boolean): OutputStream
    fun delete(name: String)
    fun playUri(name: String): Uri?
    fun freeBytes(): Long
}

private class FileStore(private val dir: File) : DownloadStore {
    override val available: Boolean
        get() = runCatching {
            Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED && (dir.isDirectory || dir.mkdirs())
        }.getOrDefault(false)

    override fun length(name: String) = File(dir, name).length()
    override fun open(name: String, append: Boolean): OutputStream = FileOutputStream(File(dir, name), append)
    override fun delete(name: String) { File(dir, name).delete() }
    override fun playUri(name: String): Uri? = File(dir, name).takeIf { it.isFile && it.length() > 0 }?.let { Uri.fromFile(it) }
    override fun freeBytes() = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(-1L)
}

/** A folder the person picked with the system folder picker (works with USB drives and SD cards). */
private class TreeStore(private val ctx: Context, private val tree: Uri) : DownloadStore {
    private val cr = ctx.contentResolver

    private fun folder(): DocumentFile? {
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: return null
        if (!root.canWrite()) return null
        return root.findFile(FOLDER)?.takeIf { it.isDirectory } ?: root.createDirectory(FOLDER)
    }

    private fun find(name: String): DocumentFile? = folder()?.findFile(name)

    override val available: Boolean get() = runCatching { folder() != null }.getOrDefault(false)

    override fun length(name: String) = find(name)?.length() ?: 0L

    override fun open(name: String, append: Boolean): OutputStream {
        val f = find(name) ?: folder()?.createFile("application/octet-stream", name)
            ?: throw java.io.IOException("Can't write to the download folder. Is the drive connected?")
        return cr.openOutputStream(f.uri, if (append) "wa" else "wt")
            ?: throw java.io.IOException("Can't write to the download folder.")
    }

    override fun delete(name: String) { runCatching { find(name)?.delete() } }

    override fun playUri(name: String): Uri? = find(name)?.takeIf { it.length() > 0 }?.uri

    override fun freeBytes(): Long = runCatching {
        val rootId = DocumentsContract.getTreeDocumentId(tree).substringBefore(':')
        cr.query(
            DocumentsContract.buildRootsUri(tree.authority),
            arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_AVAILABLE_BYTES),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) if (c.getString(0) == rootId) return@runCatching c.getLong(1)
            -1L
        } ?: -1L
    }.getOrDefault(-1L)

    companion object {
        const val FOLDER = "Reelhouse"
    }
}

/**
 * The download queue and where downloads are saved. Nothing downloads until the person has chosen
 * a location. [DownloadService] does the downloading, one item at a time, so it never uses more
 * than one of the provider's connections.
 */
class Downloads(ctx: Context) {
    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("downloads", Context.MODE_PRIVATE)

    var allowMobileData: Boolean
        get() = sp.getBoolean("mobile_data", false)
        set(v) = sp.edit().putBoolean("mobile_data", v).apply()

    /** The chosen location for new downloads, or null if the person hasn't picked one yet. */
    val target: String? get() = sp.getString("target", null)

    fun setTarget(id: String) {
        sp.edit().putString("target", id).apply()
    }

    /** Takes lasting access to a folder from the system picker and makes it the download location. */
    fun setTreeTarget(uri: Uri) {
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        setTarget("tree:$uri")
    }

    fun store(target: String): DownloadStore = when {
        target.startsWith("tree:") -> TreeStore(app, Uri.parse(target.removePrefix("tree:")))
        else -> FileStore(File(target.removePrefix("file:")))
    }

    /** Drives this device can save to directly, removable ones first, plus the picked folder if any. */
    fun locations(): List<DownloadLocation> {
        val sm = app.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        val drives = app.getExternalFilesDirs(Environment.DIRECTORY_MOVIES).filterNotNull().mapNotNull { dir ->
            if (runCatching { Environment.getExternalStorageState(dir) }.getOrNull() != Environment.MEDIA_MOUNTED) return@mapNotNull null
            val vol = if (Build.VERSION.SDK_INT >= 24) runCatching { sm.getStorageVolume(dir) }.getOrNull() else null
            val removable = vol?.isRemovable ?: runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(false)
            val name = vol?.getDescription(app) ?: if (removable) "External drive" else "Internal storage"
            DownloadLocation(
                id = "file:${dir.absolutePath}",
                label = name,
                detail = if (removable) "Removable drive · files are deleted if you uninstall Reelhouse"
                else "This device's built-in storage",
                removable = removable,
                freeBytes = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(-1L),
            )
        }.sortedByDescending { it.removable }
        val picked = target?.takeIf { it.startsWith("tree:") }?.let { t ->
            DownloadLocation(t, treeLabel(Uri.parse(t.removePrefix("tree:"))), "Folder you picked", true, store(t).freeBytes())
        }
        return listOfNotNull(picked) + drives
    }

    fun label(target: String?): String? {
        target ?: return null
        if (target.startsWith("tree:")) return treeLabel(Uri.parse(target.removePrefix("tree:")))
        return locations().firstOrNull { it.id == target }?.label ?: "Saved location (not connected)"
    }

    private fun treeLabel(uri: Uri): String {
        val folder = runCatching { DocumentFile.fromTreeUri(app, uri)?.name }.getOrNull()
        val root = runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(uri).substringBefore(':')
            app.contentResolver.query(
                DocumentsContract.buildRootsUri(uri.authority),
                arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_TITLE),
                null, null, null,
            )?.use { c ->
                var t: String? = null
                while (c.moveToNext()) if (c.getString(0) == rootId) t = c.getString(1)
                t
            }
        }.getOrNull()
        return listOfNotNull(root, folder?.takeIf { it != root }).joinToString(" › ").ifBlank { "Picked folder" } +
            " › ${TreeStore.FOLDER}"
    }

    // ---------- queue ----------

    fun all(): List<DownloadItem> = synchronized(LOCK) { load() }

    fun get(key: String): DownloadItem? = all().firstOrNull { it.key == key }

    /** Where to play [key] from, if it finished downloading and its drive is connected. */
    fun playUri(key: String): Uri? {
        val d = get(key)?.takeIf { it.state == DlState.DONE } ?: return null
        return runCatching { store(d.target).playUri(d.fileName) }.getOrNull()
    }

    /** Adds to the queue at the chosen location. Saved or queued items are left alone; failed ones are retried. */
    fun enqueue(items: List<DownloadItem>) = synchronized(LOCK) {
        val t = target ?: return@synchronized
        val list = load().toMutableList()
        for (item in items) {
            val i = list.indexOfFirst { it.key == item.key }
            if (i < 0) list += item.copy(target = t)
            else if (list[i].state == DlState.FAILED) list[i] = list[i].copy(state = DlState.QUEUED, error = null)
        }
        save(list)
    }

    fun retry(key: String) = update(key) { if (it.state == DlState.FAILED) it.copy(state = DlState.QUEUED, error = null) else it }

    /** Cancels a download or deletes a saved file. A running download notices and stops. */
    fun remove(key: String) {
        val d = synchronized(LOCK) {
            val list = load()
            list.firstOrNull { it.key == key }?.also { save(list.filter { it.key != key }) }
        } ?: return
        runCatching { store(d.target).delete(d.fileName) }
    }

    /** Next item to work on: an interrupted one first, then the oldest queued. */
    fun next(): DownloadItem? = all().let { l ->
        l.firstOrNull { it.state == DlState.RUNNING } ?: l.filter { it.state == DlState.QUEUED }.minByOrNull { it.added }
    }

    fun hasPending(): Boolean = all().any { it.state == DlState.QUEUED || it.state == DlState.RUNNING }

    /** Applies [f] to [key]'s record. Returns false if the record is gone (cancelled). */
    fun update(key: String, f: (DownloadItem) -> DownloadItem): Boolean = synchronized(LOCK) {
        val list = load()
        if (list.none { it.key == key }) return@synchronized false
        save(list.map { if (it.key == key) f(it) else it })
        true
    }

    fun usedBytes(): Long = all().filter { it.state == DlState.DONE }.sumOf { it.total }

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
                target = o.optString("target"),
                state = runCatching { DlState.valueOf(o.optString("state")) }.getOrDefault(DlState.FAILED),
                bytes = o.optLong("bytes"),
                total = o.optLong("total"),
                error = o.optString("error").ifEmpty { null },
                waiting = o.optString("waiting").ifEmpty { null },
            )
        }.filter { it.target.isNotEmpty() }
    }

    private fun save(list: List<DownloadItem>) {
        val a = JSONArray()
        list.forEach { d ->
            a.put(
                JSONObject()
                    .put("key", d.key).put("titleKey", d.titleKey).put("title", d.title)
                    .put("subtitle", d.subtitle ?: "").put("poster", d.poster ?: "").put("url", d.url)
                    .put("file", d.fileName).put("season", d.season).put("episode", d.episode)
                    .put("added", d.added).put("target", d.target).put("state", d.state.name)
                    .put("bytes", d.bytes).put("total", d.total).put("error", d.error ?: "")
                    .put("waiting", d.waiting ?: "")
            )
        }
        sp.edit().putString("items", a.toString()).apply()
    }

    companion object {
        private val LOCK = Any()

        /** "[base].[ext]" using the stream's extension, e.g. "Dune (2021) [123].mkv". */
        fun fileNameFor(base: String, url: String): String {
            val ext = url.substringAfterLast('/').substringAfterLast('.', "").substringBefore('?')
                .lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) } ?: "mp4"
            return "$base.$ext"
        }
    }
}
