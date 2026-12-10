package dev.brahmkshatriya.echo.extension.betterlyrics.match

import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.betterlyrics.api.BetterLyricsApi
import java.text.Normalizer
import java.util.Locale

/**
 * Turns Echo track metadata into a clean API query, and decides when the API match
 * confidence is too low to trust.
 *
 * Remix, live and featuring tags stay in the query so that a version with different
 * lyrics does not silently match the studio version. Only featuring artists are removed
 * from the title, because they do not change the lyrics.
 */
object TrackMatcher {

    /** Confidence below this value is treated as "no reliable match". */
    const val MIN_CONFIDENCE = 0.20

    private val FEATURING = Regex(
        "\\s*[\\[(]?\\s*\\b(feat|featuring|ft|with)\\b\\.?\\s+[^)\\]]*[)\\]]?",
        RegexOption.IGNORE_CASE
    )
    private val DECORATION = Regex("[\\[(].*?[)\\]]")
    private val MULTI_SPACE = Regex("\\s+")

    fun query(track: Track): BetterLyricsApi.Query {
        val title = cleanTitle(track.title)
        val artist = cleanArtist(track.artists.joinToString(", ") { it.name })
        val album = track.album?.title?.let { normalizeDisplay(it) }
        val duration = track.duration?.takeIf { it > 0 }?.let { (it / 1000).toInt() }
        return BetterLyricsApi.Query(
            song = title,
            artist = artist.ifBlank { null },
            album = album?.ifBlank { null },
            durationSeconds = duration,
            isrc = track.isrc?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    /** Splits a free text search like `Artist - Title` into its parts. */
    fun splitQuery(raw: String): Pair<String, String?> {
        val query = raw.trim()
        val separators = listOf(" - ", " – ", " — ")
        for (separator in separators) {
            val index = query.indexOf(separator)
            if (index > 0) {
                val left = query.substring(0, index).trim()
                val right = query.substring(index + separator.length).trim()
                if (left.isNotEmpty() && right.isNotEmpty()) {
                    // Most users type "Artist - Title", but "Title - Artist" also occurs.
                    return right to left
                }
            }
        }
        val byDash = query.split(" - ", limit = 2)
        return if (byDash.size == 2) byDash[1].trim() to byDash[0].trim() else query to null
    }

    /** Removes a featuring artist from a title. Version tags are kept on purpose. */
    fun cleanTitle(title: String): String {
        val withoutFeaturing = title.replace(FEATURING, " ")
        val normalized = MULTI_SPACE.replace(withoutFeaturing, " ").trim()
            .trim('-', '–', '—', ',', ' ')
        return normalized.ifBlank { normalizeDisplay(title) }
    }

    /** Keeps the main artist, removing featuring artists. */
    fun cleanArtist(artist: String): String {
        if (artist.isBlank()) return ""
        val withoutFeaturing = artist.replace(FEATURING, " ")
        return normalizeDisplay(withoutFeaturing.substringBefore(',').trim().ifBlank { artist })
    }

    /** Lower case, no diacritics, single spaces. Used for comparisons and tests. */
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val stripped = decomposed.replace(Regex("\\p{Mn}+"), "")
        return stripped.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"')
            .replace(Regex("[^\\p{L}\\p{N}']+"), " ")
            .trim()
            .replace(MULTI_SPACE, " ")
    }

    /** The base title without bracketed decorations, used to compare versions. */
    fun baseTitle(title: String): String {
        val stripped = title.replace(DECORATION, " ").replace(MULTI_SPACE, " ").trim()
        return stripped.ifBlank { title.trim() }
    }

    /** True when lyrics from the API may be shown for this track. */
    fun isConfident(score: Double?): Boolean = score == null || score >= MIN_CONFIDENCE

    private fun normalizeDisplay(text: String): String =
        MULTI_SPACE.replace(text, " ").trim()
}
