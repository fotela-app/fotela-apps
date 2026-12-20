package app.fotela.sync

import app.fotela.server.Server
import java.io.File
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uniffi.fotela_app_core.deviceLoginBody
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.readDevices

class SenderWithServerTest {
    @get:Rule val folder = TemporaryFolder()
    private val phone = Phone()
    private lateinit var real: RealServer
    private lateinit var server: Server

    @Before fun start() {
        real = RealServer.start(folder.root)
        server = real.logIn()
    }

    @org.junit.After fun stop() {
        if (::real.isInitialized) real.close()
    }

    private val log by lazy { EventLog(File(folder.root, "log.jsonl")) }
    private val choice = SyncChoice("family", Instant.parse("2026-12-10T00:00:00Z"), everything = true, folders = setOf("Camera"))

    private fun sender(server: Server = this.server, choice: SyncChoice = this.choice, log: EventLog = this.log, resumableFrom: Long = 1 shl 20) =
        Sender(phone, server, choice, log, Unfinished(File(folder.root, "unfinished")), askAgain = 100.milliseconds, resumableFrom = resumableFrom)

    private fun run(sender: Sender = sender()) = runBlocking { withTimeout(60.seconds) { sender.run("test") } }

    private fun sameBytes(expected: List<ByteArray>) =
        assertEquals(expected.map { it.toList().hashCode() }.sorted(), real.originals().map { it.toList().hashCode() }.sorted())

    @Test
    fun `every photo arrives byte for byte, and a second run sends nothing`() {
        val pictures = (1..25).map { Phone.picture(it).also { bytes -> phone.add("p$it", bytes) } }
        val sender = sender()
        assertEquals(End.Done(left = 0), run(sender))
        sameBytes(pictures)
        assertEquals(25, sender.progress.value.done)
        assertEquals(0, sender.progress.value.waiting)
        assertEquals(25, log.ledger().serverAssets().size)

        val opened = phone.opened.get()
        assertEquals(End.Done(left = 0), run())
        assertEquals(opened, phone.opened.get())
    }

    @Test
    fun `photos the server already has are marked and not uploaded`() {
        repeat(12) { phone.add("p$it") }
        run()
        // The phone's photo index was rebuilt, or the app was installed again: nothing is known here.
        val fresh = EventLog(File(folder.root, "fresh.jsonl"))
        val sender = sender(log = fresh)
        assertEquals(End.Done(left = 0), run(sender))
        assertEquals(0L, sender.progress.value.sentBytes)
        assertEquals(12, fresh.ledger().filesOnServer().size)
        assertEquals(12, real.originals().size)
    }

    @Test
    fun `the same picture twice on the phone is sent once and both are on the server`() {
        val bytes = Phone.picture(1)
        phone.add("a", bytes)
        phone.add("b", bytes)
        run()
        assertEquals(1, real.originals().size)
        assertEquals(2, log.ledger().filesOnServer().size)
    }

    @Test
    fun `a large file goes on from where the connection was cut`() {
        val large = Phone.picture(7, edge = 2400)
        assertTrue("${large.size}", large.size > 3_400_000)
        phone.add("large", large)
        PoorNetwork(real, after = 1_200_000, cuts = 2).use { network ->
            assertEquals(End.Done(left = 0), run(sender(server = real.logIn(real.networkPort))))
            assertEquals(0, network.left.get())
            // Sent from the start after each cut it would be the file and 3 MB more.
            assertTrue("${network.bytesUp.get()} of ${large.size}", network.bytesUp.get() < large.size + 2_000_000)
        }
        sameBytes(listOf(large))
    }

    @Test
    fun `a run ended in the middle of a large file leaves it to the next one, which goes on from there`() {
        val large = Phone.picture(8, edge = 2400)
        phone.add("large", large)
        runBlocking {
            withTimeout(60.seconds) {
                val first = sender()
                val going = launch { first.run("first") }
                first.progress.first { it.sentBytes > 1_000_000 }
                going.cancel()
                going.join()
            }
        }
        assertEquals(End.Done(left = 0), run())
        sameBytes(listOf(large))
        assertTrue(log.ledger().failures().isEmpty())
    }

    @Test
    fun `a server that stops is waited for, and sending goes on when it is back`() {
        repeat(5) { phone.add("p$it") }
        real.stop()
        runBlocking {
            withTimeout(60.seconds) {
                val sender = sender()
                val end = async { sender.run("test") }
                sender.progress.first { it.serverSilent }
                assertTrue(log.ledger().unreachable() != null)
                launch(kotlinx.coroutines.Dispatchers.IO) { real.start() }
                assertEquals(End.Done(left = 0), end.await())
                assertEquals(false, sender.progress.value.serverSilent)
            }
        }
        assertEquals(null, log.ledger().unreachable())
        assertEquals(5, real.originals().size)
    }

    @Test
    fun `a phone logged out by the server stops and says so, and goes on after logging in again`() {
        repeat(3) { phone.add("p$it") }
        runBlocking {
            for (device in readDevices(server.get(devicesPath()))) server.delete(devicePath(device.deviceId))
        }
        assertEquals(End.LogInAgain, run())
        assertTrue(log.ledger().needsLogin() != null)
        assertEquals(End.LogInAgain, run())
        assertEquals(1, File(folder.root, "log.jsonl").readLines().count { "\"login\"" in it })

        server = real.logIn()
        log.add("test", uniffi.fotela_app_core.EventKind.LOGGED_IN)
        assertEquals(End.Done(left = 0), run())
        assertEquals(3, real.originals().size)
    }

    @Test
    fun `a file the server refuses is left out for good with its reason, and the others arrive`() {
        phone.add("not-a-picture", "just text".toByteArray())
        phone.add("p1")
        assertEquals(1, run().let { real.originals().size })
        val failure = log.ledger().failures().single()
        assertEquals("skipped", failure.outcome)
        val opened = phone.opened.get()
        assertEquals(End.Done(left = 0), run())
        assertEquals(opened, phone.opened.get())
    }

    @Test
    fun `an unknown library ends the run with the server's refusal`() {
        phone.add("p1")
        val end = run(sender(choice = choice.copy(library = "other")))
        assertTrue("$end", end is End.Refused)
        assertTrue(real.originals().isEmpty())
    }

    @Test
    fun `a login with a wrong password is not the need to log in again`() = runBlocking {
        val refused = runCatching { server.withToken(null).post(devicesPath(), deviceLoginBody("lee", "wrong", "x")) }
            .exceptionOrNull() as app.fotela.server.ServerException
        assertEquals(401, refused.status)
        assertEquals("wrong_login", refused.code)
        assertEquals(false, refused.needsLogin)
    }
}
