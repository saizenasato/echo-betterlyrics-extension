package dev.brahmkshatriya.echo.extension.betterlyrics.parse

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricLine
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import dev.brahmkshatriya.echo.extension.betterlyrics.model.Syllable

/**
 * Parses QQ Music QRC lyrics.
 *
 * QRC line format: `[lineStartMs,lineDurationMs]word(startMs,durationMs)word(startMs,durationMs)`.
 * The tag based variant `<startMs,durationMs>word` is accepted too, because some
 * responses carry it. Line breaks, word order and word spacing are preserved.
 */
object QrcParser {

    private val LINE = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val METADATA = Regex("^\\[([a-zA-Z]+):([^]]*)]$")
    private val TAG_WORD = Regex("<(\\d+),(\\d+)>([^<]*)")
    private val SUFFIX_WORD = Regex("([^()\\[\\]]*?)\\((\\d+),(\\d+)\\)")
    private val WHITESPACE = Regex("\\s+")

    fun parse(content: String): LyricsDocument {
        if (content.isBlank()) throw LyricsParseException("Empty QRC document")

        val lines = mutableListOf<LyricLine>()

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (METADATA.matches(line)) continue

            val match = LINE.matchEntire(line)
                ?: throw LyricsParseException("Malformed QRC line: ${line.take(40)}")
            val lineStart = match.groupValues[1].toLongOrNull()
                ?: throw LyricsParseException("Malformed QRC line start: ${match.groupValues[1]}")
            val lineDuration = match.groupValues[2].toLongOrNull() ?: 0L
            val payload = match.groupValues[3]

            val syllables = parseSyllables(payload)
            val text = stripTags(payload).replace(WHITESPACE, " ").trim()

            // Empty lines are kept: they mark instrumental or gap sections.
            lines += LyricLine(
                startMs = lineStart,
                endMs = lineStart + lineDuration.coerceAtLeast(0),
                syllables = syllables,
                text = text
            )
        }

        if (lines.isEmpty()) throw LyricsParseException("QRC document has no lyric lines")
        return LyricsDocument(lines = lines.sortedBy { it.startMs }, format = LyricsFormat.QRC)
    }

    private fun parseSyllables(payload: String): List<Syllable> {
        val tagWords = TAG_WORD.findAll(payload).toList()
        if (tagWords.isNotEmpty()) {
            return tagWords.mapNotNull { match ->
                val text = match.groupValues[3].trim()
                if (text.isEmpty()) return@mapNotNull null
                val start = match.groupValues[1].toLong()
                val duration = match.groupValues[2].toLong()
                Syllable(text, start, start + duration)
            }
        }

        val suffixWords = SUFFIX_WORD.findAll(payload).toList()
        if (suffixWords.isEmpty()) return emptyList()
        return suffixWords.mapNotNull { match ->
            val text = match.groupValues[1].trim()
            if (text.isEmpty()) return@mapNotNull null
            val start = match.groupValues[2].toLong()
            val duration = match.groupValues[3].toLong()
            Syllable(text, start, start + duration)
        }
    }

    private fun stripTags(payload: String): String = payload
        .replace(TAG_WORD, "$3")
        .replace(SUFFIX_WORD, "$1")
}
