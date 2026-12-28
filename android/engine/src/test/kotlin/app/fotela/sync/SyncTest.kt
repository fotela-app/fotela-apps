package app.fotela.sync

import app.fotela.server.Server
import java.io.File
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.readDevices

/** The app open on the screen, against a real server. */
class SyncTest {
    @get:Rule val folder = TemporaryFolder()
    private val phone = Phone()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val settings = MutableStateFlow(SyncSettings(SyncChoice("family", Instant.parse("2026-12-10T00:00:00Z"), true, setOf("Camera"))))
    private lateinit var real: RealServer
    private lateinit var server: MutableStateFlow<Server?>
    private val log by lazy { EventLog(File(folder.root, "log.jsonl")) }
    private val app = CoroutineScope(Dispatchers.Default)

    @Before fun start() {
        real = RealServer.start(folder.root)
        server = MutableStateFlow(real.logIn())
    }

    @After fun stop() {
        app.cancel()
        if (::real.isInitialized) real.close()
    }

    private val sync by lazy {
        Sync(
            phone, changes, settings, server, MutableStateFlow(null), log, Unfinished(File(folder.root, "unfinished")),
            onRefused = { server.value = null }, lookAgain = 100.milliseconds, tryAgain = 300.milliseconds,
        )
    }

    private fun open() = app.launch { sync.keepSending { "app" } }

    private suspend fun until(what: String, met: (SyncStatus) -> Boolean): SyncStatus = try {
        withTimeout(30.seconds) { sync.status.first(met) }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("$what; now: ${sync.status.value}", e)
    }

    private val SyncStatus.idle get() = known && progress == null

    @Test
    fun `what is waiting is sent, and a photo taken while the app is open follows`() = runBlocking {
        phone.add("one")
        open()
        until("the first photo arrives") { it.idle && it.onServer.size == 1 && it.waiting == 0 }
        phone.add("two")
        changes.emit(Unit)
        val status = until("the second photo arrives") { it.idle && it.onServer.size == 2 }
        assertEquals(2, real.originals().size)
        assertEquals(2, status.serverAssets.size)
        assertTrue(status.lastReached != null)
    }

    @Test
    fun `paused, nothing is sent and what waits is counted, and resumed it goes`() = runBlocking {
        settings.value = settings.value.copy(paused = true)
        phone.add("one")
        open()
        until("one photo waits") { it.idle && it.waiting == 1 }
        phone.add("two")
        changes.emit(Unit)
        until("two photos wait") { it.waiting == 2 }
        assertEquals(0, real.originals().size)
        settings.value = settings.value.copy(paused = false)
        until("both arrive") { it.idle && it.onServer.size == 2 && it.waiting == 0 }
        Unit
    }

    @Test
    fun `nothing is sent before the person has chosen`() = runBlocking {
        val choice = settings.value.choice
        settings.value = SyncSettings()
        phone.add("one")
        open()
        until("read") { it.idle }
        changes.emit(Unit)
        kotlinx.coroutines.delay(300)
        assertEquals(0, phone.opened.get())
        settings.value = SyncSettings(choice)
        until("it arrives") { it.onServer.size == 1 }
        Unit
    }

    @Test
    fun `a server that is away shows with nothing to send, and so does its return`() = runBlocking {
        open()
        until("nothing waits") { it.idle && it.end is End.Done }
        real.stop()
        assertEquals(EventKind.UNREACHABLE, until("the server is away") { it.unreachable != null }.unreachable!!.kind)
        real.start()
        until("the server is back") { it.unreachable == null }
        Unit
    }

    @Test
    fun `a phone taken off the server stops, keeps what waits, and goes on after a new login`() = runBlocking {
        val mine = server.value!!
        open()
        until("nothing waits") { it.idle && it.end is End.Done }
        readDevices(mine.get(devicesPath())).forEach { mine.delete(devicePath(it.deviceId)) }
        withTimeout(30.seconds) { server.first { it == null } }
        assertTrue(log.ledger().needsLogin() != null)

        phone.add("one")
        log.add("app", EventKind.LOGGED_IN)
        server.value = real.logIn()
        until("the photo arrives") { it.onServer.size == 1 }
        assertNull(log.ledger().needsLogin())
    }

    @Test
    fun `a file given up is sent when the person asks for it`() = runBlocking {
        val file = phone.add("one")
        // With fotela's own answer: a failure without one never gives a file up.
        repeat(3) { log.add("app", EventKind.FAILED, file, outcome = "failed", isFinal = true, detail = "broken") }
        open()
        val before = until("the run ends") { it.idle && it.end is End.Done }
        assertEquals(1, before.failures.size)
        assertEquals(0, before.waiting)
        assertEquals("nobody asked for it yet", emptySet<String>(), before.onServer)
        sync.sendMissing()
        val after = until("it arrives") { it.idle && it.onServer.size == 1 }
        assertEquals(0, after.failures.size)
    }

    @Test
    fun `closing the app ends the run and leaves nothing shown as under way`() = runBlocking {
        repeat(40) { phone.add("p$it", Phone.picture(it, 400)) }
        val open = open()
        until("a run goes") { it.progress?.sending?.let { n -> n > 0 } == true }
        open.cancelAndJoin()
        assertNull(sync.status.value.progress)
        open()
        until("the rest arrives") { it.idle && it.onServer.size == 40 }
        assertEquals(40, real.originals().size)
    }
}
