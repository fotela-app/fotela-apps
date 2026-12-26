package app.fotela.library

import app.fotela.server.Server
import app.fotela.server.ServerException
import java.io.IOException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import uniffi.fotela_app_core.AccountChange
import uniffi.fotela_app_core.CurrentPasswordFailure
import uniffi.fotela_app_core.InvitationRequest
import uniffi.fotela_app_core.SharingGroup
import uniffi.fotela_app_core.SharingGroupMember

class PeopleRoutesTest {
    private val fake = MockWebServer()

    @Before fun start() = fake.start()
    @After fun stop() = fake.close()

    private val client by lazy {
        // Without the HTTP library's own second try, which would hide one of ours.
        LibraryClient(Server.at("http://127.0.0.1:${fake.port}", "fd1_x", Server.client().newBuilder().retryOnConnectionFailure(false).build()))
    }

    private fun answers(body: String, status: Int = 200) = fake.enqueue(MockResponse(status, body = body))

    @Test
    fun `an invitation whose answer is lost is not asked for a second time`() {
        fake.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        val request = InvitationRequest("Ada", "member", emptyList(), emptyList(), true, null, null)
        assertThrows(IOException::class.java) { runBlocking { client.invite(request) } }
        assertEquals(1, fake.requestCount)
    }

    @Test
    fun `an administrator's own password goes only where it is given`() = runBlocking {
        val account = """{"account":{"account_id":"a1","login":"ada","name":"Ada","role":"administrator","created":"2026-12-21T10:00:00Z"}}"""
        val invitation = """{"invitation":{"link_id":"l1","name":"Ada","role":"administrator","state":"live","created":"2026-12-21T10:00:00Z","ends":"2026-12-28T10:00:00Z","groups":[],"grants":[],"own_library":true},"token":"fi1_x"}"""
        val reset = """{"token":"fr1_x","ends":"2026-12-22T10:00:00Z"}"""
        val request = InvitationRequest("Ada", "administrator", emptyList(), emptyList(), true, null, null)
        for (current in listOf(null, "mine")) {
            for (body in listOf(account, reset, invitation)) answers(body)
            client.changeAccount("a1", AccountChange.Role("administrator"), current)
            client.makeResetLink("a1", current)
            client.invite(request, current)
            val sent = List(3) { fake.takeRequest().body!!.utf8() }
            assertEquals(listOf(current != null, current != null, current != null), sent.map { "\"current\":\"mine\"" in it })
            assertEquals(current == null, sent[1] == "{}")
        }
    }

    @Test
    fun `what a refusal says of the administrator's own password is told apart`() {
        fun no(status: Int, code: String?, wait: Long? = null) = ServerException(status, code, null, wait).currentPassword()
        assertEquals(CurrentPasswordFailure.CurrentNeeded, no(400, "current_needed"))
        assertEquals(CurrentPasswordFailure.CurrentWrong, no(403, "wrong_current"))
        assertEquals(CurrentPasswordFailure.Wait(20), no(429, "too_many_attempts", 20))
        for (other in listOf(no(403, "not_allowed"), no(400, "bad_request"), IOException("no answer").currentPassword())) assertNull(other)
    }

    @Test
    fun `a group is sent only what is different, and nothing when nothing is`() = runBlocking {
        val group = SharingGroup("g1", "Choir", listOf(SharingGroupMember("a1", "Ada")))
        client.changeGroup(group, "Choir", listOf("a1"))
        assertEquals(0, fake.requestCount)
        answers("""{"group":{"group_id":"g1","name":"Singers","members":[]}}""")
        client.changeGroup(group, "Singers", listOf("a1"))
        assertEquals("""{"name":"Singers"}""", fake.takeRequest().body!!.utf8())
    }

    @Test
    fun `an album without a link has none, and any other refusal is a failure`() {
        answers("""{"error":"no link","code":"not_found"}""", 404)
        assertNull(runBlocking { client.collectLink("al1") })
        answers("""{"error":"no"}""", 403)
        assertEquals(403, assertThrows(ServerException::class.java) { runBlocking { client.collectLink("al1") } }.status)
    }

    @Test
    fun `more waiting photos than the server takes at once are let in in parts`() = runBlocking {
        answers("""{"assets":["a1"]}""")
        answers("""{"assets":["a1001"]}""")
        assertEquals(listOf("a1", "a1001"), client.letIn("al1", List(1001) { "a${it + 1}" }))
        assertEquals(2, fake.requestCount)
    }
}
