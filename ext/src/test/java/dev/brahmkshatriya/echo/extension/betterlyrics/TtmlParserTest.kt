package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LyricsParseException
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.TtmlParser
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.TtmlTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtmlParserTest {

    @Test
    fun `parses lines syllables and spacing of a word timed document`() {
        val document = TtmlParser.parse(TestResources.read("ttml_basic.xml"))

        assertEquals(LyricsFormat.TTML, document.format)
        assertEquals("en", document.language)
        assertEquals(200_000L, document.trackDurationMs)
        assertEquals(2, document.lines.size)

        val first = document.lines[0]
        assertEquals("Look at the stars", first.text)
        assertEquals(10_500L, first.startMs)
        assertEquals(12_000L, first.endMs)
        assertEquals(4, first.syllables.size)
        assertEquals("Look", first.syllables[0].text)
        assertEquals(10_500L, first.syllables[0].startMs)
        assertEquals(10_800L, first.syllables[0].endMs)
        assertEquals(12_000L, first.syllables[3].endMs)

        val second = document.lines[1]
        assertEquals("How they shine", second.text)
        assertEquals(13_000L, second.startMs)
        assertTrue(document.lines[1].startMs > document.lines[0].startMs)
    }

    @Test
    fun `keeps vocalist agents background vocals translations and empty lines`() {
        val document = TtmlParser.parse(TestResources.read("ttml_advanced.xml"))

        assertEquals(4, document.lines.size)
        val first = document.lines[0]
        assertEquals("Look up now", first.text)
        assertEquals("v1", first.agent)
        assertEquals("L1", first.key)

        assertEquals(1, document.backgroundLines.size)
        assertEquals("(oh)", document.backgroundLines[0].text)
        assertEquals(7_000L, document.backgroundLines[0].startMs)
        assertEquals(8_000L, document.backgroundLines[0].endMs)

        assertEquals("Schau die Sterne an", document.translations["de"]?.get("L1"))

        val duet = document.lines[1]
        assertEquals("Duet line", duet.text)
        assertEquals(9_500L, duet.startMs)
        assertEquals(12_000L, duet.endMs)
        assertEquals("v2", duet.agent)

        val instrumental = document.lines[2]
        assertEquals("", instrumental.text)
        assertEquals(13_000L, instrumental.startMs)
        assertEquals(18_000L, instrumental.endMs)

        val recovered = document.lines[3]
        assertEquals("Still parsed", recovered.text)
        assertEquals(19_000L, recovered.startMs)
        assertEquals(20_000L, recovered.endMs)
    }

    @Test
    fun `does not invent timing when a paragraph has no timestamps`() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body>
                <div>
                  <p><span>No</span> <span>timing</span></p>
                  <p begin="5.0" end="6.0"><span begin="5.0" end="6.0">Timed</span></p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val document = TtmlParser.parse(xml)
        assertEquals(1, document.lines.size)
        assertEquals("Timed", document.lines[0].text)
    }

    @Test
    fun `rejects malformed xml and empty documents`() {
        runCatching { TtmlParser.parse("<tt><body><p>broken") }
            .onSuccess { throw AssertionError("Malformed XML must fail") }
            .onFailure { assertTrue(it is LyricsParseException) }

        runCatching { TtmlParser.parse("") }
            .onSuccess { throw AssertionError("Empty document must fail") }
            .onFailure { assertTrue(it is LyricsParseException) }

        runCatching {
            TtmlParser.parse("""<html><body><p begin=\"1\" end=\"2\">not ttml</p></body></html>""")
        }.onSuccess { throw AssertionError("Non TTML root must fail") }
            .onFailure { assertTrue(it is LyricsParseException) }
    }

    @Test
    fun `parses TTML clock and unit time formats`() {
        assertEquals(33_642L, TtmlTime.parseMs("33.642"))
        assertEquals(33_642L, TtmlTime.parseMs("0:33.642"))
        assertEquals(266_773L, TtmlTime.parseMs("4:26.773"))
        assertEquals(9_500L, TtmlTime.parseMs("0:00:09.500"))
        assertEquals(1_500L, TtmlTime.parseMs("1.5s"))
        assertEquals(250L, TtmlTime.parseMs("250ms"))
        assertEquals(12_000L, TtmlTime.parseMs("12"))
        assertEquals(2_500L, TtmlTime.parseMs("0:00:02:15", frameRate = 30.0))
        assertNull(TtmlTime.parseMs("abc"))
        assertNull(TtmlTime.parseMs(null))
        assertNull(TtmlTime.parseMs(""))
    }
}
