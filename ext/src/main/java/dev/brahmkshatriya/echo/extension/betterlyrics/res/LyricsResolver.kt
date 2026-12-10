package dev.brahmkshatriya.echo.extension.betterlyrics.res

import dev.brahmkshatriya.echo.extension.betterlyrics.api.BetterLyricsApi
import dev.brahmkshatriya.echo.extension.betterlyrics.api.KugouDirectClient
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsApiException
import dev.brahmkshatriya.echo.extension.betterlyrics.api.UnisonClient
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsProvider
import dev.brahmkshatriya.echo.extension.betterlyrics.api.NoLyricsException
import dev.brahmkshatriya.echo.extension.betterlyrics.match.TrackMatcher
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LrcParser
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.LyricsParseException
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.QrcParser
import dev.brahmkshatriya.echo.extension.betterlyrics.parse.TtmlParser

/**
 * Resolves lyrics for one query, using the configured provider order.
 *
 * Fallback rules:
 * - a provider that has no lyrics (404, empty payload) or returns something unparseable
 *   falls through to the next provider;
 * - authentication, permission, rate limit and server errors stop the chain, because
 *   the next provider would hit the same wall. This respects API limits instead of
 *   retrying blindly.
 */
class LyricsResolver(
    private val api: BetterLyricsApi,
    private val apiKey: () -> String? = { null },
    private val kugouDirect: KugouDirectClient? = null,
    private val unison: UnisonClient? = null,
    private val cache: LyricsCache = LyricsCache(DEFAULT_CACHE_ENTRIES)
) {

    data class Resolved(
        val document: LyricsDocument,
        val provider: LyricsProvider,
        val score: Double?
    )

    suspend fun resolve(
        query: BetterLyricsApi.Query,
        mode: ProviderMode,
        trackDurationMs: Long? = null
    ): Resolved {
        val cacheKey = "${mode.key}|${query.cacheKey()}"
        cache.get(cacheKey)?.let { return it }

        val providers = mode.providers
        var lastFailure: Exception? = null

        for (provider in providers) {
            try {
                val resolved = fetch(provider, query, trackDurationMs)
                cache.put(cacheKey, resolved)
                return resolved
            } catch (e: NoLyricsException) {
                lastFailure = e
                continue
            } catch (e: LyricsParseException) {
                // The provider answered with a format this extension cannot use.
                lastFailure = e
                continue
            } catch (e: LyricsApiException.AuthRequired) {
                // Without a configured key, Better Lyrics cannot serve uncached tracks,
                // so try the next provider instead of failing the whole request.
                // With a key configured, an auth error means the key is invalid: respect
                // it and stop the chain instead of hammering the API.
                if (apiKey().isNullOrBlank()) {
                    lastFailure = e
                    continue
                }
                throw e
            } catch (e: LyricsApiException) {
                throw e
            }
        }

        // Last resort for uncached tracks without a key: try the community Unison database,
        // then fetch Kugou lyrics directly.
        val unisonClient = unison
        if (unisonClient != null) {
            val direct = runCatching { unisonClient.fetch(query, trackDurationMs) }.getOrNull()
            if (direct != null && direct.lines.any { it.text.isNotBlank() }) {
                val resolved = Resolved(direct, LyricsProvider.UNISON, null)
                cache.put(cacheKey, resolved)
                return resolved
            }
        }

        val directClient = kugouDirect
        if (directClient != null && apiKey().isNullOrBlank()) {
            val direct = runCatching { directClient.fetch(query) }.getOrNull()
            if (direct != null && direct.lines.any { it.text.isNotBlank() }) {
                val resolved = Resolved(direct, LyricsProvider.KUGOU, null)
                cache.put(cacheKey, resolved)
                return resolved
            }
        }

        val message = when {
            lastFailure is LyricsApiException.AuthRequired && apiKey().isNullOrBlank() ->
                "No lyrics found for this track: Better Lyrics has no cached copy (an API key is needed for uncached tracks), and Unison and Kugou had no match either."
            else -> lastFailure?.message?.takeIf { it.isNotBlank() }
                ?: "Better Lyrics has no lyrics for this track"
        }
        throw NoLyricsException(message)
    }

    private suspend fun fetch(
        provider: LyricsProvider,
        query: BetterLyricsApi.Query,
        trackDurationMs: Long?
    ): Resolved {
        val payload = when (provider) {
            LyricsProvider.TTML -> api.fetchTtml(query)
            else -> api.fetchProvider(provider, query)
        } ?: throw NoLyricsException("${provider.label} has no lyrics for this track")

        if (!TrackMatcher.isConfident(payload.score)) {
            throw NoLyricsException(
                "${provider.label} matched this track with low confidence"
            )
        }

        val document = when (provider) {
            LyricsProvider.TTML -> TtmlParser.parse(payload.raw)
            LyricsProvider.QQ -> QrcParser.parse(payload.raw)
            LyricsProvider.KUGOU -> LrcParser.parse(payload.raw, trackDurationMs)
            LyricsProvider.UNISON -> throw NoLyricsException("Unison is resolved directly")
        }

        if (document.lines.none { it.text.isNotBlank() }) {
            throw NoLyricsException("${provider.label} returned no usable lyrics")
        }

        return Resolved(document, provider, "score".let { payload.score })
    }

    companion object {
        const val DEFAULT_CACHE_ENTRIES = 16
    }
}

/** Small in-memory cache. Echo also caches the loaded [dev.brahmkshatriya.echo.common.models.Lyrics]. */
class LyricsCache(private val maxEntries: Int = 16) {

    private val entries = object : LinkedHashMap<String, LyricsResolver.Resolved>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, LyricsResolver.Resolved>
        ): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String): LyricsResolver.Resolved? = entries[key]

    @Synchronized
    fun put(key: String, value: LyricsCache.Resolved) {
        entries[key] = value
    }
}

/** Small in-memory cache. Echo also caches the loaded [dev.brahmkshatriya.echo.common.models.Lyrics]. */
class LyricsCache(private val maxEntries: Int = 16) {

    private val entries = object : LinkedHashMap<String, LyricsResolver.Resolved>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, LyricsResolver.Resolved>
        ): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String): LyricsCache.Resolved? = entries[key]

    @Synchronized
    fun put(key: String, value: LyricsCache.Resolved) {
        entries[key] = value
    }
}

/** Small in-memory cache. Echo also caches the loaded [dev.brahmkshatriya.echo.common.models.Lyrics]. */
class LyricsCache(private val maxEntries: Int = 16) {

    private val entries = object : LinkedHashMap<String, LyricsResolver.Resolved>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, LyricsResolver.Resolved>
        ): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String): LyricsCache.Resolved? = entries[key]

    @Synchronized
    fun put(key: String, value: LyricsCache.Resolved) {
        entries[key] = value
    }
}
