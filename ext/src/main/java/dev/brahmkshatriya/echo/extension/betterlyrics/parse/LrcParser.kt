package dev.brahmkshatriya.echo.extension.betterlyrics.parse

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricLine
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import dev.brahmkshatriya.echo.extension.betterlyrics.model.Syllable

/**
 * Parses LRC lyrics as returned by the Kugou provider.
 *
 * Supports `[mm:ss.xx]` and `[mm:ss.xxx]` stamps, multiple stamps on one line,
 * `[offset:ms]`, metadata tags and the enhanced `<mm:ss.xx>` word timing form.
 * A line end is the next line start; the last line uses [trackDurationMs] when known.
 */
object LrcParser {

    private val TIME = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val METADATA = Regex("^\\[([a-zA-Z#]+):([^]]*)]$")
    private val WORD_TIME = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")

    private class RawLine(val startMs: Long, val text: String)

    fun parse(content: String, trackDurationMs: Long? = null): LyricsDocument {
        if (content.isBlank()) throw LyricsParseException("Empty LRC document")

        var offsetMs = 0L
        val raw = mutableListOf<RawLine>()

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val metadata = METADATA.matchEntire(line)
            if (metadata != null) {
                if (metadata.groupValues[1].equals("offset", ignoreCase = true)) {
                    offsetMs = metadata.groupValues[2].trim().toLongOrNull() ?: 0L
                }
                continue
            }

            val stamps = mutableListOf<Long>()
            var rest = line
            while (true) {
                val match = TIME.find(rest) ?: break
                if (match.range.first != 0) break
                val minutes = match.groupValues[1].toLongOrNull() ?: break
                val seconds = match.groupValues[2].toLongOrNull() ?: break
                val fraction = match.groupValues[3]
                val millis = when (fraction.length) {
                    0 -> 0L
                    1 -> fraction.toLong() * 100
                    2 -> fraction.toLong() * 10
                    else -> fraction.take(3).toLong()
                }
                stamps += minutes * 60_000 + seconds * 1_000 + millis
                rest = rest.substring(match.range.last + 1)
            }
            if (stamps.isEmpty()) continue

            val text = rest.trim()
            if (text.isEmpty()) continue
            stamps.forEach { raw += RawLine(it, text) }
        }

        if (raw.isEmpty()) throw LyricsParseException("LRC document has no timed lines")

        val sorted = raw.sortedBy { it.startMs }
        val lines = sorted.mapIndexed { index, line ->
            val start = (line.startMs + offsetMs).coerceAtLeast(0)
            val next = sorted.getOrNull(index + 1)?.let { (it.startMs + offsetMs).coerceAtLeast(0) }
            val end = when {
                next != null && next > start -> next
                trackDurationMs != null && trackDurationMs > start -> trackDurationMs
                else -> start + DEFAULT_LAST_LINE_MS
            }
            val syllables = parseWords(line.text, start, end)
            LyricLine(
                startMs = start,
                endMs = end,
                syllables = syllables,
                text = line.text.replace(WHITESPACE, " ").trim()
            )
        }

        return LyricsDocument(lines = lines, format = LyricsFormat.LRC, trackDurationMs = trackDurationMs)
    }

    private fun parseWords(text: String, lineStart: Long, lineEnd: Long): List<Syllable> {
        val matches = WORD_TIME.findAll(text).toList()
        if (matches.isEmpty()) return emptyList()

        val syllables = mutableListOf<Syllable>()
        matches.forEachIndexed { index, match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: return@forEachIndexed
            val seconds = match.groupValues[2].toLongOrNull() ?: return@forEachIndexed
            val fraction = match.groupValues[3]
            val millis = when (fraction.length) {
                0 -> 0L
                1 -> fraction.toLong() * 100
                2 -> fraction.toLong() * 10
                else -> fraction.take(3).toLong()
            }
            val start = minutes * 60_000 + seconds * 1_000 + millis
            val nextIndex = matches.getOrNull(index + 1)?.range?.first ?: text.length
            val word = text.substring(match.range.last + 1, nextIndex).trim()
            if (word.isNotEmpty()) {
                syllables += Syllable(word, start, lineEnd.coerceAtLeast(start))
            }
        }
        return syllables
    }

    private const val DEFAULT_LAST_LINE_MS = 5_000L
    private val WHITESPACE = Regex("\\s+")
}
