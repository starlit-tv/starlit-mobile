package com.nuvio.app.features.player

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Retry a rejected browser user agent once, while letting OkHttp handle redirects
 * (including stripping Authorization on an origin change).
 */
internal class PlaybackUserAgentFallbackInterceptor(
    private val maxRememberedOrigins: Int = 128,
) : Interceptor {
    private data class Origin(val scheme: String, val host: String, val port: Int)

    // Access-ordered and bounded: add-ons may expose arbitrarily many stream hosts.
    private val remembered = LinkedHashMap<Origin, Unit>(16, 0.75f, true)

    init {
        require(maxRememberedOrigins > 0)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method !in setOf("GET", "HEAD") ||
            request.header("User-Agent")?.startsWith("Mozilla/", ignoreCase = true) != true
        ) return chain.proceed(request)

        val origin = request.url.origin()
        if (isRemembered(origin)) {
            val response = chain.proceed(request.withFallbackUserAgent())
            if (!response.rejectsUserAgent()) return response
            forget(origin)
            response.close()
            return chain.proceed(request)
        }

        val response = chain.proceed(request)
        if (!response.rejectsUserAgent()) return response

        val rejectedOrigin = response.request.url.origin()
        response.close()
        val retry = chain.proceed(request.withFallbackUserAgent())
        if (retry.isSuccessful && retry.request.url.origin() == rejectedOrigin) {
            remember(rejectedOrigin)
        }
        return retry
    }

    private fun isRemembered(origin: Origin): Boolean = synchronized(remembered) {
        remembered[origin] != null
    }

    private fun remember(origin: Origin) {
        if (origin.host in setOf("127.0.0.1", "localhost", "::1")) return
        synchronized(remembered) {
            remembered[origin] = Unit
            while (remembered.size > maxRememberedOrigins) {
                remembered.remove(remembered.keys.first())
            }
        }
    }

    private fun forget(origin: Origin) {
        synchronized(remembered) { remembered.remove(origin) }
    }

    private fun HttpUrl.origin() = Origin(scheme, host, port)
    private fun Response.rejectsUserAgent() = code == 403 || code == 428
    private fun Request.withFallbackUserAgent() =
        newBuilder().header("User-Agent", FALLBACK_USER_AGENT).build()

    companion object {
        internal const val FALLBACK_USER_AGENT = "StarlitPlayer/1.0"
    }
}
