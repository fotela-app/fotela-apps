package app.fotela.server

import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    /** An answer that says on which thread it was closed. */
    private fun answer(closed: CompletableFuture<Thread>, status: Int = 200) = Response.Builder()
        .request(Request.Builder().url("http://127.0.0.1/").build()).protocol(Protocol.HTTP_1_1).code(status).message("")
        .body(object : ForwardingSource(Buffer().writeUtf8("{}")) {
            override fun close() {
                closed.complete(Thread.currentThread())
            }
        }.buffer().asResponseBody())
        .build()

    @Test
    fun `an answer that comes as the question is given up is closed, and not on the thread that asked`() {
        val main = Executors.newSingleThreadExecutor()
        val closed = CompletableFuture<Thread>()
        val asked = CompletableFuture<Callback>()
        val real = OkHttpClient().newCall(Request.Builder().url("http://127.0.0.1/").build())
        val call = object : Call by real {
            override fun enqueue(responseCallback: Callback) {
                asked.complete(responseCallback)
            }
        }
        try {
            val asking = CoroutineScope(main.asCoroutineDispatcher()).launch { call.await() }
            val callback = asked.get(5, TimeUnit.SECONDS)
            val mainThread = main.submit(Callable {
                // Both before the one who asked goes on.
                callback.onResponse(call, answer(closed))
                asking.cancel()
                Thread.currentThread()
            }).get()
            assertNotEquals(mainThread, closed.get(5, TimeUnit.SECONDS))
        } finally {
            main.shutdownNow()
        }
    }
}
