package com.reelhouse.tv.data

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

const val USER_AGENT = "Reelhouse/1.0 (Linux; Android TV)"

/** Minimal client for the Xtream Codes player_api.php protocol. */
class XtreamApi(val account: Account) {
    private val base = account.server
    private val u = Uri.encode(account.user)
    private val p = Uri.encode(account.pass)

    private fun apiUrl(action: String?, extra: String = ""): String {
        val user = URLEncoder.encode(account.user, "UTF-8")
        val pass = URLEncoder.encode(account.pass, "UTF-8")
        return "$base/player_api.php?username=$user&password=$pass" +
            (action?.let { "&action=$it" } ?: "") + extra
    }

    private fun get(url: String): String {
        var current = url
        repeat(6) {
            val conn = URL(current).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 90_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", "application/json, */*")
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("Redirect without location")
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code == 401 || code == 403) throw IOException("Login failed — check your username and password")
                if (code !in 200..299) throw IOException("Server returned HTTP $code")
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    private fun parse(s: String): Any? = runCatching { JSONTokener(s.trim()).nextValue() }.getOrNull()

    private fun arr(s: String): JSONArray = when (val v = parse(s)) {
        is JSONArray -> v
        is JSONObject -> JSONArray().also { out -> v.keys().forEach { k -> v.optJSONObject(k)?.let { out.put(it) } } }
        else -> JSONArray()
    }

    private fun obj(s: String): JSONObject = parse(s) as? JSONObject ?: JSONObject()

    fun authenticate(): JSONObject {
        val body = get(apiUrl(null))
        val o = parse(body) as? JSONObject
            ?: throw IOException("This server didn't answer like an Xtream Codes server — check the URL and port")
        val ui = o.optJSONObject("user_info")
            ?: throw IOException("This server didn't answer like an Xtream Codes server — check the URL and port")
        if (ui.optInt("auth", 0) != 1) throw IOException("Login failed — check your username and password")
        val status = ui.str("status")
        if (status != null && !status.equals("Active", ignoreCase = true)) {
            throw IOException("Account status is \"$status\"")
        }
        return o
    }

    fun categories(action: String): List<Category> = arr(get(apiUrl(action))).objects().mapNotNull { o ->
        val id = o.str("category_id") ?: return@mapNotNull null
        Category(id, o.str("category_name") ?: "Other")
    }

    fun movies(): List<Title> = arr(get(apiUrl("get_vod_streams"))).objects().mapNotNull { o ->
        val id = o.int("stream_id") ?: return@mapNotNull null
        val name = o.str("name") ?: o.str("title") ?: return@mapNotNull null
        Title(
            kind = Kind.MOVIE,
            id = id,
            name = name,
            poster = o.str("stream_icon") ?: o.str("cover"),
            backdrop = null,
            rating = o.dbl("rating") ?: 0.0,
            categoryId = o.str("category_id") ?: "",
            added = o.str("added")?.toLongOrNull() ?: 0L,
            ext = o.str("container_extension") ?: "mp4",
            year = o.str("year") ?: o.str("releaseDate")?.take(4),
            plot = o.str("plot"),
            tmdbId = (o.str("tmdb") ?: o.str("tmdb_id"))?.toIntOrNull(),
        )
    }

    fun series(): List<Title> = arr(get(apiUrl("get_series"))).objects().mapNotNull { o ->
        val id = o.int("series_id") ?: return@mapNotNull null
        val name = o.str("name") ?: o.str("title") ?: return@mapNotNull null
        Title(
            kind = Kind.SERIES,
            id = id,
            name = name,
            poster = o.str("cover"),
            backdrop = o.image("backdrop_path"),
            rating = o.dbl("rating") ?: 0.0,
            categoryId = o.str("category_id") ?: "",
            added = o.str("last_modified")?.toLongOrNull() ?: 0L,
            ext = "",
            year = (o.str("releaseDate") ?: o.str("release_date") ?: o.str("year"))?.take(4),
            plot = o.str("plot"),
            tmdbId = (o.str("tmdb") ?: o.str("tmdb_id"))?.toIntOrNull(),
        )
    }

    fun channels(): List<Channel> = arr(get(apiUrl("get_live_streams"))).objects().mapNotNull { o ->
        val id = o.int("stream_id") ?: return@mapNotNull null
        Channel(
            id = id,
            num = o.int("num") ?: 0,
            name = o.str("name") ?: "Channel $id",
            logo = o.str("stream_icon"),
            categoryId = o.str("category_id") ?: "",
        )
    }

    fun movieInfo(id: Int): Details {
        val o = obj(get(apiUrl("get_vod_info", "&vod_id=$id")))
        val info = o.optJSONObject("info") ?: JSONObject()
        val data = o.optJSONObject("movie_data")
        return Details(
            plot = info.str("plot") ?: info.str("description"),
            genre = info.str("genre"),
            cast = info.str("cast") ?: info.str("actors"),
            director = info.str("director"),
            year = (info.str("releasedate") ?: info.str("release_date"))?.take(4),
            rating = info.dbl("rating"),
            duration = info.str("duration"),
            backdrop = info.image("backdrop_path"),
            poster = info.str("movie_image") ?: info.str("cover_big"),
            ext = data?.str("container_extension"),
        )
    }

    fun seriesInfo(id: Int): Details {
        val o = obj(get(apiUrl("get_series_info", "&series_id=$id")))
        val info = o.optJSONObject("info") ?: JSONObject()
        val eps = mutableListOf<Episode>()
        when (val e = o.opt("episodes")) {
            is JSONObject -> e.keys().forEach { k ->
                e.optJSONArray(k)?.objects()?.forEach { parseEpisode(it, k.toIntOrNull())?.let(eps::add) }
            }
            is JSONArray -> for (i in 0 until e.length()) {
                when (val x = e.opt(i)) {
                    is JSONArray -> x.objects().forEach { parseEpisode(it, null)?.let(eps::add) }
                    is JSONObject -> parseEpisode(x, null)?.let(eps::add)
                }
            }
        }
        val seasons = eps.groupBy { it.season }
            .entries
            .sortedBy { if (it.key == 0) Int.MAX_VALUE else it.key }
            .associate { entry -> entry.key to entry.value.sortedBy { it.num } }
        return Details(
            plot = info.str("plot"),
            genre = info.str("genre"),
            cast = info.str("cast"),
            director = info.str("director"),
            year = (info.str("releaseDate") ?: info.str("release_date"))?.take(4),
            rating = info.dbl("rating"),
            duration = info.str("episode_run_time")?.let { "$it min" },
            backdrop = info.image("backdrop_path"),
            poster = info.str("cover"),
            ext = null,
            seasons = seasons,
        )
    }

    private fun parseEpisode(o: JSONObject, seasonKey: Int?): Episode? {
        val id = o.str("id") ?: return null
        val info = o.optJSONObject("info")
        return Episode(
            id = id,
            season = o.int("season") ?: seasonKey ?: 1,
            num = o.int("episode_num") ?: 0,
            title = o.str("title") ?: "Episode",
            ext = o.str("container_extension") ?: "mp4",
            plot = info?.str("plot"),
            image = info?.str("movie_image"),
            durationSecs = info?.int("duration_secs") ?: 0,
        )
    }

    fun shortEpg(streamId: Int): List<EpgEntry> {
        val o = obj(get(apiUrl("get_short_epg", "&stream_id=$streamId&limit=4")))
        val list = o.optJSONArray("epg_listings") ?: return emptyList()
        return list.objects().mapNotNull { e ->
            val start = e.str("start_timestamp")?.toLongOrNull() ?: return@mapNotNull null
            val end = e.str("stop_timestamp")?.toLongOrNull() ?: start
            EpgEntry(b64(e.str("title")) ?: "", start * 1000, end * 1000, b64(e.str("description")))
        }.sortedBy { it.start }
    }

    private fun b64(s: String?): String? = s?.let {
        runCatching { String(Base64.decode(it, Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault(it)
    }

    fun movieUrl(id: Int, ext: String) = "$base/movie/$u/$p/$id.$ext"
    fun episodeUrl(id: String, ext: String) = "$base/series/$u/$p/$id.$ext"
    fun liveUrl(id: Int, format: String) = "$base/live/$u/$p/$id.$format"

    companion object {
        fun normalizeServer(raw: String): String {
            var s = raw.trim()
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            s = s.replace(Regex("""/(player_api|get|panel_api|xmltv)\.php.*$""", RegexOption.IGNORE_CASE), "")
            return s.trimEnd('/')
        }
    }
}

fun JSONObject.str(k: String): String? {
    val v = opt(k)
    if (v == null || v == JSONObject.NULL) return null
    return v.toString().trim().takeIf { it.isNotEmpty() && it != "null" }
}

fun JSONObject.int(k: String): Int? = str(k)?.toDoubleOrNull()?.toInt()
fun JSONObject.dbl(k: String): Double? = str(k)?.toDoubleOrNull()

fun JSONObject.image(k: String): String? = when (val v = opt(k)) {
    is JSONArray -> (0 until v.length()).map { v.optString(it) }.firstOrNull { it.startsWith("http") }
    is String -> v.takeIf { it.startsWith("http") }
    else -> null
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
