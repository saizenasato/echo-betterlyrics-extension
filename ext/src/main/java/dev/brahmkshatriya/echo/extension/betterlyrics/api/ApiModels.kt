package dev.brahmkshatriya.echo.extension.betterlyrics.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Response of `GET /getLyrics` (TTML provider). */
@Serializable
data class TtmlResponse(
    val ttml: String? = null,
    val score: Double? = null
)

/** Response of a provider endpoint (`/qq/getLyrics`, `/kugou/getLyrics`). */
@Serializable
data class ProviderResponse(
    val lyrics: String? = null,
    val provider: String? = null
)

/** Error body returned by the API. */
@Serializable
data class ApiErrorResponse(
    val error: String? = null,
    val message: String? = null,
    val provider: String? = null,
    @SerialName("retry_after") val retryAfter: Long? = null
)
