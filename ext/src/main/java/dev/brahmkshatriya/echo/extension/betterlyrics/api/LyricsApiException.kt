package dev.brahmkshatriya.echo.extension.betterlyrics.api

/** Error kinds reported by the Better Lyrics API. */
sealed class LyricsApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** 401: the track is not cached and the request has no valid API key. */
    class AuthRequired(message: String) : LyricsApiException(message)

    /** 403: the request was refused. */
    class Forbidden(message: String) : LyricsApiException(message)

    /** 429: rate limited. [retryAfterSeconds] comes from the `Retry-After` header. */
    class RateLimited(message: String, val retryAfterSeconds: Long? = null) :
        LyricsApiException(message)

    /** 5xx or an unexpected status. */
    class ServerError(message: String, val code: Int) : LyricsApiException(message)

    /** Timeout, DNS or connection failure. */
    class Network(message: String, cause: Throwable? = null) : LyricsApiException(message, cause)
}

/** The provider answered, but it has no lyrics for this track. */
class NoLyricsException(message: String) : Exception(message)
