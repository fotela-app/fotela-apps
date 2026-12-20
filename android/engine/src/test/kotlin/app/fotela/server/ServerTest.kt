package app.fotela.server

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerTest {
    @Test
    fun `a picture's request carries the token, and never goes to another server`() {
        MockWebServer().use { fake ->
            fake.enqueue(MockResponse(200))
            fake.start()
            val server = Server.at("http://127.0.0.1:${fake.port}", "fd1_x")
            server.calls.newCall(Request.Builder().url(server.url("t/abc")).build()).execute().close()
            assertEquals("Bearer fd1_x", fake.takeRequest().headers["Authorization"])

            for (other in listOf("http://127.0.0.2:${fake.port}/t/abc", "https://127.0.0.1:${fake.port}/t/abc", "http://127.0.0.1:1/t/abc")) {
                assertThrows(IllegalArgumentException::class.java) { server.calls.newCall(Request.Builder().url(other).build()) }
            }
            assertEquals(1, fake.requestCount)
        }
    }
}
