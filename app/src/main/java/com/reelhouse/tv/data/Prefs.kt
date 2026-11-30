package com.reelhouse.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Everything the app remembers on the device: login, My List, watch progress, recent channels. */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("reelhouse", Context.MODE_PRIVATE)

    /** Code shared by the devices that sync with each other, e.g. "RH-7K2Q-9XMD". Null when sync is off. */
    var syncCode: String?
        get() = sp.getString("sync_code", null)
        set(v) = sp.edit().putString("sync_code", v).apply()

    init {
        // AI search was removed; don't keep its API key around.
        if (sp.contains("ai_key") || sp.contains("ai_model")) sp.edit().remove("ai_key").remove("ai_model").apply()
    }

    var lastSync: Long
        get() = sp.getLong("sync_last", 0L)
        set(v) = sp.edit().putLong("sync_last", v).apply()

    var account: Account?
        get() {
            val server = sp.getString("server", null) ?: return null
            return Account(server, sp.getString("user", "") ?: "", sp.getString("pass", "") ?: "")
        }
        set(v) {
            val e = sp.edit()
            if (v == null) e.remove("server").remove("user").remove("pass")
            else e.putString("server", v.server).putString("user", v.user).putString("pass", v.pass)
            e.apply()
        }

    /** Movies and Series tabs: rows by TMDB genre (true) or by the provider's categories. */
    var browseByGenre: Boolean
        get() = sp.getBoolean("browse_genre", true)
        set(v) = sp.edit().putBoolean("browse_genre", v).apply()

    /** Start the next episode automatically when the credits roll. */
    var autoplayNext: Boolean
        get() = sp.getBoolean("autoplay_next", true)
        set(v) = sp.edit().putBoolean("autoplay_next", v).apply()

    /**
     * How long the end credits run for a series (ms before the end), learned from where the person
     * usually stops watching. Null until learned.
     */
    fun creditsLength(seriesKey: String): Long? = sp.getLong("credits_$seriesKey", -1L).takeIf { it > 0 }

    fun learnCredits(seriesKey: String, remainingMs: Long) {
        val old = creditsLength(seriesKey)
        // Smooth over several episodes so one early exit doesn't throw it off.
        val v = if (old == null) remainingMs else (old * 2 + remainingMs) / 3
        sp.edit().putLong("credits_$seriesKey", v.coerceIn(15_000L, 360_000L)).apply()
    }

    /** Saved audio/subtitle language for a show, falling back to the last choice made anywhere. */
    fun trackPref(titleKey: String): com.reelhouse.tv.TrackPref? {
        fun read(k: String): com.reelhouse.tv.TrackPref? {
            val a = sp.getString("trk_a_$k", null)
            val s = sp.getString("trk_s_$k", null)
            return if (a == null && s == null) null else com.reelhouse.tv.TrackPref(a, s)
        }
        val show = read(titleKey)
        val any = read("_all")
        if (show == null) return any
        return com.reelhouse.tv.TrackPref(show.audio ?: any?.audio, show.subtitles ?: any?.subtitles)
    }

    fun saveTrackPref(titleKey: String, audio: String?, subtitles: String?) {
        val e = sp.edit()
        for (k in listOf(titleKey, "_all")) {
            audio?.let { e.putString("trk_a_$k", it) }
            subtitles?.let { e.putString("trk_s_$k", it) }
        }
        e.apply()
    }

    val liveFormat: String get() = sp.getString("live_fmt", "ts") ?: "ts"

    fun setLiveFormat(format: String, userChosen: Boolean) {
        val chosenBefore = sp.getBoolean("live_fmt_user", false)
        if (!userChosen && chosenBefore) return
        sp.edit().putString("live_fmt", format).putBoolean("live_fmt_user", userChosen || chosenBefore).apply()
    }

    fun favorites(): Set<String> = sp.getStringSet("favs", emptySet())?.toSet() ?: emptySet()

    fun toggleFavorite(key: String) = synchronized(LOCK) {
        val s = favorites().toMutableSet()
        val on = s.add(key)
        if (!on) s.remove(key)
        val log = obj("fav_log").put(key, JSONArray().put(if (on) 1 else 0).put(System.currentTimeMillis()))
        sp.edit().putStringSet("favs", s).putString("fav_log", log.toString()).apply()
    }

    fun allProgress(): Map<String, Pair<Long, Long>> {
        val o = obj("progress")
        val out = HashMap<String, Pair<Long, Long>>()
        o.keys().forEach { k ->
            val a = o.optJSONArray(k) ?: return@forEach
            out[k] = a.optLong(0) to a.optLong(1)
        }
        return out
    }

    fun watched(): Set<String> = sp.getStringSet("watched", emptySet())?.toSet() ?: emptySet()

    fun continueList(): List<ContinueEntry> {
        val a = runCatching { JSONArray(sp.getString("continue", "[]") ?: "[]") }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            ContinueEntry(
                key = o.optString("key"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle").takeIf { it.isNotEmpty() },
                poster = o.optString("poster").takeIf { it.isNotEmpty() },
                url = o.optString("url"),
                position = o.optLong("pos"),
                duration = o.optLong("dur"),
                updated = o.optLong("ts"),
                titleKey = o.optString("titleKey"),
            )
        }
    }

    fun saveProgress(e: ContinueEntry) = synchronized(LOCK) {
        val p = obj("progress")
        p.put(e.key, JSONArray().put(e.position).put(e.duration).put(e.updated))
        val list = continueList().filter { it.titleKey != e.titleKey && it.key != e.key }.toMutableList()
        list.add(0, e)
        sp.edit()
            .putString("progress", p.toString())
            .putString("continue", encode(list.take(30)))
            .putStringSet("watched", watched() - e.key)
            .apply()
    }

    fun markWatched(key: String) = synchronized(LOCK) {
        val p = obj("progress")
        p.remove(key)
        val wts = obj("watched_ts").put(key, System.currentTimeMillis())
        sp.edit()
            .putString("progress", p.toString())
            .putString("continue", encode(continueList().filter { it.key != key }))
            .putStringSet("watched", watched() + key)
            .putString("watched_ts", wts.toString())
            .apply()
    }

    fun lastEpisode(seriesId: Int): String? = sp.getString("last_ep_$seriesId", null)

    fun setLastEpisode(seriesId: Int, episodeId: String) = synchronized(LOCK) {
        val log = obj("ep_log").put(seriesId.toString(), JSONArray().put(episodeId).put(System.currentTimeMillis()))
        sp.edit().putString("last_ep_$seriesId", episodeId).putString("ep_log", log.toString()).apply()
    }

    // ---------- Sync ----------

    /** This device's watch state in the form that syncs. Entries saved before sync existed get time 0. */
    fun syncSnapshot(): SyncState = synchronized(LOCK) {
        val prog = obj("progress")
        val wts = obj("watched_ts")
        val watchedSet = watched()
        val cont = continueList().associateBy { it.key }
        val items = HashMap<String, SyncItem>()
        for (k in prog.keys().asSequence().toSet() + watchedSet) {
            val a = prog.optJSONArray(k)
            val pTs = a?.optLong(2)?.takeIf { it > 0 } ?: cont[k]?.updated ?: 0L
            val wTs = wts.optLong(k, 0L)
            items[k] = if (k in watchedSet && (a == null || wTs >= pTs)) {
                SyncItem(0, 0, wTs, true, null)
            } else {
                val meta = cont[k]?.let { ContinueMeta(it.title, it.subtitle, it.poster, it.url, it.titleKey) }
                SyncItem(a!!.optLong(0), a.optLong(1), pTs, false, meta)
            }
        }
        val favLog = obj("fav_log")
        val favs = HashMap<String, Stamped<Boolean>>()
        favLog.keys().forEach { k -> favLog.optJSONArray(k)?.let { favs[k] = Stamped(it.optInt(0) == 1, it.optLong(1)) } }
        favorites().forEach { k -> if (k !in favs) favs[k] = Stamped(true, 0L) }
        val epLog = obj("ep_log")
        val eps = HashMap<String, Stamped<String>>()
        epLog.keys().forEach { k -> epLog.optJSONArray(k)?.let { eps[k] = Stamped(it.optString(0), it.optLong(1)) } }
        sp.all.keys.filter { it.startsWith("last_ep_") }.forEach { key ->
            val id = key.removePrefix("last_ep_")
            if (id !in eps) sp.getString(key, null)?.let { eps[id] = Stamped(it, 0L) }
        }
        SyncState(items, favs, eps)
    }

    /** Stores a merged state. Re-merges with the current local state first so a save made meanwhile isn't lost. */
    fun applySync(incoming: SyncState) = synchronized(LOCK) {
        val s = SyncState.merge(syncSnapshot(), incoming)
        val prog = JSONObject()
        val wts = JSONObject()
        val watchedSet = HashSet<String>()
        s.items.forEach { (k, v) ->
            if (v.watched) {
                watchedSet += k
                wts.put(k, v.ts)
            } else {
                prog.put(k, JSONArray().put(v.pos).put(v.dur).put(v.ts))
            }
        }
        val favLog = JSONObject()
        s.favs.forEach { (k, v) -> favLog.put(k, JSONArray().put(if (v.value) 1 else 0).put(v.ts)) }
        val epLog = JSONObject()
        val e = sp.edit()
        s.eps.forEach { (k, v) ->
            epLog.put(k, JSONArray().put(v.value).put(v.ts))
            e.putString("last_ep_$k", v.value)
        }
        e.putString("progress", prog.toString())
            .putString("watched_ts", wts.toString())
            .putStringSet("watched", watchedSet)
            .putString("continue", encode(s.continueEntries(30)))
            .putStringSet("favs", s.favs.filterValues { it.value }.keys)
            .putString("fav_log", favLog.toString())
            .putString("ep_log", epLog.toString())
            .apply()
    }

    fun recentChannels(): List<Int> =
        (sp.getString("recent_ch", "") ?: "").split(',').mapNotNull { it.toIntOrNull() }

    fun addRecentChannel(id: Int) {
        val list = (listOf(id) + recentChannels().filter { it != id }).take(30)
        sp.edit().putString("recent_ch", list.joinToString(",")).apply()
    }

    private fun encode(list: List<ContinueEntry>): String {
        val a = JSONArray()
        list.forEach { e ->
            a.put(
                JSONObject()
                    .put("key", e.key).put("title", e.title).put("subtitle", e.subtitle ?: "")
                    .put("poster", e.poster ?: "").put("url", e.url).put("pos", e.position)
                    .put("dur", e.duration).put("ts", e.updated).put("titleKey", e.titleKey)
            )
        }
        return a.toString()
    }

    companion object {
        /** Shared by every Prefs instance so the player and a sync never interleave their writes. */
        private val LOCK = Any()
    }

    private fun obj(k: String): JSONObject =
        runCatching { JSONObject(sp.getString(k, "{}") ?: "{}") }.getOrDefault(JSONObject())
}
