package dev.brahmkshatriya.echo.extension.betterlyrics.api

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import kotlinx.serialization.json.Json

/** The lyrics providers reachable through the Better Lyrics API. */
enum class LyricsProvider(
    val key: String,
    val label: String,
    val path: String,
    val format: LyricsFormat
) {
    TTML("ttml", "TTML", "/getLyrics", LyricsFormat.TTML),
    QQ("qq", "QQ Music", "/qq/getLyrics", LyricsFormat.QRC),
    KUGOU("kugou", "Kugou", "/kugou/getLyrics", LyricsFormat.LRC),
    UNISON("unison", "Unison", "", LyricsFormat.TTML),
    LRCLIB("lrclib", "LRCLIB", "", LyricsFormat.LRC);

    companion object {
        fun fromKey(key: String?): LyricsProvider? = entries.firstOrNull { it.key == key }
    }
}

/** What one provider returned: the raw payload plus its match score, when given. */
data class ProviderPayload(
    val provider: LyricsProvider,
    val raw: String,
    val score: Double? = null
)

/**
 * Small client for the Better Lyrics REST API.
 *
 * All requests send the song parameters that are present. The API answers with JSON:
 * `/getLyrics` returns `{"ttml": "...", "score": n}`, the provider endpoints return
 * `{"lyrics": "...", "provider": "..."}`. Non-JSON bodies and error statuses are mapped
 * to [LyricsApiException] so the caller can decide whether to fall back.
 */
class BetterLyricsApi(
    private val transport: HttpTransport,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val apiKey: () -> String? = { null },
    private val userAgent: String = DEFAULT_USER_AGENT
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    suspend fun fetchTtml(query: Query): ProviderPayload? {
        val response = execute("/getLyrics", query)
        val body = decode(TtmlResponse.serializer(), response)
        val ttml = body.ttml?.takeIf { it.isNotBlank() } ?: return null
        return ProviderPayload(LyricsProvider.TTML, ttml, body.score)
    }

    suspend fun fetchProvider(provider: LyricsProvider, query: Query): ProviderPayload? {
        require(provider != LyricsProvider.TTML) { "TTML uses fetchTtml" }
        val response = execute(provider.path, query)
        val body = decode(ProviderResponse.serializer(), response)
        val lyrics = body.lyrics?.takeIf { it.isNotBlank() } ?: return null
        return ProviderPayload(provider, lyrics)
    }

    private suspend fun execute(path: String, query: Query): HttpResponse {
        val url = buildString {
            append(baseUrl.trimEnd('/'))
            append(path)
            val params = query.toParameters()
            if (params.isNotEmpty()) {
                append('?')
                append(params.entries.joinToString("&") { (key, value) ->
                    "${encode(key)}=${encode(value)}"
                })
            }
        }

        val headers = buildMap {
            put("Accept", "application/json")
            put("User-Agent", userAgent)
            apiKey()?.trim()?.takeIf { it.isNotEmpty() }?.let { put("X-API-Key", it) }
        }

        val response = transport.get(url, headers)
        return when {
            response.code == 200 -> response
            response.code == 401 -> throw LyricsApiException.AuthRequired(
                errorMessage(response, "Better Lyrics needs an API key for uncached lyrics")
            )
            response.code == 403 -> throw LyricsApiException.Forbidden(
                errorMessage(response, "Better Lyrics refused the request")
            )
            response.code == 429 -> throw LyricsApiException.RateLimited(
                errorMessage(response, "Better Lyrics rate limit reached"),
                response.header("Retry-After")?.trim()?.toLongOrNull()
            )
            response.code == 404 -> throw NoLyricsException(
                errorMessage(response, "No lyrics found")
            )
            response.code == 400 || response.code == 422 -> throw LyricsApiException.ServerError(
                errorMessage(response, "Better Lyrics rejected the query"),
                response.code
            )
            response.code >= 500 -> throw LyricsApiException.ServerError(
                errorMessage(response, "Better Lyrics server error (${response.code})"),
                response.code
            )
            else -> throw LyricsApiException.ServerError(
                errorMessage(response, "Unexpected response (${response.code})"),
                response.code
            )
        }
    }

    private fun <T> decode(
        serializer: kotlinx.serialization.KSerializer<T>,
        response: HttpResponse
    ): T {
        val body = response.body
        if (body.isBlank()) throw NoLyricsException("Empty response")
        return try {
            json.decodeFromString(serializer, body)
        } catch (e: Exception) {
            if (body.trimStart().startsWith("<")) {
                // A provider that answers with a raw document instead of JSON.
                throw LyricsApiException.ServerError("Unexpected document response", response.code)
            }
            throw LyricsApiException.ServerError("Invalid JSON response", response.code)
        }
    }

    private fun errorMessage(response: HttpResponse, fallback: String): String {
        val body = runCatching {
            json.decodeFromString(ApiErrorResponse.serializer(), response.body)
        }.getOrNull()
        val detail = body?.let { it.message?.takeIf(String::isNotBlank) ?: it.error }
        return if (detail.isNullOrBlank()) fallback else "$fallback: $detail"
    }

    private fun encode(value: String): String = buildString {
        value.toByteArray(Charsets.UTF_8).forEach { byte ->
            val char = byte.toInt() and 0xFF
            val isSafe = char in 'a'.code..'z'.code || char in 'A'.code..'Z'.code ||
                char in '0'.code..'9'.code || char == '-'.code || char == '_'.code ||
                char == '.'.code || char == '~'.code
            if (isSafe) append(char.toChar()) else {
                append('%')
                append(HEX[char shr 4])
                append(HEX[char and 0x0F])
            }
        }
    }

    /** Song parameters sent to the API. Every value that is known is sent. */
    data class Query(
        val song: String,
        val artist: String?,
        val album: String?,
        val durationSeconds: Int?,
        val isrc: String? = null
    ) {
        fun toParameters(): Map<String, String> = buildMap {
            song.takeIf { it.isNotBlank() }?.let { put("s", it) }
            artist?.takeIf { it.isNotBlank() }?.let { put("a", it) }
            album?.takeIf { it.isNotBlank() }?.let { put("al", it) }
            durationSeconds?.takeIf { it > 0 }?.let { put("d", it.toString()) }
        }

        fun cacheKey(): String = listOf(song, artist.orEmpty(), album.orEmpty(), durationSeconds ?: 0, isrc.orEmpty())
            .joinToString("\u0001")
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.betterlyrics.org"
        const val DEFAULT_USER_AGENT = "Echo-BetterLyrics-Extension/1.0 (Echo music player)"

        private val HEX = "0123456789ABCDEF".toCharArray()
    }
}
