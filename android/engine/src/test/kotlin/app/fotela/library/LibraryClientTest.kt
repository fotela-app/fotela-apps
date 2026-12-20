package app.fotela.library

import app.fotela.server.Server
import app.fotela.server.ServerException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.SearchFilters

/** What the client does when the server or the network is difficult, against a made-up server. */
class LibraryClientTest {
    private val fake = MockWebServer()
    private val refusals = ArrayList<String?>()

    @Before fun start() = fake.start()
    @After fun stop() = fake.close()

    private fun client(http: OkHttpClient = Server.client()) =
        LibraryClient(Server.at("http://127.0.0.1:${fake.port}", "fd1_x", http)) { refusals += it }

    private fun answers(body: String, status: Int = 200) = fake.enqueue(MockResponse(status, body = body))
    private fun made(leftOut: String = "") = answers("""{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":[$leftOut]}""")
    private fun opId(body: String) = checkNotNull(Regex(""""op_id"\s*:\s*"([^"]+)"""").find(body)) { body }.groupValues[1]

    @Test
    fun `a change whose answer is lost is sent again under the same id`() = runBlocking {
        fake.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        made()
        // Without the HTTP library's own second try, which would hide this one.
        val client = client(Server.client().newBuilder().retryOnConnectionFailure(false).build())
        client.change("family", Change.FavoriteSet(listOf("a"), true))
        val (first, second) = List(2) { opId(fake.takeRequest().body!!.utf8()) }
        assertEquals(first, second)
        assertEquals(2, fake.requestCount)
    }

    @Test
    fun `a change the server refuses is not sent again`() {
        answers("""{"error":"no","code":"not_allowed"}""", 403)
        val e = assertThrows(ServerException::class.java) { runBlocking { client().change("family", Change.Trash(listOf("a"))) } }
        assertEquals(403, e.status)
        assertEquals(1, fake.requestCount)
        assertTrue(refusals.isEmpty())
    }

    @Test
    fun `a long list is changed in parts, each under an id of its own, and all that was left out is told`() = runBlocking {
        made(""""a1"""")
        made(""""a1500"""")
        val left = client().change("family", Change.Trash(List(1501) { "a$it" }))
        assertEquals(listOf("a1", "a1500"), left)
        val (first, second) = List(2) { opId(fake.takeRequest().body!!.utf8()) }
        assertNotEquals(first, second)
    }

    @Test
    fun `a month is read page after page until the server has no more`() = runBlocking {
        fun page(ids: String, more: Boolean, next: String) = answers("""{"items":[$ids],"more":$more,"next":$next}""")
        fun item(id: String) = """{"id":"$id","mime":"image/jpeg","version":"1","thumb":true,"live_video":false,"favorite":false}"""
        page(item("a"), true, "\"t1\"")
        page(item("b"), false, "null")
        assertEquals(listOf("a", "b"), client().month("family", "2026-10").map { it.id })
        assertEquals(null, fake.takeRequest().url.queryParameter("after"))
        assertEquals("t1", fake.takeRequest().url.queryParameter("after"))
    }

    @Test
    fun `a refused token is reported once for the request and still fails it`() {
        answers("""{"error":"log in","code":"not_logged_in"}""", 401)
        assertThrows(ServerException::class.java) { runBlocking { client().libraries() } }
        assertEquals(listOf<String?>("not_logged_in"), refusals)
    }

    @Test
    fun `what cannot be asked and what cannot be read both fail as any other read does`() {
        answers("<html>a router's page</html>")
        assertThrows(NotUnderstood::class.java) { runBlocking { client().libraries() } }
        assertThrows(NotUnderstood::class.java) { runBlocking { client().month("family", "October") } }
        assertEquals(1, fake.requestCount)
    }

    @Test
    fun `a search waits longer for its answer than a page does`() = runBlocking {
        val impatient = client(Server.client().newBuilder().readTimeout(200, TimeUnit.MILLISECONDS).build())
        fake.enqueue(
            MockResponse.Builder().body("""{"items":[],"more":false,"searched":3,"waiting":0}""").headersDelay(600, TimeUnit.MILLISECONDS).build(),
        )
        assertEquals(3uL, impatient.search("family", "a red bicycle", SearchFilters(null, null, null, false)).searched)
    }
}
