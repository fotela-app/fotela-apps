package app.fotela.library

import app.fotela.server.Server
import app.fotela.server.ServerException
import app.fotela.sync.End
import app.fotela.sync.EventLog
import app.fotela.sync.Phone
import app.fotela.sync.RealServer
import app.fotela.sync.Sender
import app.fotela.sync.SyncChoice
import app.fotela.sync.Unfinished
import java.io.File
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.readDevices
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.thumbnailPath

/** Reading and changing a library of the real server. */
class LibraryWithServerTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var real: RealServer
    private lateinit var server: Server
    private val refusals = ArrayList<String?>()
    private val client by lazy { LibraryClient(server) { refusals += it } }

    /** Three photos in October 2026, two in September. */
    @Before fun start() {
        real = RealServer.start(folder.root)
        server = real.logIn()
        val phone = Phone()
        listOf("2026-10-18", "2026-10-18", "2026-10-02", "2026-09-30", "2026-09-01").forEachIndexed { n, day ->
            phone.add("p$n", taken = Instant.parse("${day}T12:00:00Z"))
        }
        val choice = SyncChoice("family", Instant.EPOCH, everything = true, folders = setOf("Camera"))
        val sender = Sender(phone, server, choice, EventLog(File(folder.root, "log.jsonl")), Unfinished(File(folder.root, "unfinished")))
        assertEquals(End.Done(left = 0), run { sender.run("test") })
    }

    @After fun stop() {
        if (::real.isInitialized) real.close()
    }

    private fun <T> run(what: suspend () -> T): T = runBlocking { withTimeout(60.seconds) { what() } }

    @Test
    fun `the months add up to the library, and each gives its photos newest first`() = run {
        val library = client.libraries().single()
        assertEquals("owner", library.level)
        val months = client.months("family")
        assertEquals(library.dated, months.sumOf { it.count })
        val undated = client.undated("family")
        assertEquals(library.undated.toInt(), undated.size)
        assertEquals(5, undated.size + months.sumOf { client.month("family", it.month).size })
        for (month in months) {
            val taken = client.month("family", month.month).map { checkNotNull(it.captured) }
            assertEquals(month.count.toInt(), taken.size)
            assertEquals(taken.sortedDescending(), taken)
            assertTrue(taken.all { it.startsWith(month.month) })
        }
    }

    private suspend fun all() = client.months("family").flatMap { client.month("family", it.month) } + client.undated("family")

    @Test
    fun `a favourite, a tag, a title and an album are there when read again`() = run {
        val (one, two) = all().map { it.id }
        assertEquals(emptyList<String>(), client.change("family", Change.FavoriteSet(listOf(one), true)))
        client.change("family", Change.TagAdd(listOf(one, two), "sea"))
        client.change("family", Change.SetTitle(one, "The bay"))
        val album = LibraryClient.newId()
        client.change("family", Change.AlbumCreate(album, "Days out"))
        client.change("family", Change.AlbumAdd(album, listOf(two)))

        assertEquals(listOf(one), client.collection("family", Filter.Favorite).map { it.id })
        assertEquals(1, client.count("family", Filter.Favorite))
        assertEquals(1, client.first("family", Filter.Tag("sea"), 1).size)
        assertEquals(2uL, client.tags("family").single { it.name == "sea" }.count)
        assertEquals(setOf(one, two), client.collection("family", Filter.Tag("sea")).map { it.id }.toSet())
        assertEquals("Days out", client.albums("family").single().title)
        assertEquals(listOf(two), client.albumItems(album).map { it.id })
        val detail = client.asset(one)
        assertEquals("The bay", detail.title)
        assertEquals(listOf("sea"), detail.tags)
        assertTrue(detail.item.favorite)
    }

    @Test
    fun `a photo moved to the trash leaves its month, and comes back when restored`() = run {
        val before = all().map { it.id }
        val gone = before.first()
        client.change("family", Change.Trash(listOf(gone)))
        assertEquals(before - gone, all().map { it.id })
        val trash = client.trash("family")
        assertEquals(listOf(gone), trash.items.map { it.item.id })
        assertFalse(trash.more)
        assertNotNull(client.asset(gone).trashedAt)
        client.change("family", Change.Restore(listOf(gone)))
        assertEquals(before, all().map { it.id })
    }

    @Test
    fun `a photo that is not in the library is left out of a change, and said so`() = run {
        val one = all().first().id
        val stranger = LibraryClient.newId()
        assertEquals(listOf(stranger), client.change("family", Change.FavoriteSet(listOf(one, stranger), true)))
        assertTrue(client.asset(one).item.favorite)
    }

    @Test
    fun `a thumbnail comes with this phone's token and not without`() = run {
        val item = all().first { it.thumb }
        val path = thumbnailPath(item.id, 256u, item.version)
        server.send(server.request(path).build()).use { assertTrue(it.body.contentLength() != 0L) }
        val e = assertThrows(ServerException::class.java) { run { server.withToken(null).get(path) } }
        assertEquals(401, e.status)
    }

    @Test
    fun `a library read after this phone was revoked reports it`() = run {
        val other = real.logIn()
        val mine = readDevices(other.get(devicesPath()))
        // Both are called the same: every one but the one asking goes.
        for (device in mine) runCatching { other.delete(devicePath(device.deviceId)) }
        assertThrows(ServerException::class.java) { run { client.months("family") } }
        assertEquals(1, refusals.size)
    }
}
