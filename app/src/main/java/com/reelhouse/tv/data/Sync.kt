package com.reelhouse.tv.data

import android.net.Uri
import com.reelhouse.tv.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

/** What's needed to put an item back in Continue Watching on another device. */
data class ContinueMeta(
    val title: String,
    val subtitle: String?,
    val poster: String?,
    val url: String,
    val titleKey: String,
)

/** Where one movie or episode stands: a resume point, or watched. [ts] is when that last changed. */
data class SyncItem(
    val pos: Long,
    val dur: Long,
    val ts: Long,
    val watched: Boolean,
    val meta: ContinueMeta?,
)

data class Stamped<T>(val value: T, val ts: Long)

/**
 * Everything that syncs between devices. Each entry carries the time it last changed,
 * and when two devices disagree the newer change wins, entry by entry.
 */
data class SyncState(
    val items: Map<String, SyncItem>,
    val favs: Map<String, Stamped<Boolean>>,
    val eps: Map<String, Stamped<String>>,
) {
    /** Continue Watching as it should look: newest first, one entry per movie or series. */
    fun continueEntries(limit: Int): List<ContinueEntry> =
        items.entries.asSequence()
            .filter { !it.value.watched && it.value.meta != null }
            .sortedByDescending { it.value.ts }
            .distinctBy { it.value.meta!!.titleKey }
            .take(limit)
            .map { (k, v) ->
                val m = v.meta!!
                ContinueEntry(k, m.title, m.subtitle, m.poster, m.url, v.pos, v.dur, v.ts, m.titleKey)
            }
            .toList()

    /**
     * Serialises with stream URLs stripped of the server and login, so no credentials
     * leave the device. Keys are sorted so the same state always gives the same text.
     */
    fun encode(account: Account?): String {
        val codec = UrlCodec(account)
        val its = JSONObject()
        items.keys.sorted().forEach { k ->
            val v = items.getValue(k)
            val o = JSONObject().put("t", v.ts)
            if (v.watched) o.put("w", 1) else o.put("p", v.pos).put("d", v.dur)
            val m = v.meta
            val packed = m?.let { codec.pack(it.url) }
            if (m != null && packed != null && !v.watched) {
                o.put(
                    "m", JSONObject().put("n", m.title).put("s", m.subtitle ?: "").put("i", m.poster ?: "")
                        .put("u", packed).put("k", m.titleKey)
                )
            }
            its.put(k, o)
        }
        val fv = JSONObject()
        favs.keys.sorted().forEach { k -> val s = favs.getValue(k); fv.put(k, JSONObject().put("on", if (s.value) 1 else 0).put("t", s.ts)) }
        val ep = JSONObject()
        eps.keys.sorted().forEach { k -> val s = eps.getValue(k); ep.put(k, JSONObject().put("e", s.value).put("t", s.ts)) }
        return JSONObject().put("v", 1).put("items", its).put("favs", fv).put("eps", ep).toString()
    }

    companion object {
        val EMPTY = SyncState(emptyMap(), emptyMap(), emptyMap())

        private const val MAX_ITEMS = 3000
        private const val MAX_CONTINUE_META = 40
        private const val MAX_FAV_TOMBSTONES = 500
        private const val MAX_EPS = 2000

        fun decode(text: String, account: Account?): SyncState {
            val root = runCatching { JSONObject(text) }.getOrNull() ?: return EMPTY
            val codec = UrlCodec(account)
            val items = HashMap<String, SyncItem>()
            root.optJSONObject("items")?.let { o ->
                o.keys().forEach { k ->
                    val v = o.optJSONObject(k) ?: return@forEach
                    val meta = v.optJSONObject("m")?.let { m ->
                        codec.unpack(m.optString("u"))?.let { url ->
                            ContinueMeta(
                                m.optString("n"), m.optString("s").ifEmpty { null }, m.optString("i").ifEmpty { null },
                                url, m.optString("k").ifEmpty { k },
                            )
                        }
                    }
                    items[k] = SyncItem(v.optLong("p"), v.optLong("d"), v.optLong("t"), v.optInt("w") == 1, meta)
                }
            }
            val favs = HashMap<String, Stamped<Boolean>>()
            root.optJSONObject("favs")?.let { o ->
                o.keys().forEach { k -> o.optJSONObject(k)?.let { favs[k] = Stamped(it.optInt("on") == 1, it.optLong("t")) } }
            }
            val eps = HashMap<String, Stamped<String>>()
            root.optJSONObject("eps")?.let { o ->
                o.keys().forEach { k -> o.optJSONObject(k)?.let { eps[k] = Stamped(it.optString("e"), it.optLong("t")) } }
            }
            return SyncState(items, favs, eps)
        }

        /** Combines two devices' states. Newer wins per entry; on a tie, [a] wins. */
        fun merge(a: SyncState, b: SyncState): SyncState {
            val items = HashMap<String, SyncItem>()
            for (k in a.items.keys + b.items.keys) {
                val x = a.items[k]
                val y = b.items[k]
                items[k] = when {
                    x == null -> y!!
                    y == null -> x
                    y.ts > x.ts -> if (!y.watched && y.meta == null) y.copy(meta = x.meta) else y
                    else -> if (!x.watched && x.meta == null) x.copy(meta = y.meta) else x
                }
            }
            return SyncState(prune(items), pruneFavs(newer(a.favs, b.favs)), newer(a.eps, b.eps).newest(MAX_EPS))
        }

        private fun <T> newer(a: Map<String, Stamped<T>>, b: Map<String, Stamped<T>>): Map<String, Stamped<T>> {
            val out = HashMap(a)
            b.forEach { (k, v) -> val cur = out[k]; if (cur == null || v.ts > cur.ts) out[k] = v }
            return out
        }

        private fun <T> Map<String, Stamped<T>>.newest(n: Int): Map<String, Stamped<T>> =
            if (size <= n) this else entries.sortedByDescending { it.value.ts }.take(n).associate { it.key to it.value }

        private fun pruneFavs(m: Map<String, Stamped<Boolean>>): Map<String, Stamped<Boolean>> {
            val on = m.filterValues { it.value }
            val off = m.filterValues { !it.value }.newest(MAX_FAV_TOMBSTONES)
            return on + off
        }

        /** Keeps the newest entries, and Continue Watching details only where they can still show. */
        private fun prune(all: Map<String, SyncItem>): Map<String, SyncItem> {
            val kept = if (all.size <= MAX_ITEMS) all
            else all.entries.sortedByDescending { it.value.ts }.take(MAX_ITEMS).associate { it.key to it.value }
            val showable = kept.entries.asSequence()
                .filter { !it.value.watched && it.value.meta != null }
                .sortedByDescending { it.value.ts }
                .distinctBy { it.value.meta!!.titleKey }
                .take(MAX_CONTINUE_META)
                .map { it.key }
                .toSet()
            return kept.mapValues { (k, v) -> if (v.meta != null && (v.watched || k !in showable)) v.copy(meta = null) else v }
        }
    }
}

/** Swaps the server and login in stream URLs for placeholders, and back, using this device's account. */
private class UrlCodec(private val account: Account?) {
    private val login = account?.let { "/${Uri.encode(it.user)}/${Uri.encode(it.pass)}/" }

    fun pack(url: String): String? {
        val a = account ?: return null
        val prefix = a.server.trimEnd('/') + "/"
        if (!url.startsWith(prefix) || !url.contains(login!!)) return null
        return "{s}/" + url.removePrefix(prefix).replaceFirst(login, "/{u}/{p}/")
    }

    fun unpack(packed: String): String? {
        val a = account ?: return null
        if (!packed.startsWith("{s}/")) return null
        return a.server.trimEnd('/') + "/" + packed.removePrefix("{s}/").replaceFirst("/{u}/{p}/", login!!)
    }
}

/** One shared document per sync code in Cloud Firestore, read and written over its REST API. */
private class FirestoreDoc(private val projectId: String, private val apiKey: String) {
    class Remote(val state: String?, val updateTime: String?)

    private fun url(code: String, extra: String = ""): String =
        "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/syncGroups/$code" +
            "?key=" + enc(apiKey) + extra

    fun read(code: String): Remote {
        val (status, body) = call("GET", url(code), null)
        if (status == 404) return Remote(null, null)
        if (status !in 200..299) throw IOException(errorText(status, body))
        val o = JSONObject(body)
        val state = o.optJSONObject("fields")?.optJSONObject("state")?.optString("stringValue")
        return Remote(state, o.optString("updateTime").ifEmpty { null })
    }

    /** Writes only if nobody else wrote since [updateTime] was read. False means: read again and retry. */
    fun write(code: String, state: String, updateTime: String?): Boolean {
        val pre = if (updateTime != null) "&currentDocument.updateTime=" + enc(updateTime) else "&currentDocument.exists=false"
        val body = JSONObject().put("fields", JSONObject().put("state", JSONObject().put("stringValue", state))).toString()
        val (status, resp) = call("PATCH", url(code, pre), body)
        if (status in 200..299) return true
        if (status in listOf(400, 404, 409, 412) &&
            listOf("FAILED_PRECONDITION", "ALREADY_EXISTS", "NOT_FOUND").any { resp.contains(it) }
        ) return false
        throw IOException(errorText(status, resp))
    }

    private fun errorText(status: Int, body: String): String {
        val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
        return when (status) {
            403 -> "The sync server refused access (check the Firestore rules)."
            else -> "Sync server error $status" + (msg?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
        }
    }

    private fun call(method: String, url: String, body: String?): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            // HttpURLConnection can't send PATCH; Google APIs accept POST with this override.
            conn.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return status to text
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

object SyncManager {
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    val configured: Boolean
        get() = BuildConfig.FIREBASE_PROJECT_ID.isNotBlank() && BuildConfig.FIREBASE_API_KEY.isNotBlank()

    private val doc by lazy { FirestoreDoc(BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.FIREBASE_API_KEY) }

    fun newCode(): String {
        val r = SecureRandom()
        val c = (1..8).map { ALPHABET[r.nextInt(ALPHABET.length)] }.joinToString("")
        return "RH-${c.take(4)}-${c.drop(4)}"
    }

    /** Accepts "rh-7k2q-9xmd", "7K2Q 9XMD" and similar. Null if it isn't a valid code. */
    fun normalize(input: String): String? {
        var s = input.uppercase().filter { it.isLetterOrDigit() }
        if (s.length == 10 && s.startsWith("RH")) s = s.drop(2)
        if (s.length != 8 || s.any { it !in ALPHABET }) return null
        return "RH-${s.take(4)}-${s.drop(4)}"
    }

    /** Pulls the other devices' changes, merges them with this device's, and pushes the result. */
    suspend fun sync(prefs: Prefs) {
        if (!configured) return
        val code = prefs.syncCode ?: return
        val account = prefs.account ?: return
        mutex.withLock { withContext(Dispatchers.IO) { syncOnce(prefs, code, account) } }
    }

    /** Fire-and-forget sync that outlives the screen that started it (e.g. leaving the player). */
    fun syncSoon(prefs: Prefs) {
        scope.launch { runCatching { sync(prefs) } }
    }

    private fun syncOnce(prefs: Prefs, code: String, account: Account) {
        repeat(4) {
            val remote = doc.read(code)
            val remoteState = remote.state?.let { SyncState.decode(it, account) } ?: SyncState.EMPTY
            val merged = SyncState.merge(prefs.syncSnapshot(), remoteState)
            val text = merged.encode(account)
            if (text.length > 900_000) throw IOException("Sync data is too large.")
            if (text == remote.state || doc.write(code, text, remote.updateTime)) {
                prefs.applySync(merged)
                prefs.lastSync = System.currentTimeMillis()
                return
            }
        }
        throw IOException("Another device kept syncing at the same moment. Try again.")
    }
}
