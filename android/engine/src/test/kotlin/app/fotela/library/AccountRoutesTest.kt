package app.fotela.library

import app.fotela.server.Server
import app.fotela.server.ServerException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class AccountRoutesTest {
    private val fake = MockWebServer()
    private val refused = ArrayList<String?>()

    @Before fun start() = fake.start()
    @After fun stop() = fake.close()

    private val client by lazy { LibraryClient(Server.at("http://127.0.0.1:${fake.port}", "fd1_x")) { refused += it } }

    private fun answers(body: String, status: Int = 200) = fake.enqueue(MockResponse(status, body = body))

    @Test
    fun `a browser is signed in with the number and refused without one`() = runBlocking {
        answers("{}")
        answers("{}")
        client.answerSignIn("si1_abc", 64u)
        client.answerSignIn("si1_abc", null)
        assertEquals("""{"answer":"yes","code":"si1_abc","number":64}""", sorted(fake.takeRequest().body!!.utf8()))
        assertEquals("""{"answer":"no","code":"si1_abc"}""", sorted(fake.takeRequest().body!!.utf8()))
    }

    @Test
    fun `a device is logged out by its own address, and a refused token is told to the app`() {
        answers("""{"error":"log in","code":"log_in"}""", 401)
        assertThrows(ServerException::class.java) { runBlocking { client.removeDevice("d1") } }
        val request = fake.takeRequest()
        assertEquals("DELETE /api/v1/devices/d1", "${request.method} ${request.url.encodedPath}")
        assertEquals(listOf<String?>("log_in"), refused)
    }

    @Test
    fun `a new password is sent alone, or with the current one`() = runBlocking {
        repeat(2) { answers("", 204) }
        client.setNewPassword("a new password")
        client.setNewPassword("a new password", "the old one")
        assertEquals("""{"new":"a new password"}""", sorted(fake.takeRequest().body!!.utf8()))
        assertEquals("""{"current":"the old one","new":"a new password"}""", sorted(fake.takeRequest().body!!.utf8()))
    }

    @Test
    fun `a password the core refuses is not sent`() {
        assertThrows(NotUnderstood::class.java) { runBlocking { client.setNewPassword("short") } }
        assertEquals(0, fake.requestCount)
    }

    private fun sorted(json: String) = json.trim('{', '}').split(',').sorted().joinToString(",", "{", "}")
}
