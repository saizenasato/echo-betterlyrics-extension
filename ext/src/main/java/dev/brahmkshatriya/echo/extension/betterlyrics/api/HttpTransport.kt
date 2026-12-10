package dev.brahmkshatriya.echo.extension.betterlyrics.api

/** Result of one HTTP GET request, independent of the HTTP library. */
data class HttpResponse(
    val code: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap()
) {
    fun header(name: String): String? = headers.entries
        .firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** Performs HTTP requests. Kept as an interface so tests do not need a network. */
interface HttpTransport {
    suspend fun get(url: String, headers: Map<String, String>): HttpResponse
}
