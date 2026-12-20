package app.fotela.sync

import app.fotela.server.Server
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Answers a real server gives too rarely to wait for. */
class SenderTest {
    @get:Rule val folder = TemporaryFolder()
    private val phone = Phone()
    private val web = MockWebServer()
    private val uploads = ConcurrentLinkedQueue<RecordedRequest>()

    /** What the next upload is answered; "imported" when there is nothing here. */
    private val answers = ConcurrentLinkedQueue<MockResponse>()

    /** What the next question of what is missing is answered; the truth when there is nothing here. */
    private val replies = ConcurrentLinkedQueue<MockResponse>()
    private val begun = ConcurrentLinkedQueue<String>()
    private val log by lazy { EventLog(File(folder.root, "log.jsonl")) }

    @Before fun start() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath.endsWith("/has") -> replies.poll() ?: run {
                    val hashes = Regex("[0-9a-f]{64}").findAll(request.body!!.utf8()).joinToString(",") { "\"${it.value}\"" }
                    MockResponse(body = """{"missing":[$hashes]}""")
                }
                request.method == "HEAD" || request.method == "PATCH" -> {
                    begun += "${request.method} ${request.url.encodedPath.substringAfterLast('/')}"
                    answers.poll() ?: MockResponse.Builder().code(201).addHeader("Fotela-Outcome", "imported").build()
                }
                request.url.encodedPath.endsWith("/uploads") -> {
                    uploads += request
                    if (request.headers["Upload-Complete"] == "?0") {
                        MockResponse.Builder().code(201).addHeader("Location", "/api/v1/uploads/u${uploads.size}").build()
                    } else answers.poll() ?: MockResponse.Builder().code(201)
                        .addHeader("Fotela-Outcome", "imported").addHeader("Fotela-Asset", "A${uploads.size}").build()
                }
                else -> MockResponse(body = "{}")
            }
        }
        web.start()
    }

    @After fun stop() = web.close()

    private fun sender(folders: Set<String> = setOf("Camera"), everything: Boolean = true, hold: MutableStateFlow<Hold?> = MutableStateFlow(null)) =
        Sender(
            phone, Server.at("http://127.0.0.1:${web.port}", "fd1_test"),
            SyncChoice("family", Instant.parse("2026-12-10T00:00:00Z"), everything, folders),
            log, Unfinished(File(folder.root, "unfinished")), hold, askAgain = 20.milliseconds,
        )

    /** Sends every file in the way that can go on after a cut. */
    private fun large(library: String) = Sender(
        phone, Server.at("http://127.0.0.1:${web.port}"), SyncChoice(library, Instant.EPOCH, true, setOf("Camera")),
        log, Unfinished(File(folder.root, "unfinished")), askAgain = 20.milliseconds, resumableFrom = 1,
    )

    private fun run(sender: Sender = sender()) = runBlocking { withTimeout(30.seconds) { sender.run("test") } }

    private fun failed(status: Int, code: String, vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(status).body("""{"error":"no","code":"$code"}""")
            .apply { headers.forEach { (name, value) -> addHeader(name, value) } }.build()

    private val names get() = uploads.map { it.headers["Fotela-Name"] }

    @Test
    fun `only the chosen folders are sent from`() {
        phone.add("camera")
        phone.add("screen", folder = "Screenshots")
        run()
        assertEquals(listOf("camera.jpg"), names)
    }

    @Test
    fun `from now on means only what was taken after sync was set up`() {
        phone.add("before", taken = Instant.parse("2026-12-09T23:59:59Z"))
        phone.add("after", taken = Instant.parse("2026-12-10T00:00:01Z"))
        run(sender(everything = false))
        assertEquals(listOf("after.jpg"), names)
    }

    @Test
    fun `a photo changed on the phone is sent as well`() {
        phone.add("a")
        run()
        phone.add("a", Phone.picture(99), state = "2")
        run()
        assertEquals(2, uploads.size)
    }

    @Test
    fun `a photo taken while a run goes is sent in the same run`() {
        phone.add("first")
        phone.onList = { if (it == 2) phone.add("second") }
        run()
        assertEquals(listOf("first.jpg", "second.jpg"), names)
    }

    @Test
    fun `a photo deleted from the phone before its turn is no failure for the others`() {
        phone.add("gone")
        phone.add("stays")
        val files = object : PhoneFiles by phone {
            override fun open(file: PhoneFile) =
                if (file.asset == "gone") throw java.io.FileNotFoundException("gone") else phone.open(file)
        }
        val sender = Sender(
            files, Server.at("http://127.0.0.1:${web.port}"),
            SyncChoice("family", Instant.EPOCH, true, setOf("Camera")), log, Unfinished(File(folder.root, "u")),
        )
        assertEquals(End.Done(left = 1), run(sender))
        assertEquals(listOf("stays.jpg"), names)
    }

    @Test
    fun `nothing is sent when only copies without their place can be had`() {
        phone.add("a")
        phone.withoutPlaces = true
        assertEquals(End.OriginalsRefused, run())
        assertTrue(uploads.isEmpty())
        phone.withoutPlaces = false
        assertEquals(End.Done(left = 0), run())
    }

    @Test
    fun `a busy server is waited for as long as it asks, and that is no failure`() {
        phone.add("a")
        answers += failed(503, "busy", "Retry-After" to "1")
        val from = System.nanoTime()
        assertEquals(End.Done(left = 0), run())
        assertTrue(System.nanoTime() - from >= 1_000_000_000)
        assertEquals(2, uploads.size)
        assertTrue(log.ledger().failures().isEmpty())
    }

    @Test
    fun `a full server ends the run`() {
        phone.add("a")
        answers += failed(507, "no_space")
        assertEquals(End.NoSpace, run())
    }

    @Test
    fun `an import that fails on the server is listed, tried in later runs, and given up after three`() {
        phone.add("a")
        repeat(3) {
            answers += failed(500, "server_error", "Fotela-Outcome" to "failed")
            assertEquals(End.Done(left = 1), run())
            assertEquals(it + 1, uploads.size)
        }
        assertEquals("failed", log.ledger().failures().single().outcome)
        assertEquals(End.Done(left = 0), run())
        assertEquals(3, uploads.size)
    }

    @Test
    fun `an error of a proxy is tried three times in a run and gives the file up for that run only`() {
        phone.add("a")
        repeat(3) { answers += MockResponse(code = 502, body = "<html>") }
        assertEquals(End.Done(left = 1), run())
        assertEquals(1, log.ledger().failures().size)
        assertEquals(End.Done(left = 0), run())
        assertEquals(4, uploads.size)
        assertTrue(log.ledger().failures().isEmpty())
    }

    @Test
    fun `a server that sends the app elsewhere is refused and gets no token there`() {
        phone.add("a")
        MockWebServer().use { other ->
            other.start()
            answers += MockResponse.Builder().code(307).addHeader("Location", other.url("/uploads").toString()).build()
            val end = run()
            assertTrue("$end", end is End.Refused)
            assertEquals(0, other.requestCount)
        }
    }

    @Test
    fun `while there is a hold nothing is sent, and it goes on when the hold is over`() {
        repeat(3) { phone.add("p$it") }
        val hold = MutableStateFlow<Hold?>(Hold.WaitingForWifi)
        val sender = sender(hold = hold)
        runBlocking {
            withTimeout(30.seconds) {
                val end = async { sender.run("test") }
                sender.progress.first { it.hold == Hold.WaitingForWifi }
                delay(200)
                assertTrue(uploads.isEmpty())
                hold.value = null
                assertEquals(End.Done(left = 0), end.await())
            }
        }
        assertEquals(3, uploads.size)
    }

    @Test
    fun `a server that was silent is not called so any more once something holds sending up`() {
        phone.add("a")
        web.close()
        val hold = MutableStateFlow<Hold?>(null)
        val sender = sender(hold = hold)
        runBlocking {
            withTimeout(30.seconds) {
                val going = launch { sender.run("test") }
                sender.progress.first { it.serverSilent }
                hold.value = Hold.WaitingForWifi
                val held = sender.progress.first { it.hold == Hold.WaitingForWifi }
                assertEquals(false, held.serverSilent)
                going.cancel()
            }
        }
    }

    @Test
    fun `two runs started at once send each photo once`() {
        repeat(20) { phone.add("p$it") }
        runBlocking {
            withTimeout(30.seconds) {
                val app = async { sender().run("app") }
                val job = async { sender().run("job") }
                app.await()
                job.await()
            }
        }
        assertEquals(20, names.size)
        assertEquals(20, names.toSet().size)
    }

    @Test
    fun `a token is sent to the server and to no plain http address on the internet`() {
        phone.add("a")
        run()
        assertEquals("Bearer fd1_test", uploads.single().headers["Authorization"])
        assertTrue(runCatching { Server.at("http://photos.example.com") }.isFailure)
        assertTrue(runCatching { Server.at("https://photos.example.com") }.isSuccess)
        assertTrue(runCatching { Server.at("https://photos.example.com").request("//elsewhere.example/x") }.isFailure)
    }

    @Test
    fun `half of a large file sent to one library does not go on once another was chosen`() {
        phone.add("a")
        answers += failed(507, "no_space")
        assertEquals(End.NoSpace, run(large("family")))
        assertEquals(End.Done(left = 0), run(large("garden")))
        assertEquals(listOf("PATCH u1", "PATCH u2"), begun.toList())
        assertTrue(uploads.last().url.encodedPath, uploads.last().url.encodedPath.contains("/garden/"))
    }

    @Test
    fun `half of a large file goes on where it was begun`() {
        phone.add("a")
        answers += failed(507, "no_space")
        assertEquals(End.NoSpace, run(large("family")))
        answers += MockResponse.Builder().code(204).addHeader("Upload-Offset", "10").build()
        assertEquals(End.Done(left = 0), run(large("family")))
        assertEquals(listOf("PATCH u1", "HEAD u1", "PATCH u1"), begun.toList())
    }

    @Test
    fun `a photo counts as sent only when fotela itself says so`() {
        phone.add("a")
        answers += MockResponse(code = 200, body = "<html>Welcome to this network</html>")
        assertEquals(End.Done(left = 0), run())
        assertEquals(2, uploads.size)
        assertEquals(1, log.ledger().filesOnServer().size)
    }

    @Test
    fun `something else at the server's address is a server that does not answer`() {
        phone.add("a")
        replies += MockResponse(body = "<html>Welcome to this network</html>")
        assertEquals(End.Done(left = 0), run())
        assertEquals(1, uploads.size)
    }

    @Test
    fun `a question for a password that is not fotela's logs nobody out`() {
        phone.add("a")
        replies += MockResponse(code = 401, body = "<html>Router</html>")
        assertEquals(End.Done(left = 0), run())
        assertEquals(null, log.ledger().needsLogin())
        replies += failed(401, "log_in")
        phone.add("b")
        assertEquals(End.LogInAgain, run())
    }
}
