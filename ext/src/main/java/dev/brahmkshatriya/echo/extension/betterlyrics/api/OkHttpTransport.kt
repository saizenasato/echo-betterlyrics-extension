package dev.brahmkshatriya.echo.extension.betterlyrics.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** OkHttp implementation used by the extension. Echo already provides OkHttp at runtime. */
class OkHttpTransport(
    private val client: OkHttpClient = defaultClient()
) : HttpTransport {

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (key, value) -> builder.header(key, value) }
        val request = builder.build()

        return try {
            client.newCall(request).await().use { response ->
                HttpResponse(
                    code = response.code,
                    body = response.body?.string().orEmpty(),
                    headers = response.headers.toMap()
                )
            }
        } catch (e: IOException) {
            throw LyricsApiException.Network("Network error: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
