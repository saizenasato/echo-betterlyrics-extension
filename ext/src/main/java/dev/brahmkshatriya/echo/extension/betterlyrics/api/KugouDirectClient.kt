package dev.brahmkshatriya.echo.extension.betterlyrics.api

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LrcParser
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder

@Serializable
data class KugouSearchResponse(
    val status: Int = 0,
    val data: KugouSearchResponse.Data = KugouSearchResponse.Data(),
    val error: String = ""
) {
    @Serializable
    data class Data(val total: Int = 0, val info: List<Info> = emptyList())
    @Serializable
    data class Info(
        val hash: String = "",
        val songname: String = "",
        val singername: String? = null,
        @SerialName("album_name") val albumName: String? = null,
        val duration: Int = 0
    )
}

@Serializable
data class KugouHashSearchResponse(
    val status: Int = 0,
    val errmsg: String? = null,
    val errcode: Int? = null,
    val info: String? = null,
    val candidates: List<Candidate> = emptyList()
) {
    @Serializable
    data class Candidate(
        val id: String = "",
        val accesskey: String = "",
        val singer: String? = null,
        val song: String? = null,
        val duration: Long = 0,
        val score: Int = 0
    )
}

@Serializable
data class KugouSearchCandidateDownloadResponse(
    val status: Int = 0,
    val info: String? = null,
    val charset: String? = null,
    val content: String = "",
    val fmt: String? = null,
    @SerialName("error_code") val errorCode: Int? = null
)

/**
 * Fetches Kugou lyrics directly from Kugou's public endpoints, bypassing the Better
 * Lyrics cache. Used only when the Better Lyrics API cannot serve an uncached track
 * (cache miss without an API key).
 */
class KugouDirectClient(
    private val transport: HttpTransport,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
) {

    suspend fun fetch(query: BetterLyricsApi.Query): LyricsDocument? {
        val hits = searchHits(query.song, query.artist)
        if (hits.isEmpty()) return null

        val sortedHits = if (query.durationSeconds != null && query.durationSeconds > 0) {
            hits.sortedBy { kotlin.math.abs(it.duration - query.durationSeconds) }
        } else {
            hits
        }

        for (hit in sortedHits.take(5)) {
            val hash = hit.hash
            if (hash.isBlank()) continue
            val candidates = fetchCandidates(hash)
            if (candidates.isEmpty()) continue
            val best = candidates.maxByOrNull { it.score } ?: candidates.first()
            val lrc = downloadLrc(best.id, best.accesskey) ?: continue
            if (lrc.isBlank()) continue
            val document = runCatching { LrcParser.parse(lrc, query.durationSeconds?.toLong()?.times(1000)) }.getOrNull()
            if (document != null && document.lines.any { it.text.isNotBlank() }) return document
        }
        return null
    }

    private suspend fun searchHits(song: String, artist: String?): List<KugouSearchResponse.Info> {
        val q = buildString {
            append(song.trim())
            if (!artist.isNullOrBlank()) append(' ').append(artist.trim())
        }.trim()
        if (q.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(q, "UTF-8")
        val url = "$SEARCH_BASE_URL$encoded"
        return try {
            val response = transport.get(url, mapOf("User-Agent" to USER_AGENT))
            if (response.code != 200) return emptyList()
            json.decodeFromString(KugouSearchResponse.serializer(), response.body).data.info
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun fetchCandidates(hash: String): List<KugouHashSearchResponse.Candidate> {
        val url = "$LOAD_BASE_URL$hash"
        return try {
            val response = transport.get(url, mapOf("User-Agent" to USER_AGENT))
            if (response.code != 200) return emptyList()
            json.decodeFromString(KugouHashSearchResponse.serializer(), response.body).candidates
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun downloadLrc(id: String, accessKey: String): String? {
        val url = "https://krcs.kugou.com/download?ver=1&man=yes&client=pc&fmt=lrc&id=$id&accesskey=$accessKey"
        return try {
            val response = transport.get(url, mapOf("User-Agent" to USER_AGENT))
            if (response.code != 200) return null
            val download = json.decodeFromString(KugouSearchCandidateDownloadResponse.serializer(), response.body)
            if (download.status != 200 || download.content.isBlank()) return null
            val bytes = java.util.Base64.getDecoder().decode(download.content.trim())
            String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val SEARCH_BASE_URL =
            "https://mobileservice.kugou.com/api/v3/search/song?version=9108&plat=0&pagesize=8&showtype=0&keyword="
        private const val LOAD_BASE_URL =
            "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&hash="
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
