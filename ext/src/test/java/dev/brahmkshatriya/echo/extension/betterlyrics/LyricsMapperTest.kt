package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsProvider
import dev.brahmkshatriya.echo.extension.betterlyrics.echo.LyricsMapper
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricLine
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import dev.brahmkshatriya.echo.extension.betterlyrics.model.Syllable
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.TtmlParser
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsMapperTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `maps a TTML document to timed lines`() {
        val document = TtmlParser.parse(TestResources.read("ttml_basic.xml"))
        val mapped = LyricsMapper.toEcho(document, LyricsProvider.TTML, 0.9)

        assertEquals(2, mapped.lyric.list.size)
        assertFalse(mapped.lyric.fillTimeGaps)

        val items = mapped.lyric.list
        assertEquals("Look at the stars", items[0].text)
        assertEquals(10_500L, items[0].startTime)
        assertEquals(12_000L, items[0].endTime)
        assertEquals("How they shine", items[1].text)
        assertEquals(13_000L, items[1].startTime)

        assertEquals("TTML", mapped.extras[LyricsMapper.KEY_PROVIDER])
        assertEquals("TTML", mapped.extras[LyricsMapper.KEY_FORMAT])
        assertEquals("0.9", mapped.extras[LyricsMapper.KEY_SCORE])
    }

    @Test
    fun `keeps syllable timing in the extras`() {
        val document = TtmlParser.parse(TestResources.read("ttml_basic.xml"))
        val extras = LyricsMapper.toEcho(document, LyricsProvider.TTML, null).extras

        val payload = extras[LyricsMapper.KEY_SYLLABLES]
            ?: throw AssertionError("Missing syllable timing")
        val lines = json.decodeFromString<List<LyricsMapper.LineTiming>>(payload)

        assertEquals(2, lines.size)
        assertEquals(4, lines[0].words.size)
        assertEquals("Look", lines[0].words[0].text)
        assertEquals(10_500L, lines[0].words[0].startMs)
        assertEquals(10_800L, lines[0].words[0].endMs)
        assertEquals(12_000L, lines[0].words[3].endMs)
    }

    @Test
    fun `keeps instrumental lines and clamps overlapping line ends`() {
        val document = LyricsDocument(
            lines = listOf(
                LyricLine(1_000, 5_000, listOf(Syllable("One", 1_000, 5_000))),
                LyricLine(4_000, 6_000, emptyList()),
                LyricLine(7_000, 8_000, listOf(Syllable("Two", 7_000, 8_000)))
            ),
            format = LyricsFormat.TTML
        )

        val items = LyricsMapper.toEcho(document, LyricsProvider.TTML, null).lyric.list
        assertEquals(3, items.size)
        assertEquals(4_000L, items[0].endTime)
        assertEquals("", items[1].text)
        assertEquals(6_000L, items[1].endTime)
        assertEquals("Two", items[2].text)
    }

    @Test
    fun `line start times follow playback for the lyrics screen`() {
        val document = TtmlParser.parse(TestResources.read("ttml_basic.xml"))
        val items = LyricsMapper.toEcho(document, LyricsProvider.TTML, null).lyric.list
        val starts = items.map { it.startTime }

        // LyricsFragment selects the last line whose start time is before playback.
        fun activeAt(timeMs: Long) = starts.indexOfLast { it <= timeMs }

        assertEquals(-1, activeAt(1_000))
        assertEquals(0, activeAt(10_500))
        assertEquals(0, activeAt(12_900))
        assertEquals(1, activeAt(13_000))
        assertEquals(1, activeAt(60_000))
        assertTrue(items.all { it.endTime >= it.startTime })
    }
}
