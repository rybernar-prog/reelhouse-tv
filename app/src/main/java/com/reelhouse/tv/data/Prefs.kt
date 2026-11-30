package com.reelhouse.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Everything the app remembers on the device: login, My List, watch progress, recent channels. */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("reelhouse", Context.MODE_PRIVATE)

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

    var aiKey: String
        get() = sp.getString("ai_key", "") ?: ""
        set(v) = sp.edit().putString("ai_key", v.trim()).apply()

    var aiModel: String
        get() = sp.getString("ai_model", MODEL_FAST) ?: MODEL_FAST
        set(v) = sp.edit().putString("ai_model", v).apply()

    val liveFormat: String get() = sp.getString("live_fmt", "ts") ?: "ts"

    fun setLiveFormat(format: String, userChosen: Boolean) {
        val chosenBefore = sp.getBoolean("live_fmt_user", false)
        if (!userChosen && chosenBefore) return
        sp.edit().putString("live_fmt", format).putBoolean("live_fmt_user", userChosen || chosenBefore).apply()
    }

    fun favorites(): Set<String> = sp.getStringSet("favs", emptySet())?.toSet() ?: emptySet()

    fun toggleFavorite(key: String) {
        val s = favorites().toMutableSet()
        if (!s.add(key)) s.remove(key)
        sp.edit().putStringSet("favs", s).apply()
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

    fun saveProgress(e: ContinueEntry) {
        val p = obj("progress")
        p.put(e.key, JSONArray().put(e.position).put(e.duration))
        val list = continueList().filter { it.titleKey != e.titleKey && it.key != e.key }.toMutableList()
        list.add(0, e)
        sp.edit()
            .putString("progress", p.toString())
            .putString("continue", encode(list.take(30)))
            .putStringSet("watched", watched() - e.key)
            .apply()
    }

    fun markWatched(key: String) {
        val p = obj("progress")
        p.remove(key)
        sp.edit()
            .putString("progress", p.toString())
            .putString("continue", encode(continueList().filter { it.key != key }))
            .putStringSet("watched", watched() + key)
            .apply()
    }

    fun lastEpisode(seriesId: Int): String? = sp.getString("last_ep_$seriesId", null)

    fun setLastEpisode(seriesId: Int, episodeId: String) {
        sp.edit().putString("last_ep_$seriesId", episodeId).apply()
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

    private fun obj(k: String): JSONObject =
        runCatching { JSONObject(sp.getString(k, "{}") ?: "{}") }.getOrDefault(JSONObject())
}
