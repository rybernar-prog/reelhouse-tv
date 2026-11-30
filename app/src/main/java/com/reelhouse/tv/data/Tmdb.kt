package com.reelhouse.tv.data

import com.reelhouse.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer

/** What TMDB told us about one title. [id] 0 means it was looked up and not found. */
data class TmdbInfo(
    val sig: String,
    val id: Int,
    val genres: List<Int>,
    val poster: String?,
    val backdrop: String?,
    val rating: Double,
    val checked: Long,
)

/**
 * Looks up genres, posters, backdrops and ratings on TMDB (themoviedb.org) and caches them on the
 * device, so each title is fetched once. Uses the TMDB ID from the provider when it has one,
 * otherwise searches by cleaned-up title and year, and leaves a title unmatched rather than guess.
 */
class Tmdb(filesDir: File) {
    private val cacheFile = File(filesDir, "tmdb_cache.json")
    private val cache = HashMap<String, TmdbInfo>()
    private val movieGenres = HashMap<Int, String>()
    private val tvGenres = HashMap<Int, String>()

    init {
        load()
    }

    /** Title with TMDB's genres, poster and backdrop when matched; the provider's data otherwise. */
    fun enrich(t: Title): Title {
        val info = synchronized(cache) { cache[t.key] }?.takeIf { it.id != 0 && it.sig == sig(t) } ?: return t
        val names = (if (t.kind == Kind.MOVIE) movieGenres else tvGenres)
        return t.copy(
            poster = info.poster?.let { IMG + "w342" + it } ?: t.poster,
            backdrop = info.backdrop?.let { IMG + "w1280" + it } ?: t.backdrop,
            rating = if (t.rating > 0) t.rating else info.rating,
            genres = info.genres.mapNotNull { names[it] },
        )
    }

    fun matchedCount(titles: List<Title>): Int = synchronized(cache) {
        titles.count { t -> cache[t.key]?.let { it.id != 0 && it.sig == sig(t) } == true }
    }

    private fun needsLookup(t: Title, now: Long): Boolean {
        val c = synchronized(cache) { cache[t.key] } ?: return true
        if (c.sig != sig(t)) return true
        return c.id == 0 && now - c.checked > RETRY_UNMATCHED_MS
    }

    /**
     * Looks up every title not yet cached, newest first, about 30 at a time per second
     * (under TMDB's limit). Calls [onProgress] every few hundred titles so the UI can refresh.
     */
    suspend fun update(titles: List<Title>, onProgress: suspend () -> Unit) = withContext(Dispatchers.IO) {
        if (!configured) return@withContext
        if (movieGenres.isEmpty() || tvGenres.isEmpty()) {
            loadGenres()
            save()
            onProgress()
        }
        val now = System.currentTimeMillis()
        val todo = titles.filter { needsLookup(it, now) }
        var sinceSave = 0
        for (chunk in todo.chunked(30)) {
            val started = System.currentTimeMillis()
            val found = coroutineScope { chunk.map { t -> async { t to runCatching { lookup(t) }.getOrNull() } }.awaitAll() }
            synchronized(cache) {
                // A failed request (null) is left uncached so it's tried again next time.
                found.forEach { (t, info) -> if (info != null) cache[t.key] = info }
            }
            sinceSave += chunk.size
            if (sinceSave >= 300) {
                sinceSave = 0
                save()
                onProgress()
            }
            val spent = System.currentTimeMillis() - started
            if (spent < 1_000) delay(1_000 - spent)
        }
        save()
        onProgress()
    }

    // ---------- lookups ----------

    private fun lookup(t: Title): TmdbInfo {
        val type = if (t.kind == Kind.MOVIE) "movie" else "tv"
        val now = System.currentTimeMillis()
        t.tmdbId?.takeIf { it > 0 }?.let { id ->
            val o = runCatching { get("/3/$type/$id") }.getOrNull()
            if (o != null && o.optInt("id") == id) {
                val g = o.optJSONArray("genres")
                val ids = (0 until (g?.length() ?: 0)).map { g!!.getJSONObject(it).optInt("id") }
                return info(t, o, ids, now)
            }
        }
        val query = searchQuery(t.display)
        if (query.isBlank()) return TmdbInfo(sig(t), 0, emptyList(), null, null, 0.0, now)
        val year = t.shownYear?.toIntOrNull()
        val yearParam = if (t.kind == Kind.MOVIE) "year" else "first_air_date_year"
        var results = search(type, query, year?.let { "&$yearParam=$it" } ?: "")
        if (results.isEmpty() && year != null) results = search(type, query, "")
        val best = pick(results, query, year, t.kind)
            ?: return TmdbInfo(sig(t), 0, emptyList(), null, null, 0.0, now)
        val g = best.optJSONArray("genre_ids")
        return info(t, best, (0 until (g?.length() ?: 0)).map { g!!.optInt(it) }, now)
    }

    private fun info(t: Title, o: JSONObject, genres: List<Int>, now: Long) = TmdbInfo(
        sig = sig(t),
        id = o.optInt("id"),
        genres = genres,
        poster = o.optString("poster_path").takeIf { it.startsWith("/") },
        backdrop = o.optString("backdrop_path").takeIf { it.startsWith("/") },
        rating = if (o.optInt("vote_count") >= 20) o.optDouble("vote_average", 0.0) else 0.0,
        checked = now,
    )

    private fun search(type: String, query: String, extra: String): List<JSONObject> {
        val o = get("/3/search/$type?include_adult=false&query=" + URLEncoder.encode(query, "UTF-8") + extra)
        val a = o.optJSONArray("results") ?: return emptyList()
        return (0 until minOf(a.length(), 10)).mapNotNull { a.optJSONObject(it) }
    }

    /** The result whose title matches and whose year is within one, or null if none is convincing. */
    private fun pick(results: List<JSONObject>, query: String, year: Int?, kind: Kind): JSONObject? {
        val q = norm(query)
        fun names(o: JSONObject) = if (kind == Kind.MOVIE) listOf(o.optString("title"), o.optString("original_title"))
        else listOf(o.optString("name"), o.optString("original_name"))
        fun yearOf(o: JSONObject) = (if (kind == Kind.MOVIE) o.optString("release_date") else o.optString("first_air_date"))
            .take(4).toIntOrNull()
        val titleMatches = results.filter { o -> names(o).any { norm(it) == q } }
        if (year == null) return titleMatches.firstOrNull()
        titleMatches.firstOrNull { yearOf(it) == year }?.let { return it }
        titleMatches.firstOrNull { yearOf(it)?.let { y -> kotlin.math.abs(y - year) <= 1 } == true }?.let { return it }
        // Close-but-not-exact names ("Spider-Man: No Way Home" vs "Spider Man No Way Home 4K") need the exact year.
        return results.firstOrNull { o ->
            yearOf(o) == year && names(o).any { n -> norm(n).let { it.isNotEmpty() && (it.contains(q) || q.contains(it)) } }
        }
    }

    private fun loadGenres() {
        listOf("movie" to movieGenres, "tv" to tvGenres).forEach { (type, map) ->
            runCatching {
                val a = get("/3/genre/$type/list").optJSONArray("genres") ?: JSONArray()
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { map[it.optInt("id")] = it.optString("name") }
            }
        }
    }

    private fun get(path: String): JSONObject {
        repeat(4) { attempt ->
            val key = BuildConfig.TMDB_API_KEY
            val bearer = key.startsWith("eyJ") // a v4 "API Read Access Token" rather than a v3 key
            val url = API + path + (if (path.contains('?')) "&" else "?") + "language=en-US" +
                (if (bearer) "" else "&api_key=" + URLEncoder.encode(key, "UTF-8"))
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.setRequestProperty("Accept", "application/json")
                if (bearer) c.setRequestProperty("Authorization", "Bearer $key")
                val code = c.responseCode
                if (code == 429) {
                    Thread.sleep((c.getHeaderField("Retry-After")?.toLongOrNull() ?: (2L + attempt)) * 1000)
                    return@repeat
                }
                if (code == 404) return JSONObject()
                if (code !in 200..299) throw IOException("TMDB HTTP $code")
                return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            } finally {
                c.disconnect()
            }
        }
        throw IOException("TMDB rate limit")
    }

    // ---------- cache ----------

    private fun load() {
        val root = runCatching { JSONObject(cacheFile.readText()) }.getOrNull() ?: return
        root.optJSONObject("items")?.let { o ->
            o.keys().forEach { k ->
                val v = o.optJSONArray(k) ?: return@forEach
                val g = v.optJSONArray(2)
                cache[k] = TmdbInfo(
                    sig = v.optString(0), id = v.optInt(1),
                    genres = (0 until (g?.length() ?: 0)).map { g!!.optInt(it) },
                    poster = v.optString(3).ifEmpty { null }, backdrop = v.optString(4).ifEmpty { null },
                    rating = v.optDouble(5, 0.0), checked = v.optLong(6),
                )
            }
        }
        fun genres(name: String, into: HashMap<Int, String>) {
            root.optJSONObject(name)?.let { o -> o.keys().forEach { k -> k.toIntOrNull()?.let { into[it] = o.optString(k) } } }
        }
        genres("movieGenres", movieGenres)
        genres("tvGenres", tvGenres)
    }

    private fun save() {
        val items = JSONObject()
        synchronized(cache) {
            cache.forEach { (k, v) ->
                items.put(
                    k, JSONArray().put(v.sig).put(v.id).put(JSONArray(v.genres)).put(v.poster ?: "")
                        .put(v.backdrop ?: "").put(v.rating).put(v.checked)
                )
            }
        }
        val root = JSONObject()
            .put("items", items)
            .put("movieGenres", JSONObject(movieGenres.mapKeys { it.key.toString() } as Map<*, *>))
            .put("tvGenres", JSONObject(tvGenres.mapKeys { it.key.toString() } as Map<*, *>))
        runCatching {
            val tmp = File(cacheFile.path + ".tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(cacheFile)
        }
    }

    companion object {
        private const val API = "https://api.themoviedb.org"
        private const val IMG = "https://image.tmdb.org/t/p/"
        private const val RETRY_UNMATCHED_MS = 14L * 24 * 3600 * 1000

        val configured: Boolean get() = BuildConfig.TMDB_API_KEY.isNotBlank()

        /** Changes when the provider renames a title, so it gets looked up again. */
        private fun sig(t: Title) = t.name.trim() + "|" + (t.tmdbId ?: 0)

        private val tagRe = Regex(
            """(?i)\b(4k|uhd|fhd|hd|sd|hdr|hevc|x26[45]|1080p|720p|2160p|multi[- ]?subs?|vostfr|dual( audio)?|dubbed|subbed|extended|remastered|imax)\b"""
        )

        /** "Dune: Part Two (2024) 4K" → "Dune: Part Two" */
        fun searchQuery(display: String): String =
            display.replace(Regex("""\((\d{4})\)"""), " ")
                .replace(Regex("""\[[^\]]*]"""), " ")
                .replace(tagRe, " ")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '-', '|', ':')

        fun norm(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
                .replace(Regex("""\p{M}+"""), "")
                .replace("&", "and")
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()
                .removePrefix("the ")
                .trim()
    }
}
