package dev.brahmkshatriya.echo.extension.betterlyrics.api

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LrcParser
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LyricsParseException
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.TtmlParser
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder

@Serializable
data class UnisonResponse(
    val success: Boolean = false,
    val code: String? = null,
    val error: String? = null,
    val hint: String? = null,
    val data: UnisonData? = null
)

@Serializable
data class UnisonData(
    val id: Long? = null,
    @SerialName("videoId") val videoId: String? = null,
    val song: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val isrc: String? = null,
    val lyrics: String = "",
    val format: String = "",
    val syncType: String? = null,
    val language: String? = null,
    val submitter: UnisonSubmitter? = null
)

@Serializable
data class UnisonSubmitter(
    val keyId: String? = null,
    val displayName: String? = null
)

/**
 * Fetches lyrics from Unison (https://unison.betterlyrics.org), a community database
 * that needs no API key. Used as a last-resort source for tracks that are not cached by
 * the Better Lyrics API.
 */
class UnisonClient(
    private val transport: HttpTransport,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
) {

    suspend fun fetch(query: BetterLyricsApi.Query, trackDurationMs: Long?): LyricsDocument? {
        val params = buildMap {
            // Send every field we have: Unison can match by ISRC and fall back to
            // song + artist when the ISRC is unknown or does not match.
            query.isrc?.trim()?.takeIf { it.isNotEmpty() }?.let { put("isrc", it) }
            query.song.trim().takeIf { it.isNotEmpty() }?.let { put("song", it) }
            query.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { put("artist", it) }
            query.album?.trim()?.takeIf { it.isNotEmpty() }?.let { put("album", it) }
            query.durationSeconds?.takeIf { it > 0 }?.let { put("duration", it.toString()) }
        }
        if (!params.containsKey("song") && !params.containsKey("isrc")) return null

        val durationMs = trackDurationMs
            ?: query.durationSeconds?.toLong()?.times(1000)?.takeIf { it > 0 }

        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            attempt++
            val url = buildString {
                append(baseUrl.trimEnd('/'))
                append("/lyrics?")
                append(params.entries.joinToString("&") { (key, value) ->
                    "${encode(key)}=${encode(value)}"
                })
            }
            val response = try {
                transport.get(url, mapOf("User-Agent" to USER_AGENT, "Accept" to "application/json"))
            } catch (e: Exception) {
                return null
            }
            if (response.code == 503) {
                // LOOKUP_PENDING or BiniLink matching; retry after a short delay.
                delay(RETRY_DELAY_MS * attempt)
                continue
            }
            if (response.code != 200) return null

            val envelope = try {
                json.decodeFromString(UnisonResponse.serializer(), response.body)
            } catch (e: Exception) {
                return null
            }
            if (!envelope.success) {
                if (envelope.code == "LOOKUP_PENDING") {
                    delay(RETRY_DELAY_MS * attempt)
                    continue
                }
                return null
            }
            val data = envelope.data ?: return null
            val content = data.lyrics.trim()
            if (content.isBlank()) return null

            val format = data.format.lowercase()
            val document = when (format) {
                "ttml" -> runCatching { TtmlParser.parse(content) }.getOrNull()
                "lrc" -> runCatching { LrcParser.parse(content, durationMs) }.getOrNull()
                else -> runCatching { TtmlParser.parse(content) }.getOrNull()
                    ?: runCatching { LrcParser.parse(content, durationMs) }.getOrNull()
            }
            if (document != null && document.lines.any { it.text.isNotBlank() }) return document
            // Last try: attempt the other parser in case the declared format was wrong.
            val fallback = if (format == "ttml") {
                runCatching { LrcParser.parse(content, durationMs) }.getOrNull()
            } else {
                runCatching { TtmlParser.parse(content) }.getOrNull()
            }
            if (fallback != null && fallback.lines.any { it.text.isNotBlank() }) return fallback
            return null
        }
        return null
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

    companion object {
        const val DEFAULT_BASE_URL = "https://unison.betterlyrics.org"
        private const val USER_AGENT = "Echo-BetterLyrics-Extension/1.0 (Echo music player)"
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 1000L
        private val HEX = "0123456789ABCDEF".toCharArray()
    }
}
