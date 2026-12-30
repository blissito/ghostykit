package studio.ghosty.kit.agui

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AgUiTransportTest {
    private val transport = AgUiTransport(OkHttpClient())

    @Test fun postsTheInputAndLosesNoEventWithASlowReader() = runBlocking {
        MockWebServer().use { server ->
            val n = 500
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(": ping\n\n" + (0 until n).joinToString("") { "data: {\"type\":\"TEXT_MESSAGE_CONTENT\",\"messageId\":\"a\",\"delta\":\"x\"}\n\n" }))
            var seen = 0; var state = AgUiRunState(); var opened = false
            transport.run(Request.Builder().url(server.url("/agent")).header("Cookie", "s=1"), RunAgentInputs.send("t", "r", "m", "hola")).collect {
                if (seen++ == 0) { assertTrue(it is AgUiStreamItem.Opened); opened = true; delay(150) }
                if (it is AgUiStreamItem.Event) state = AgUiReducer.reduce(state, it.event)
            }
            assertTrue(opened); assertEquals(n, state.text.length)
            val sent = server.takeRequest(); assertEquals("POST", sent.method); assertEquals("s=1", sent.getHeader("Cookie")); assertTrue(sent.body.readUtf8().contains("\"id\":\"m\""))
        }
    }

    @Test fun httpErrorsCarryTheServersWords() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(409).setHeader("Retry-After", "7").setBody("{\"error\":\"run_active\",\"message\":\"Ya hay uno\"}"))
            server.enqueue(MockResponse().setResponseCode(500).setBody("<html>"))
            suspend fun fails(): AgUiHttpException = try { transport.run(Request.Builder().url(server.url("/")), RunAgentInputs.reconnect("t", "r")).toList(); fail(); throw IllegalStateException() } catch (e: AgUiHttpException) { e }
            val busy = fails(); assertEquals(409, busy.status); assertTrue(busy.shouldReconnect); assertEquals("Ya hay uno", busy.said); assertEquals(7L, busy.retryAfterSeconds)
            val down = fails(); assertEquals("HTTP 500", down.message); assertEquals(null, down.said)
        }
    }
}
