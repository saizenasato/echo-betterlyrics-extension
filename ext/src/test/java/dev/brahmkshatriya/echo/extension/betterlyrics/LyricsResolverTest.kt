package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.extension.betterlyrics.api.BetterLyricsApi
import dev.brahmkshatriya.echo.extension.betterlyrics.api.HttpResponse
import dev.brahmkshatriya.echo.extension.betterlyrics.api.HttpTransport
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsApiException
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LrclibClient
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsProvider
import dev.brahmkshatriya.echo.extension.betterlyrics.api.NoLyricsException
import dev.brahmkshatriya.echo.extension.betterlyrics.res.LyricsResolver
import dev.brahmkshatriya.echo.extension.betterlyrics.res.ProviderMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsResolverTest {

    private class RoutingTransport(
        private val route: (String) -> HttpResponse
    ) : HttpTransport {
        val paths = mutableListOf<String>()

        override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
            paths += url.substringAfter("betterlyrics.org")
            return route(url)
        }
    }

    private val query = BetterLyricsApi.Query("Sample", "Artist", null, 200)

    private val ttml = """
        <tt xmlns="http://www.w3.org/ns/ttml"><body>
        <div><p begin="1.0" end="2.0"><span begin="1.0" end="2.0">Line</span></p></div>
        </body></tt>
    """.trimIndent()

    private val qrc = "[1000,2000]Line (1000,2000)\n"

    @Test
    fun `prefers TTML when it has lyrics`() = runBlocking {
        val transport = RoutingTransport { HttpResponse(200, """{"ttml":${jsonString(ttml)}}""") }
        val resolved = LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)

        assertEquals(LyricsProvider.TTML, resolved.provider)
        assertEquals("Line", resolved.document.lines.single().text)
        assertEquals(1, transport.paths.size)
    }

    @Test
    fun `falls back to QQ when TTML has no lyrics`() = runBlocking {
        val transport = RoutingTransport { url ->
            if (url.contains("/qq/")) HttpResponse(200, """{"lyrics":${jsonString(qrc)}}""")
            else HttpResponse(404, """{"error":"No lyrics available"}""")
        }
        val resolved = LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)

        assertEquals(LyricsProvider.QQ, resolved.provider)
        assertEquals(2, transport.paths.size)
        assertTrue(transport.paths[0].startsWith("/getLyrics"))
        assertTrue(transport.paths[1].startsWith("/qq/getLyrics"))
    }

    @Test
    fun `falls back when the returned document cannot be parsed`() = runBlocking {
        val transport = RoutingTransport { url ->
            when {
                url.contains("/kugou/") -> HttpResponse(200, """{"lyrics":${jsonString("[00:01.00]Kugou line")}}""")
                url.contains("/qq/") -> HttpResponse(404, "{}")
                else -> HttpResponse(200, """{"ttml":"not xml at all"}""")
            }
        }
        val resolved = LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)

        assertEquals(LyricsProvider.KUGOU, resolved.provider)
        assertEquals("Kugou line", resolved.document.lines.single().text)
        assertEquals(3, transport.paths.size)
    }

    @Test
    fun `falls back when the match confidence is too low`() = runBlocking {
        val transport = RoutingTransport { url ->
            if (url.contains("/qq/")) HttpResponse(200, """{"lyrics":${jsonString(qrc)}}""")
            else HttpResponse(200, """{"ttml":${jsonString(ttml)},"score":0.01}""")
        }
        val resolved = LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)

        assertEquals(LyricsProvider.QQ, resolved.provider)
    }

    @Test
    fun `does not fall back after an authentication error when a key is configured`() = runBlocking {
        val transport = RoutingTransport { HttpResponse(401, """{"error":"API key required"}""") }

        val error = runCatching {
            LyricsResolver(BetterLyricsApi(transport), apiKey = { "test-key" }).resolve(query, ProviderMode.AUTO)
        }.exceptionOrNull()

        assertTrue(error is LyricsApiException.AuthRequired)
        assertEquals(1, transport.paths.size)
    }

    @Test
    fun `falls back to the next provider on an auth error when no key is configured`() = runBlocking {
        val transport = RoutingTransport { url ->
            if (url.contains("/qq/")) HttpResponse(200, """{"lyrics":${jsonString(qrc)}}""")
            else HttpResponse(401, """{"error":"API key required"}""")
        }
        val resolved = LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)

        assertEquals(LyricsProvider.QQ, resolved.provider)
        assertEquals(2, transport.paths.size)
    }

    @Test
    fun `does not fall back after a rate limit`() = runBlocking {
        val transport = RoutingTransport {
            HttpResponse(429, "{}", mapOf("Retry-After" to "30"))
        }

        val error = runCatching {
            LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)
        }.exceptionOrNull()

        assertTrue(error is LyricsApiException.RateLimited)
        assertEquals(1, transport.paths.size)
    }

    @Test
    fun `reports no lyrics when every provider is empty`() = runBlocking {
        val transport = RoutingTransport { HttpResponse(404, """{"error":"No lyrics available"}""") }

        val error = runCatching {
            LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.AUTO)
        }.exceptionOrNull()

        assertTrue(error is NoLyricsException)
        assertEquals(3, transport.paths.size)
    }

    @Test
    fun `only asks the selected provider when one is chosen`() = runBlocking {
        val transport = RoutingTransport { HttpResponse(404, "{}") }

        runCatching { LyricsResolver(BetterLyricsApi(transport)).resolve(query, ProviderMode.QQ) }

        assertEquals(listOf("/qq/getLyrics?s=Sample&a=Artist&d=200"), transport.paths)
    }

    @Test
    fun `falls back to LRCLIB when every API provider is empty`() = runBlocking {
        val transport = RoutingTransport { url ->
            if (url.contains("lrclib.net")) {
                HttpResponse(
                    200,
                    "[{\"trackName\":\"Sample\",\"artistName\":\"Artist\",\"duration\":200.0," +
                        "\"syncedLyrics\":\"[00:01.00]From LRCLIB\\n[00:05.00]Second\"}]"
                )
            } else {
                HttpResponse(404, "{}")
            }
        }
        val resolved = LyricsResolver(
            BetterLyricsApi(transport),
            lrclib = LrclibClient(transport)
        ).resolve(query, ProviderMode.AUTO)

        assertEquals(LyricsProvider.LRCLIB, resolved.provider)
        assertEquals("From LRCLIB", resolved.document.lines.first().text)
    }

    @Test
    fun `caches a resolved document`() = runBlocking {
        val transport = RoutingTransport { HttpResponse(200, """{"ttml":${jsonString(ttml)}}""") }
        val resolver = LyricsResolver(BetterLyricsApi(transport))

        resolver.resolve(query, ProviderMode.AUTO)
        resolver.resolve(query, ProviderMode.AUTO)

        assertEquals(1, transport.paths.size)
    }

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(char)
            }
        }
        append('"')
    }
}
