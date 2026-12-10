package dev.brahmkshatriya.echo.extension.betterlyrics.echo

import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsProvider
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricLine
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Converts a parsed document into Echo's lyrics model.
 *
 * Echo's lyrics screen (`LyricsFragment`) follows playback only for [Lyrics.Timed]:
 * it scrolls to, and highlights, the line whose `startTime` is the last one before the
 * playback position, and it seeks when a line is tapped. [Lyrics.WordByWord] is rendered
 * as one row per word and is not followed by the current screen, so this mapper returns
 * line timed lyrics and keeps the word timing in the extras of the lyrics object.
 *
 * The extras keys are:
 * - `betterlyrics.provider`, `betterlyrics.score`, `betterlyrics.format`, `betterlyrics.language`
 * - `betterlyrics.syllables`: JSON array of lines with their words and timings
 * - `betterlyrics.background`: JSON array of background vocal lines (when present)
 * - `betterlyrics.translations`: JSON map of language -> line key -> text (when present)
 */
object LyricsMapper {

    const val KEY_PROVIDER = "betterlyrics.provider"
    const val KEY_SCORE = "betterlyrics.score"
    const val KEY_FORMAT = "betterlyrics.format"
    const val KEY_LANGUAGE = "betterlyrics.language"
    const val KEY_SYLLABLES = "betterlyrics.syllables"
    const val KEY_BACKGROUND = "betterlyrics.background"
    const val KEY_TRANSLATIONS = "betterlyrics.translations"

    data class Mapped(
        val lyric: Lyrics.Timed,
        val extras: Map<String, String>
    )

    private val json = Json {
        encodeDefaults = false
        explicitNulls = false
    }

    fun toEcho(document: LyricsDocument, provider: LyricsProvider, score: Double?): Mapped {
        val sorted = document.lines.sortedBy { it.startMs }.filter { it.startMs >= 0 }
        val items = sorted.mapIndexed { index, line ->
            val start = line.startMs
            val nextStart = sorted.getOrNull(index + 1)?.startMs
            val end = when {
                nextStart != null && nextStart > start && nextStart < line.endMs -> nextStart
                else -> line.endMs
            }
            Lyrics.Item(line.text, start, maxOf(end, start))
        }

        val extras = buildMap {
            put(KEY_PROVIDER, provider.label)
            put(KEY_FORMAT, document.format.label)
            score?.let { put(KEY_SCORE, it.toString()) }
            document.language?.takeIf { it.isNotBlank() }?.let { put(KEY_LANGUAGE, it) }
            put(KEY_SYLLABLES, json.encodeToString(document.lines.map { it.toTiming() }))
            if (document.backgroundLines.isNotEmpty()) {
                put(KEY_BACKGROUND, json.encodeToString(document.backgroundLines.map { it.toTiming() }))
            }
            if (document.translations.isNotEmpty()) {
                put(KEY_TRANSLATIONS, json.encodeToString(document.translations))
            }
        }

        // fillTimeGaps stays off: empty lines would otherwise appear between every line.
        return Mapped(Lyrics.Timed(items, fillTimeGaps = false), extras)
    }

    private fun LyricLine.toTiming() = LineTiming(
        startMs = startMs,
        endMs = endMs,
        agent = agent,
        key = key,
        words = syllables.map { WordTiming(it.text, it.startMs, it.endMs) }
    )

    @Serializable
    data class LineTiming(
        val startMs: Long,
        val endMs: Long,
        val agent: String? = null,
        val key: String? = null,
        val words: List<WordTiming> = emptyList()
    )

    @Serializable
    data class WordTiming(
        val text: String,
        val startMs: Long,
        val endMs: Long
    )
}
