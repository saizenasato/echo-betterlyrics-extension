package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.extension.betterlyrics.api.BetterLyricsApi
import dev.brahmkshatriya.echo.extension.betterlyrics.api.HttpResponse
import dev.brahmkshatriya.echo.extension.betterlyrics.api.HttpTransport
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LrclibClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrclibClientTest {

    private class RecordingTransport(
        private val body: String,
        private val code: Int = 200
    ) : HttpTransport {
        val urls = mutableListOf<String>()
        override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
            urls += url
            return HttpResponse(code, body)
        }
    }

    private fun entry(
        id: Long,
        track: String = "Sample",
        artist: String = "Artist",
        duration: Double = 200.0,
        synced: String? = "[00:01.00]Line one\n[00:05.00]Line two",
        instrumental: Boolean = false
    ): String = buildString {
        append("{\"id\":$id,\"trackName\":\"$track\",\"artistName\":\"$artist\",")
        append("\"albumName\":\"Album\",\"duration\":$duration,")
        append("\"instrumental\":$instrumental,")
        append("\"plainLyrics\":\"Line one\",")
        append("\"syncedLyrics\":")
        if (synced == null) append("null") else append("\"").append(synced.replace("\n", "\\n")).append("\"")
        append("}")
    }

    private val query = BetterLyricsApi.Query("Sample", "Artist", "Album", 200)

    @Test
    fun `returns the best matching synced lyrics`() = runBlocking {
        val transport = RecordingTransport(
            "[${entry(1, track = "Other", artist = "Someone", duration = 400.0)}," +
                "${entry(2, duration = 201.0)}]"
        )
        val document = LrclibClient(transport).fetch(query, null)

        requireNotNull(document)
        assertEquals("Line one", document.lines.first().text)
        assertEquals(2, document.lines.size)
        assertTrue(transport.urls.single().startsWith("https://lrclib.net/api/search?"))
        assertTrue(transport.urls.single().contains("track_name=Sample"))
        assertTrue(transport.urls.single().contains("artist_name=Artist"))
    }

    @Test
    fun `skips instrumental and unsynced entries`() = runBlocking {
        val transport = RecordingTransport(
            "[${entry(1, instrumental = true)},${entry(2, synced = null)}]"
        )

        assertNull(LrclibClient(transport).fetch(query, null))
    }

    @Test
    fun `rejects an entry with a different title`() = runBlocking {
        val transport = RecordingTransport("[${entry(1, track = "Another Song", artist = "Nobody")}]")

        assertNull(LrclibClient(transport).fetch(query, null))
    }

    @Test
    fun `retries with a title only search when the first search is empty`() = runBlocking {
        val transport = RecordingTransport("[]")
        LrclibClient(transport).fetch(query, null)

        assertEquals(2, transport.urls.size)
        assertTrue(transport.urls[1].contains("track_name=Sample"))
        assertTrue(!transport.urls[1].contains("artist_name="))
    }

    @Test
    fun `returns null on a server error`() = runBlocking {
        val transport = RecordingTransport("oops", code = 500)

        assertNull(LrclibClient(transport).fetch(query, null))
    }
}
