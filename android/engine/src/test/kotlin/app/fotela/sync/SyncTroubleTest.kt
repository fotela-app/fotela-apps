package app.fotela.sync

import app.fotela.server.Server
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What goes wrong on the phone, or in the server's place, while the app sends. None of it may end the app. */
class SyncTroubleTest {
    @get:Rule val folder = TemporaryFolder()
    private val web = MockWebServer()

    /** What nothing caught: in the app this ends the process. */
    private val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    private val app = CoroutineScope(Dispatchers.Default + CoroutineExceptionHandler { _, e -> uncaught += e })
    private val phone = Phone()
    private val refused = AtomicInteger()

    /** Who this phone is, as the server says. */
    @Volatile private var session = MockResponse(body = ACCOUNT)
    private val place by lazy { File(folder.root, "log.jsonl") }
    private val log by lazy { EventLog(place) }

    @Before fun start() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path.endsWith("/session") -> session
                    path.endsWith("/has") -> {
                        val hashes = Regex("[0-9a-f]{64}").findAll(request.body!!.utf8()).joinToString(",") { "\"${it.value}\"" }
                        MockResponse(body = """{"missing":[$hashes]}""")
                    }
                    path.endsWith("/uploads") -> MockResponse.Builder().code(201).addHeader("Fotela-Outcome", "imported").build()
                    else -> MockResponse(body = "{}")
                }
            }
        }
        web.start()
    }

    @After fun stop() {
        app.cancel()
        web.close()
        assertEquals(emptyList<Throwable>(), uncaught)
    }

    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val hold = MutableStateFlow<Hold?>(null)

    private fun sync(files: PhoneFiles = phone) = Sync(
        files, changes,
        MutableStateFlow(SyncSettings(SyncChoice("family", Instant.EPOCH, true, setOf("Camera")))),
        MutableStateFlow(Server.at("http://127.0.0.1:${web.port}", "fd1_test")), hold,
        log, Unfinished(File(folder.root, "unfinished")), onRefused = { refused.incrementAndGet() },
        lookAgain = 50.milliseconds, tryAgain = 100.milliseconds,
    ).also { app.launch { it.keepSending { "app" } } }

    private fun Sync.until(what: String, met: (SyncStatus) -> Boolean) = runBlocking {
        try {
            withTimeout(10.seconds) { status.first(met) }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("$what; now: ${status.value}", e)
        }
    }

    @Test
    fun `a phone without room for the record says so, and goes on once there is room`() {
        phone.add("a")
        // Nothing can be added to a folder, as nothing can to a full storage.
        assertTrue(place.mkdir())
        val sync = sync()
        val status = sync.until("the run is broken off") { it.end is End.Broken && it.progress == null }
        assertEquals(1, status.waiting)
        assertTrue(place.delete())
        sync.until("the photo arrives") { it.onServer.size == 1 && it.waiting == 0 }
    }

    @Test
    fun `a phone that does not list its photos just then is asked again`() {
        phone.add("a")
        phone.onList = { if (it in 2..4) throw IOException("no answer from the media store") }
        val sync = sync()
        sync.until("the run is broken off") { it.end is End.Broken }
        sync.until("the photo arrives") { it.onServer.size == 1 }
    }

    @Test
    fun `a router that asks for a password is a server that is away, and fotela's own word ends the login`() {
        session = MockResponse(code = 401, body = "<html>Router</html>")
        val sync = sync()
        sync.until("the server is away") { it.unreachable != null }
        assertEquals(0, refused.get())
        assertNull(log.ledger().needsLogin())
        session = MockResponse(code = 401, body = """{"error":"log in first","code":"log_in"}""")
        sync.until("the login ended") { refused.get() > 0 }
        assertTrue(log.ledger().needsLogin() != null)
    }

    @Test
    fun `a photo the phone does not give out waits, and is known to be no reason to open the app`() {
        phone.add("gone")
        phone.add("fine")
        val sync = sync(object : PhoneFiles by phone {
            override fun open(file: PhoneFile) =
                if (file.asset == "gone") throw java.io.FileNotFoundException("gone") else phone.open(file)
        })
        val status = sync.until("one is left") { it.end == End.Done(1) && it.progress == null && it.onServer.size == 1 && it.waiting == 1 }
        assertEquals(1, status.unreadable)
        assertTrue("nothing to go on with while the app is closed", !status.unsent)
    }

    @Test
    fun `a look at a server that is away needs no room for the record`() {
        assertTrue(place.mkdir())
        session = MockResponse(code = 503, body = "away")
        val sync = sync()
        sync.until("the first look is over") { it.known }
        val before = web.requestCount
        runBlocking { withTimeout(10.seconds) { while (web.requestCount < before + 3) delay(20.milliseconds) } }
        assertTrue(place.delete())
        sync.until("the server is away") { it.unreachable != null }
    }

    @Test
    fun `photos taken while sending is held up are counted, and go when it ends`() {
        phone.add("a")
        val sync = sync()
        sync.until("the first arrives") { it.onServer.size == 1 && it.progress == null && it.waiting == 0 }
        hold.value = Hold.WaitingForWifi
        val settings = SyncSettings(SyncChoice("family", Instant.EPOCH, true, setOf("Camera")))
        for (n in 1..2) {
            phone.add("b$n")
            changes.tryEmit(Unit)
            val status = sync.until("$n wait") { it.progress?.hold != null && it.waiting == n }
            assertEquals(SyncCard.Held(Hold.WaitingForWifi, n), syncCard(status, settings, false, PhotoAccess.All, true))
            assertTrue("to go on with while the app is closed", status.unsent)
        }
        hold.value = null
        sync.until("they arrive") { it.onServer.size == 3 && it.waiting == 0 }
    }

    private companion object {
        const val ACCOUNT = """{"account":{"account_id":"A1","login":"lee","name":"Lee","role":"administrator"}}"""
    }
}
