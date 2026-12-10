package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LrcParser
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LyricsParseException
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.QrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrcAndLrcParserTest {

    @Test
    fun `parses QRC word timing and keeps word order`() {
        val document = QrcParser.parse(TestResources.read("qq_sample.qrc"))

        assertEquals(LyricsFormat.QRC, document.format)
        assertEquals(4, document.lines.size)

        assertEquals(0L, document.lines[0].startMs)
        assertEquals(1_000L, document.lines[0].endMs)
        assertEquals("", document.lines[0].text)

        val first = document.lines[1]
        assertEquals("Look at the stars", first.text)
        assertEquals(1_000L, first.startMs)
        assertEquals(4_500L, first.endMs)
        assertEquals(4, first.syllables.size)
        assertEquals("Look", first.syllables[0].text)
        assertEquals(1_000L, first.syllables[0].startMs)
        assertEquals(1_300L, first.syllables[0].endMs)
        assertEquals("stars", first.syllables[3].text)
        assertEquals(2_000L, first.syllables[3].startMs)

        val tagged = document.lines[3]
        assertEquals("Tag words", tagged.text)
        assertEquals(7_000L, tagged.syllables[0].startMs)
        assertEquals(7_500L, tagged.syllables[0].endMs)
    }

    @Test
    fun `rejects malformed and empty QRC`() {
        runCatching { QrcParser.parse("") }
            .onSuccess { throw AssertionError("Empty QRC must fail") }
            .onFailure { assertTrue(it is LyricsParseException) }

        runCatching { QrcParser.parse("[12,500]ok\nnot-a-line") }
            .onSuccess { throw AssertionError("Malformed QRC must fail") }
            .onFailure { assertTrue(it is LyricsParseException) }
    }

    @Test
    fun `parses LRC stamps offset and repeated lines`() {
        val document = LrcParser.parse(TestResources.read("kugou_sample.lrc"))

        assertEquals(LyricsFormat.LRC, document.format)
        assertEquals(5, document.lines.size)

        assertEquals(10_100L, document.lines[0].startMs)
        assertEquals("First line", document.lines[0].text)
        assertEquals(12_600L, document.lines[0].endMs)

        assertEquals("Second line", document.lines[1].text)
        assertEquals(15_100L, document.lines[2].startMs)
        assertEquals("Repeated line", document.lines[2].text)
        assertEquals(20_100L, document.lines[3].startMs)
        assertEquals(25_357L, document.lines[4].startMs)

        val ordered = document.lines.map { it.startMs }
        assertEquals(ordered.sorted(), ordered)
    }

    @Test
    fun `uses the track duration for the last LRC line`() {
        val document = LrcParser.parse("[00:01.00]Only line", trackDurationMs = 9_000L)
        assertEquals(1_000L, document.lines[0].startMs)
        assertEquals(9_000L, document.lines[0].endMs)
    }

    @Test
    fun `rejects empty LRC`() {
        runCatching { LrcParser.parse(" ") }
            .onSuccess { throw AssertionError("Empty LRC must fail") }
            .onFailure { assertTrue(it is LyricsParseException) }
    }
}
