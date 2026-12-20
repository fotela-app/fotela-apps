package app.fotela.library

import app.fotela.server.Server
import app.fotela.server.ServerException
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OriginalsTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var folder: File
    private val web = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val running = AtomicInteger()
    private val most = AtomicInteger()

    /** What each path answers; any other is the path's own text. */
    private val special = HashMap<String, () -> MockResponse>()

    @Volatile private var pause = 0L

    private val server by lazy { Server.at("http://127.0.0.1:${web.port}", "fd1_test") }

    @Before fun start() {
        folder = File(temporary.root, "share")
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += path
                most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                try {
                    if (pause > 0) Thread.sleep(pause)
                    return special[path]?.invoke() ?: MockResponse(200, body = "bytes of $path")
                } finally {
                    running.decrementAndGet()
                }
            }
        }
        web.start()
    }

    @After fun stop() = web.close()

    private fun wanted(count: Int) = List(count) { Wanted("o/$it", "IMG_$it.jpg") }

    private fun text(file: File) = file.readText()

    @Test
    fun `the files come in the order asked for and each fetched is counted`() = runBlocking {
        val told = CopyOnWriteArrayList<Int>()
        val result = Originals(server, folder).fetch(wanted(9)) { told += it }
        assertNull(result.failure)
        assertEquals((0 until 9).map { "IMG_$it.jpg" }, result.files.map { it.name })
        assertEquals((0 until 9).map { "bytes of /o/$it" }, result.files.map(::text))
        assertEquals((1..9).toList(), told.sorted())
        assertEquals(9, told.max())
    }

    @Test
    fun `never more than four are fetched at once`() = runBlocking {
        pause = 80
        val result = Originals(server, folder).fetch(wanted(12)) {}
        assertEquals(12, result.files.size)
        assertTrue("${most.get()} at once", most.get() in 2..4)
    }

    @Test
    fun `after a failure none is begun and the first that failed is named`() = runBlocking {
        pause = 60
        special["/o/1"] = { MockResponse(404, body = """{"error":"gone","code":"not_found"}""") }
        val result = Originals(server, folder).fetch(wanted(30)) {}
        val failure = checkNotNull(result.failure)
        assertEquals("IMG_1.jpg", failure.name)
        assertTrue(failure.problem is ServerException)
        // Four were running when the second failed, and each began another at most before it was known.
        assertTrue("asked ${asked.size}", asked.size <= 8)
        assertTrue(result.files.none { it.name == "IMG_1.jpg" })
    }

    @Test
    fun `two photos of one name both arrive`() = runBlocking {
        val result = Originals(server, folder).fetch(listOf(Wanted("o/a", "IMG_1.HEIC"), Wanted("o/b", "IMG_1.HEIC"))) {}
        assertEquals(listOf("bytes of /o/a", "bytes of /o/b"), result.files.map(::text))
        assertEquals(2, result.files.map { it.absolutePath }.distinct().size)
    }

    @Test
    fun `names that would leave the folder stay inside it`() = runBlocking {
        val names = listOf("../../x", "a/b", "", "..", ".", "a\\b\u0000c\n.jpg", "x".repeat(300) + ".jpeg", "y".repeat(300), "海".repeat(100) + ".jpg", "a" + "🌊".repeat(80))
        val result = Originals(server, folder).fetch(names.mapIndexed { n, name -> Wanted("o/$n", name) }) {}
        assertNull(result.failure)
        val root = folder.canonicalFile
        for (file in result.files) {
            assertTrue(file.path, file.canonicalFile.startsWith(root))
            assertTrue(file.name.encodeToByteArray().size <= 200)
            assertEquals(file.parentFile.parentFile.canonicalFile, root)
        }
        assertEquals(
            listOf(".._.._x", "a_b", "photo", "photo", "photo", "a_b_c_.jpg", "x".repeat(195) + ".jpeg", "y".repeat(200), "海".repeat(65) + ".jpg", "a" + "🌊".repeat(49)),
            result.files.map { it.name },
        )
        assertEquals(names.size, folder.listFiles().orEmpty().size)
        assertEquals(listOf(folder.name), temporary.root.list().orEmpty().toList())
    }

    @Test
    fun `an answer that ends early is a failure and its file does not stay`() = runBlocking {
        special["/o/0"] = {
            MockResponse.Builder().body("x".repeat(100_000)).onResponseBody(SocketEffect.CloseSocket()).build()
        }
        val result = Originals(server, folder).fetch(wanted(1)) {}
        assertEquals("IMG_0.jpg", checkNotNull(result.failure).name)
        assertEquals(emptyList<File>(), result.files)
        assertEquals(emptyList<File>(), folder.walkTopDown().filter { it.isFile }.toList())
    }

    @Test
    fun `cancelling leaves nothing`() = runBlocking {
        pause = 400
        special["/o/0"] = { MockResponse(200, body = "quick") }
        val job = async(start = CoroutineStart.UNDISPATCHED) { Originals(server, folder).fetch(wanted(12)) {} }
        while (asked.size < 4) Thread.sleep(10)
        job.cancelAndJoin()
        assertEquals(emptyList<File>(), folder.walkTopDown().filter { it.isFile }.toList())
        assertEquals(emptyList<File>(), folder.listFiles().orEmpty().toList())
    }

    @Test
    fun `cancelling ends a download that has stopped coming, and the next one keeps its files`() = runBlocking {
        val begun = CountDownLatch(1)
        special["/o/0"] = {
            begun.countDown()
            MockResponse.Builder().body("x".repeat(300_000)).throttleBody(1_000, 20, TimeUnit.SECONDS).build()
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { Originals(server, folder).fetch(wanted(1)) {} }
        assertTrue(withContext(Dispatchers.IO) { begun.await(5, TimeUnit.SECONDS) })
        withContext(Dispatchers.IO) { while (folder.walkTopDown().none { it.isFile }) Thread.sleep(5) }
        first.cancel()
        val next = withTimeout(5_000) { Originals(server, folder).fetch(listOf(Wanted("o/next", "next.jpg"))) {} }
        first.join()
        assertEquals("bytes of /o/next", text(next.files.single()))
    }

    @Test
    fun `what was in the folder before is removed when a fetch begins`() = runBlocking {
        File(folder, "old").apply { mkdirs() }.resolve("kept.jpg").writeText("old")
        val result = Originals(server, folder).fetch(wanted(1)) {}
        assertEquals(listOf("0"), folder.list().orEmpty().toList())
        assertEquals(1, result.files.size)
    }
}
