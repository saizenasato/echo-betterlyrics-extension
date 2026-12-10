package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.extension.betterlyrics.api.BetterLyricsApi
import dev.brahmkshatriya.echo.extension.betterlyrics.api.HttpResponse
import dev.brahmkshatriya.echo.extension.betterlyrics.api.HttpTransport
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsApiException
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsProvider
import dev.brahmkshatriya.echo.extension.betterlyrics.api.NoLyricsException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterLyricsApiTest {

    private class FakeTransport(
        private val handler: (String, Map<String, String>) -> HttpResponse
    ) : HttpTransport {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()

        override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
            urls += url
            this.headers += headers
            return handler(url, headers)
        }
    }

    private val query = BetterLyricsApi.Query(
        song = "Yellow",
        artist = "Coldplay",
        album = "Parachutes",
        durationSeconds = 269
    )

    @Test
    fun `fetches TTML with every available parameter`() = runBlocking {
        val transport = FakeTransport {
                _, _ -> HttpResponse(200, """{"ttml":"<tt/>","score":0.91}""")
        }
        val api = BetterLyricsApi(transport)

        val payload = api.fetchTtml(query) ?: throw AssertionError("Expected a payload")

        assertEquals(LyricsProvider.TTML, payload.provider)
        assertEquals("<tt/>", payload.raw)
        assertEquals(0.91, payload.score!!, 0.0001)

        val url = transport.urls.single()
        assertEquals(
            "https://api.betterlyrics.org/getLyrics",
            url.substringBefore('?')
        )
        assertTrue(url.contains("s=Yellow"))
        assertTrue(url.contains("a=Coldplay"))
        assertTrue(url.contains("al=Parachutes"))
        assertTrue(url.contains("d=269"))
    }

    @Test
    fun `encodes special characters in parameters`() = runBlocking {
        val transport = FakeTransport { _, _ -> HttpResponse(200, """{"ttml":"<tt/>"}""") }
        val api = BetterLyricsApi(transport)

        api.fetchTtml(
            BetterLyricsApi.Query("Don't Stop – Me", "AC/DC", null, null)
        )

        val url = transport.urls.single()
        assertTrue(url.contains("s=Don%27t%20Stop%20%E2%80%93%20Me"))
        assertTrue(url.contains("a=AC%2FDC"))
        assertTrue(!url.contains("al="))
        assertTrue(!url.contains("d="))
    }

    @Test
    fun `sends the API key only when one is set`() = runBlocking {
        val withKey = FakeTransport { _, _ -> HttpResponse(200, """{"ttml":"<tt/>"}""") }
        BetterLyricsApi(withKey, apiKey = { "secret" }).fetchTtml(query)
        assertEquals("secret", withKey.headers.single()["X-API-Key"])

        val withoutKey = FakeTransport { _, _ -> HttpResponse(200, """{"ttml":"<tt/>"}""") }
        BetterLyricsApi(withoutKey, apiKey = { "  " }).fetchTtml(query)
        assertNull(withoutKey.headers.single()["X-API-Key"])
    }

    @Test
    fun `fetches provider specific lyrics`() = runBlocking {
        val transport = FakeTransport {
                _, _ -> HttpResponse(200, """{"lyrics":"[00:01.00]line","provider":"kugou"}""")
        }
        val api = BetterLyricsApi(transport)

        val payload = api.fetchProvider(LyricsProvider.KUGOU, query)
            ?: throw AssertionError("Expected a payload")

        assertEquals("[00:01.00]line", payload.raw)
        assertTrue(transport.urls.single().endsWith("/kugou/getLyrics?s=Yellow&a=Coldplay&al=Parachutes&d=269"))
    }

    @Test
    fun `maps API errors to typed exceptions`() = runBlocking {
        suspend fun errorFor(code: Int, body: String, retryAfter: String? = null) = runCatching {
            val headers = if (retryAfter != null) mapOf("Retry-After" to retryAfter) else emptyMap()
            BetterLyricsApi(FakeTransport { _, _ -> HttpResponse(code, body, headers) })
                .fetchTtml(query)
        }.exceptionOrNull()

        assertTrue(errorFor(401, """{"error":"API key required"}""") is LyricsApiException.AuthRequired)
        assertTrue(errorFor(403, "{}") is LyricsApiException.Forbidden)
        assertTrue(errorFor(429, "{}", retryAfter = "60") is LyricsApiException.RateLimited)
        assertEquals(
            60L,
            (errorFor(429, "{}", retryAfter = "60") as LyricsApiException.RateLimited).retryAfterSeconds
        )
        assertTrue(errorFor(404, """{"error":"No lyrics available"}""") is NoLyricsException)
        assertTrue(errorFor(500, "{}") is LyricsApiException.ServerError)
    }

    @Test
    fun `rejects invalid json and empty bodies`() = runBlocking {
        val invalid = runCatching {
            BetterLyricsApi(FakeTransport { _, _ -> HttpResponse(200, "<html>oops</html>") })
                .fetchTtml(query)
        }.exceptionOrNull()
        assertTrue(invalid is LyricsApiException.ServerError)

        val empty = runCatching {
            BetterLyricsApi(FakeTransport { _, _ -> HttpResponse(200, "") }).fetchTtml(query)
        }.exceptionOrNull()
        assertTrue(empty is NoLyricsException)
    }

    @Test
    fun `returns null when the response has no lyrics`() = runBlocking {
        val api = BetterLyricsApi(FakeTransport { _, _ -> HttpResponse(200, """{"ttml":"  "}""") })
        assertNull(api.fetchTtml(query))

        val providerApi = BetterLyricsApi(FakeTransport { _, _ -> HttpResponse(200, "{}") })
        assertNull(providerApi.fetchProvider(LyricsProvider.QQ, query))
    }
}
