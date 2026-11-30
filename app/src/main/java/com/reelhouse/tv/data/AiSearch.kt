package com.reelhouse.tv.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

const val MODEL_FAST = "claude-haiku-5-5"
const val MODEL_SMART = "claude-sonnet-5-5"

/** A compact, stable text listing of the library that the AI reads, plus a lookup from its short IDs back to titles. */
class Catalog(val text: String, val byId: Map<String, Title>, val count: Int) {
    val approxTokens: Int get() = text.length / 3

    companion object {
        /** About 700k tokens; larger libraries keep their most recently added titles. */
        private const val MAX_CHARS = 2_100_000

        fun build(movies: List<Title>, series: List<Title>): Catalog {
            val byId = HashMap<String, Title>()
            val sb = StringBuilder()
            var count = 0
            fun section(header: String, prefix: String, list: List<Title>, budget: Int) {
                sb.append(header).append('\n')
                val groups = LinkedHashMap<String, Title>()
                for (t in list.sortedByDescending { it.added }) {
                    val k = normalizeTitle(t.display) + "|" + (t.shownYear ?: "")
                    val prev = groups[k]
                    if (prev == null || (prev.poster.isNullOrBlank() && !t.poster.isNullOrBlank())) groups[k] = t
                }
                // Alphabetical order keeps the text identical between searches, so it can be cached.
                var used = 0
                val kept = groups.values.toList()
                val lines = ArrayList<Pair<String, Title>>()
                for (t in kept) {
                    val year = t.shownYear
                    val name = t.display.replace('\n', ' ').replace('|', '/')
                    val line = if (year != null && !name.contains(year)) "$name ($year)" else name
                    if (used + line.length + 8 > budget) break
                    used += line.length + 8
                    lines += line to t
                }
                lines.sortBy { it.first.lowercase() }
                lines.forEachIndexed { i, (line, t) ->
                    val id = "$prefix$i"
                    byId[id] = t
                    sb.append(id).append('|').append(line).append('\n')
                }
                count += lines.size
            }
            val total = (movies.size + series.size).coerceAtLeast(1)
            val movieBudget = (MAX_CHARS.toLong() * movies.size / total).toInt().coerceAtLeast(MAX_CHARS / 4)
            section("MOVIES:", "m", movies, movieBudget)
            section("SERIES:", "s", series, MAX_CHARS - sb.length)
            return Catalog(sb.toString(), byId, count)
        }
    }
}

fun normalizeTitle(s: String): String {
    val n = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("""\(\d{4}\)"""), "")
        .replace(Regex("""\b(4k|uhd|fhd|hd|sd|multi[- ]?sub|vostfr|dual)\b"""), "")
        .replace("&", "and")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
    return n.removePrefix("the ").trim()
}

data class AiHit(val id: String, val reason: String)

/** Calls the Claude Messages API with the person's own key. */
class AiSearch(private val key: String, private val model: String) {

    fun ask(catalog: Catalog, query: String): List<AiHit> {
        val (code, body) = try {
            post(request(catalog, query, longCache = true))
        } catch (e: IOException) {
            throw IOException("Couldn't reach the AI service. Check your internet connection.")
        }
        val (finalCode, finalBody) = if (code == 400 && body.contains("ttl")) post(request(catalog, query, longCache = false)) else code to body
        if (finalCode !in 200..299) throw IOException(errorMessage(finalCode, finalBody))
        val o = JSONObject(finalBody)
        val text = buildString {
            val content = o.optJSONArray("content") ?: JSONArray()
            for (i in 0 until content.length()) {
                val c = content.optJSONObject(i) ?: continue
                if (c.optString("type") == "text") append(c.optString("text")).append('\n')
            }
        }
        return text.lineSequence()
            .map { it.trim().removePrefix("- ").trim() }
            .filter { '|' in it }
            .mapNotNull { line ->
                val id = line.substringBefore('|').trim()
                val reason = line.substringAfter('|').trim()
                if (catalog.byId.containsKey(id)) AiHit(id, reason) else null
            }
            .distinctBy { it.id }
            .toList()
    }

    private fun request(catalog: Catalog, query: String, longCache: Boolean): JSONObject {
        val cache = JSONObject().put("type", "ephemeral")
        if (longCache) cache.put("ttl", "1h")
        val system = JSONArray()
            .put(JSONObject().put("type", "text").put("text", INSTRUCTIONS))
            .put(JSONObject().put("type", "text").put("text", "LIBRARY\n" + catalog.text).put("cache_control", cache))
        return JSONObject()
            .put("model", model)
            .put("max_tokens", 3000)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Request: $query")))
    }

    private fun post(json: JSONObject): Pair<Int, String> {
        val conn = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 180_000
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("x-api-key", key)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.outputStream.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val msg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()
        return when (code) {
            401 -> "Your Claude API key wasn't accepted. Check it in Settings."
            403 -> "This API key isn't allowed to use that model. " + (msg ?: "")
            429 -> "Too many searches at once. Wait a moment and try again."
            529, 503 -> "The AI service is busy right now. Try again in a minute."
            else -> msg ?: "AI search failed (HTTP $code)."
        }.trim()
    }

    companion object {
        private val INSTRUCTIONS = """
            You help someone choose what to watch from their own IPTV library. The library is listed below, one title per line as ID|Title (year), split into MOVIES and SERIES.
            Titles may carry odd formatting, language tags or quality labels. Use your knowledge of film and TV to recognise what each title is: its genre, cast, director, tone, plot, era and country.
            The person's request may describe a mood or vibe, a genre, an actor or director, an era, a plot element, titles they liked, or anything else. Read it generously and pick the library titles that best fit it.
            If they name an actor or director, include everything in the library they worked on. Only use IDs that appear in the library; never invent titles or IDs. Do not list the same film twice.
            Reply with up to 60 matches, best first, one per line, exactly in the form ID|reason. The reason is at most 12 words saying why it fits, written in the language of the request. Write nothing else. If nothing fits, reply with the single line NONE.
        """.trimIndent()
    }
}
