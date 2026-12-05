package com.nuvio.app.features.player

import android.app.Application
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackUserAgentFallbackTest {
    private val browser = PlayerPlaybackNetworking.DEFAULT_USER_AGENT
    private val fallback = PlaybackUserAgentFallbackInterceptor.FALLBACK_USER_AGENT

    @Test
    fun retries403And428OnceAndRemembersOnlySuccessfulOrigins() {
        val seen = mutableListOf<String?>()
        val client = OkHttpClient.Builder()
            .addInterceptor(PlaybackUserAgentFallbackInterceptor())
            .addInterceptor { chain ->
                val request = chain.request()
                seen += request.header("User-Agent")
                val code = when {
                    request.url.host == "failure.example" -> 403
                    request.header("User-Agent") == fallback -> 206
                    request.url.host == "second.example" -> 428
                    else -> 403
                }
                response(request, code)
            }.build()
        repeat(2) {
            assertEquals(206, execute(client, "https://first.example/video"))
            assertEquals(206, execute(client, "https://second.example/video"))
            assertEquals(403, execute(client, "https://failure.example/video"))
        }
        assertEquals(
            listOf<String?>(browser, fallback, browser, fallback, browser, fallback,
                fallback, fallback, browser, fallback),
            seen,
        )
    }

    @Test
    fun rememberedOriginsAreBoundedAndRejectedFallbackIsEvicted() {
        val seen = mutableListOf<String?>()
        var rejectFallback = false
        val client = OkHttpClient.Builder()
            .addInterceptor(PlaybackUserAgentFallbackInterceptor(maxRememberedOrigins = 1))
            .addInterceptor { chain ->
                val request = chain.request()
                val userAgent = request.header("User-Agent")
                seen += userAgent
                response(request, if ((userAgent == fallback) != rejectFallback) 200 else 403)
            }.build()
        assertEquals(200, execute(client, "https://a.example/video"))
        assertEquals(200, execute(client, "https://b.example/video"))
        assertEquals(200, execute(client, "https://a.example/video"))
        rejectFallback = true
        assertEquals(200, execute(client, "https://a.example/video"))
        assertEquals(200, execute(client, "https://a.example/video"))
        assertEquals(
            listOf<String?>(browser, fallback, browser, fallback, browser, fallback, fallback, browser, browser),
            seen,
        )
    }

    @Test
    fun doesNotRetryOtherStatusesOrExplicitNonBrowserAgent() {
        val seen = mutableListOf<String?>()
        val client = OkHttpClient.Builder()
            .addInterceptor(PlaybackUserAgentFallbackInterceptor())
            .addInterceptor { chain ->
                val request = chain.request()
                seen += request.header("User-Agent")
                response(request, if (request.url.encodedPath == "/missing") 404 else 403)
            }.build()
        assertEquals(404, execute(client, "https://a.example/missing"))
        assertEquals(403, execute(client, "https://a.example/video", "CustomPlayer/1"))
        assertEquals(listOf<String?>(browser, "CustomPlayer/1"), seen)
    }

    @Test
    fun redirectRetryNeverReattachesAuthorizationToDifferentOrigin() {
        MockWebServer().use { origin ->
            MockWebServer().use { destination ->
                repeat(2) {
                    origin.enqueue(MockResponse().setResponseCode(302)
                        .addHeader("Location", destination.url("/video").toString()))
                }
                destination.enqueue(MockResponse().setResponseCode(428))
                destination.enqueue(MockResponse().setResponseCode(206))
                val client = OkHttpClient.Builder()
                    .addInterceptor(PlaybackUserAgentFallbackInterceptor())
                    .build()
                val request = Request.Builder().url(origin.url("/resolve"))
                    .header("User-Agent", browser)
                    .header("Authorization", "Bearer synthetic-test")
                    .header("Range", "bytes=0-99")
                    .build()
                client.newCall(request).execute().use { assertEquals(206, it.code) }
                for (agent in listOf(browser, fallback)) {
                    val original = origin.takeRequest()
                    val redirected = destination.takeRequest()
                    assertEquals("Bearer synthetic-test", original.getHeader("Authorization"))
                    assertNull(redirected.getHeader("Authorization"))
                    assertEquals(agent, redirected.getHeader("User-Agent"))
                    assertEquals("bytes=0-99", redirected.getHeader("Range"))
                }
            }
        }
    }

    private fun execute(client: OkHttpClient, url: String, userAgent: String = browser): Int =
        client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build())
            .execute().use { it.code }

    private fun response(request: Request, code: Int): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("Test")
        .body("".toResponseBody())
        .build()
}
