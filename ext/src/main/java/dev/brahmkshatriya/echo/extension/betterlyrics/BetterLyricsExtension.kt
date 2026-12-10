package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.common.clients.LyricsSearchClient
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.SettingList
import dev.brahmkshatriya.echo.common.settings.SettingTextInput
import dev.brahmkshatriya.echo.common.settings.Settings
import dev.brahmkshatriya.echo.extension.betterlyrics.api.BetterLyricsApi
import dev.brahmkshatriya.echo.extension.betterlyrics.api.KugouDirectClient
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LrclibClient
import dev.brahmkshatriya.echo.extension.betterlyrics.api.UnisonClient
import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsApiException
import dev.brahmkshatriya.echo.extension.betterlyrics.api.OkHttpTransport
import dev.brahmkshatriya.echo.extension.betterlyrics.echo.LyricsMapper
import dev.brahmkshatriya.echo.extension.betterlyrics.match.TrackMatcher
import dev.brahmkshatriya.echo.extension.betterlyrics.res.LyricsResolver
import dev.brahmkshatriya.echo.extension.betterlyrics.res.ProviderMode
import java.security.MessageDigest

/**
 * Echo lyrics extension backed by https://api.betterlyrics.org.
 *
 * The extension returns one lyrics candidate for the current track. When the candidate
 * is loaded, providers are tried in the configured order and the first usable answer is
 * converted into a timed lyric. Echo's lyrics screen then follows playback, highlights
 * the current line and seeks when a line is tapped.
 */
class BetterLyricsExtension : LyricsSearchClient {

    private var settings: Settings? = null

    private val apiKey: () -> String? = { settings?.getString(KEY_API_KEY) }

    private val api by lazy {
        BetterLyricsApi(
            transport = OkHttpTransport(),
            apiKey = apiKey
        )
    }

    private val kugouDirect by lazy { KugouDirectClient(transport = OkHttpTransport()) }

    private val unison by lazy { UnisonClient(transport = OkHttpTransport()) }

    private val lrclib by lazy { LrclibClient(transport = OkHttpTransport()) }

    private val resolver by lazy {
        LyricsResolver(
            api,
            apiKey = apiKey,
            kugouDirect = kugouDirect,
            unison = unison,
            lrclib = lrclib
        )
    }

    override suspend fun getSettingItems(): List<Setting> = listOf(
        SettingList(
            title = "Lyrics provider",
            key = KEY_PROVIDER,
            summary = "Order used when a track is requested. Automatic falls back to the next " +
                "provider only when a provider has no usable lyrics.",
            entryTitles = ProviderMode.entryTitles,
            entryValues = ProviderMode.entryValues,
            defaultEntryIndex = 0
        ),
        SettingTextInput(
            title = "API key",
            key = KEY_API_KEY,
            summary = "Optional. Sent as the X-API-Key header. Cached tracks work without a key.",
            defaultValue = null
        )
    )

    override fun setSettings(settings: Settings) {
        this.settings = settings
    }

    override suspend fun searchTrackLyrics(clientId: String, track: Track): Feed<Lyrics> {
        val query = TrackMatcher.query(track)
        return listOf(candidate(track.title, query, providerMode())).toFeed(Feed.Buttons.EMPTY)
    }

    override suspend fun searchLyrics(query: String): Feed<Lyrics> {
        val (song, artist) = TrackMatcher.splitQuery(query)
        val request = BetterLyricsApi.Query(
            song = song,
            artist = artist,
            album = null,
            durationSeconds = null
        )
        return listOf(candidate(song, request, providerMode())).toFeed(Feed.Buttons.EMPTY)
    }

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics {
        val query = BetterLyricsApi.Query(
            song = lyrics.extras[EXTRA_SONG] ?: lyrics.title,
            artist = lyrics.extras[EXTRA_ARTIST],
            album = lyrics.extras[EXTRA_ALBUM],
            durationSeconds = lyrics.extras[EXTRA_DURATION]?.toIntOrNull(),
            isrc = lyrics.extras[EXTRA_ISRC]
        )
        val mode = ProviderMode.fromKey(lyrics.extras[EXTRA_MODE]) ?: providerMode()

        val resolved = try {
            resolver.resolve(query, mode)
        } catch (e: LyricsApiException.AuthRequired) {
            throw IllegalStateException(
                "Better Lyrics has no cached lyrics for this track and needs an API key. " +
                    "Add a key in the extension settings. ${e.message}",
                e
            )
        } catch (e: LyricsApiException.RateLimited) {
            val retry = e.retryAfterSeconds?.let { " Retry after $it seconds." }.orEmpty()
            throw IllegalStateException("${e.message}.$retry", e)
        }

        val mapped = LyricsMapper.toEcho(resolved.document, resolved.provider, resolved.score)
        val subtitle = buildString {
            append("Better Lyrics • ")
            append(resolved.provider.label)
            resolved.score?.let { append(" • %.2f".format(it)) }
        }

        return lyrics.copy(
            subtitle = subtitle,
            lyrics = mapped.lyric,
            extras = lyrics.extras + mapped.extras
        )
    }

    private fun candidate(
        title: String,
        query: BetterLyricsApi.Query,
        mode: ProviderMode
    ): Lyrics {
        val extras = buildMap {
            put(EXTRA_SONG, query.song)
            query.artist?.let { put(EXTRA_ARTIST, it) }
            query.album?.let { put(EXTRA_ALBUM, it) }
            query.durationSeconds?.let { put(EXTRA_DURATION, it.toString()) }
            query.isrc?.let { put(EXTRA_ISRC, it) }
            put(EXTRA_MODE, mode.key)
        }
        return Lyrics(
            id = "betterlyrics-" + digest(mode.key + "|" + query.cacheKey()),
            title = title,
            subtitle = "Better Lyrics • ${mode.label}",
            lyrics = null,
            extras = extras
        )
    }

    private fun providerMode(): ProviderMode =
        ProviderMode.fromKey(settings?.getString(KEY_PROVIDER)) ?: ProviderMode.AUTO

    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val KEY_PROVIDER = "provider"
        const val KEY_API_KEY = "api_key"

        const val EXTRA_SONG = "query.s"
        const val EXTRA_ARTIST = "query.a"
        const val EXTRA_ALBUM = "query.al"
        const val EXTRA_DURATION = "query.d"
        const val EXTRA_ISRC = "query.isrc"
        const val EXTRA_MODE = "query.mode"
    }
}
