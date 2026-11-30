package com.reelhouse.tv.data

enum class Kind { MOVIE, SERIES }

data class Category(val id: String, val name: String)

data class Title(
    val kind: Kind,
    val id: Int,
    val name: String,
    val poster: String?,
    val backdrop: String?,
    val rating: Double,
    val categoryId: String,
    val added: Long,
    val ext: String,
    val year: String?,
    val plot: String?,
    val tmdbId: Int? = null,
    /** Genre names from TMDB; empty until matched. */
    val genres: List<String> = emptyList(),
) {
    val key: String get() = (if (kind == Kind.MOVIE) "M:" else "S:") + id
    val display: String by lazy { cleanName(name) }
    val shownYear: String? get() = year?.takeIf { it.length == 4 } ?: yearIn(name)
}

data class Channel(
    val id: Int,
    val num: Int,
    val name: String,
    val logo: String?,
    val categoryId: String,
)

data class Episode(
    val id: String,
    val season: Int,
    val num: Int,
    val title: String,
    val ext: String,
    val plot: String?,
    val image: String?,
    val durationSecs: Int,
) {
    val key: String get() = "E:$id"
    val cleanTitle: String
        get() {
            val m = episodeRe.find(title)
            val rest = m?.groupValues?.get(1)?.trim()
            return when {
                !rest.isNullOrBlank() -> rest
                m != null -> "Episode $num"
                else -> title
            }
        }
}

data class Details(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val director: String?,
    val year: String?,
    val rating: Double?,
    val duration: String?,
    val backdrop: String?,
    val poster: String?,
    val ext: String?,
    val seasons: Map<Int, List<Episode>> = emptyMap(),
)

data class EpgEntry(val title: String, val start: Long, val end: Long, val description: String?)

data class Account(val server: String, val user: String, val pass: String)

data class ContinueEntry(
    val key: String,
    val title: String,
    val subtitle: String?,
    val poster: String?,
    val url: String,
    val position: Long,
    val duration: Long,
    val updated: Long,
    val titleKey: String,
) {
    val fraction: Float get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
}

private val episodeRe = Regex("""(?i)\bs\d{1,2}\s*e\d{1,3}\b\s*[-:.]?\s*(.*)$""")
private val prefixRe = Regex("""^\s*(?:\|[^|]{1,14}\|\s*|\[[^\]]{1,14}]\s*|[A-Z0-9]{2,4}\s*[-|:•]\s+)""")

/** Strips provider prefixes like "EN - ", "|4K| " or "[NF] " from titles. */
fun cleanName(raw: String): String {
    var s = raw
    repeat(2) { s = prefixRe.replaceFirst(s, "") }
    return s.trim().ifBlank { raw.trim() }
}

fun yearIn(text: String): String? = Regex("""\((\d{4})\)""").find(text)?.groupValues?.get(1)
