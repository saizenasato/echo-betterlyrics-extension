package dev.brahmkshatriya.echo.extension.betterlyrics.model

/**
 * A single timed word or syllable. Text is trimmed, so the display text of a line
 * comes from [LyricLine.text].
 */
data class Syllable(
    val text: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * A timed lyric line. A line can be empty (instrumental / gap), in which case [syllables]
 * is empty and the timing still comes from the source document.
 *
 * [text] is the display text of the line. When it is not given, it is rebuilt from the
 * syllables.
 */
data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val syllables: List<Syllable> = emptyList(),
    val text: String = syllables.joinToString("") { it.text }
        .replace(WHITESPACE, " ")
        .trim(),
    val agent: String? = null,
    val key: String? = null
) {
    companion object {
        private val WHITESPACE = Regex("\\s+")
    }
}

/** Lyrics source format of a parsed document. */
enum class LyricsFormat(val label: String) {
    TTML("TTML"),
    QRC("QRC"),
    LRC("LRC")
}

/**
 * A parsed lyrics document. Timing is always in milliseconds.
 *
 * [translations] maps a language tag to line key -> translated text, as found in the source.
 * [backgroundLines] holds background vocal lines when the source separates them.
 */
data class LyricsDocument(
    val lines: List<LyricLine>,
    val format: LyricsFormat,
    val language: String? = null,
    val translations: Map<String, Map<String, String>> = emptyMap(),
    val backgroundLines: List<LyricLine> = emptyList(),
    val trackDurationMs: Long? = null
) {
    /** Plain text of the document, one line per lyric line. */
    val text: String
        get() = lines.joinToString("\n") { it.text }
}
