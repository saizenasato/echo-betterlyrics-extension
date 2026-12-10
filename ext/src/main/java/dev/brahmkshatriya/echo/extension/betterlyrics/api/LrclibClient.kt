package dev.brahmkshatriya.echo.extension.betterlyrics.api

import dev.brahmkshatriya.echo.extension.betterlyrics.match.TrackMatcher
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LrcParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

@Serializable
data class LrclibTrack(
    val id: Long = 0,
    val trackName: String = "",
    val artistName: String = "",
    val albumName: String = "",
    val duration: Double = 0.0,
    val instrumental: Boolean = false,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null
)

/**
 * Fetches synced lyrics from LRCLIB (https://lrclib.net), a free community database that
 * needs no API key. Used as a fallback when the Better Lyrics API has no cached copy of a
 * track and Unison does not know it either.
 *
 * Only entries with `syncedLyrics` are used, because Echo follows timed lyrics. Candidates
 * are ranked by title, artist and duration closeness so that a live or remix version does
 * not silently win over the studio version.
 */
class LrclibClient(
    private val transport: HttpTransport,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
) {

    suspend fun fetch(query: BetterLyricsApi.Query, trackDurationMs: Long?): LyricsDocument? {
        if (query.song.isBlank()) return null

        val durationSeconds = query.durationSeconds?.takeIf { it > 0 }
            ?: trackDurationMs?.takeIf { it > 0 }?.let { (it / 1000).toInt() }
        val durationMs = trackDurationMs
            ?: durationSeconds?.toLong()?.times(1000)?.takeIf { it > 0 }

        // First a precise search, then a title-only search for badly tagged libraries.
        val candidates = search(query.song, query.artist, query.album).ifEmpty {
            search(query.song, null, null)
        }
        if (candidates.isEmpty()) return null

        val ranked = candidates
            .filter { !it.instrumental && !it.syncedLyrics.isNullOrBlank() }
            .map { it to score(it, query, durationSeconds) }
            .filter { (_, score) -> score >= MIN_SCORE }
            .sortedByDescending { (_, score) -> score }

        for ((track, _) in ranked.take(MAX_CANDIDATES)) {
            val content = track.syncedLyrics?.trim().orEmpty()
            if (content.isBlank()) continue
            val document = runCatching { LrcParser.parse(content, durationMs) }.getOrNull() ?: continue
            if (document.lines.any { it.text.isNotBlank() }) return document
        }
        return null
    }

    private suspend fun search(song: String, artist: String?, album: String?): List<LrclibTrack> {
        val params = buildList {
            add("track_name" to song.trim())
            artist?.trim()?.takeIf { it.isNotEmpty() }?.let { add("artist_name" to it) }
            album?.trim()?.takeIf { it.isNotEmpty() }?.let { add("album_name" to it) }
        }.filter { (_, value) -> value.isNotEmpty() }
        if (params.isEmpty()) return emptyList()

        val url = buildString {
            append(baseUrl.trimEnd('/'))
            append("/api/search?")
            append(params.joinToString("&") { (key, value) -> "$key=${encode(value)}" })
        }
        return try {
            val response = transport.get(
                url,
                mapOf("User-Agent" to USER_AGENT, "Accept" to "application/json")
            )
            if (response.code != 200) return emptyList()
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(LrclibTrack.serializer()), response.body)
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Higher is better. Title and artist carry most of the weight. */
    private fun score(track: LrclibTrack, query: BetterLyricsApi.Query, durationSeconds: Int?): Double {
        var score = 0.0
        val title = TrackMatcher.normalize(track.trackName)
        val wantedTitle = TrackMatcher.normalize(query.song)
        score += when {
            title.isBlank() || wantedTitle.isBlank() -> 0.0
            title == wantedTitle -> 0.5
            title.contains(wantedTitle) || wantedTitle.contains(title) -> 0.3
            else -> 0.0
        }

        val artist = TrackMatcher.normalize(track.artistName)
        val wantedArtist = TrackMatcher.normalize(query.artist.orEmpty())
        score += when {
            wantedArtist.isBlank() -> 0.1
            artist.isBlank() -> 0.0
            artist == wantedArtist || artist.contains(wantedArtist) || wantedArtist.contains(artist) -> 0.3
            else -> 0.0
        }

        val duration = durationSeconds
        score += when {
            duration == null || track.duration <= 0 -> 0.15
            else -> when (val delta = abs(track.duration - duration)) {
                0.0 -> 0.3
                in 0.0..2.0 -> 0.25
                in 2.0..5.0 -> 0.15
                in 5.0..10.0 -> 0.05
                else -> if (delta <= 20.0) 0.0 else -0.2
            }
        }
        return score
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
        const val DEFAULT_BASE_URL = "https://lrclib.net"
        private const val USER_AGENT = "Echo-BetterLyrics-Extension/1.0 (Echo music player)"
        private const val MIN_SCORE = 0.5
        private const val MAX_CANDIDATES = 5
        private val HEX = "0123456789ABCDEF".toCharArray()
    }
}
