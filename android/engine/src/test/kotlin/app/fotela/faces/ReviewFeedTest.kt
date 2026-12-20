package app.fotela.faces

import app.fotela.server.ServerException
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.fotela_app_core.FaceCounts
import uniffi.fotela_app_core.FaceProgress
import uniffi.fotela_app_core.FaceQueue
import uniffi.fotela_app_core.FacesState

@OptIn(ExperimentalCoroutinesApi::class)
class ReviewFeedTest {
    private val none = FaceCounts(0u, 0u, 0u, 0u, 0u, 0u)
    private val outgoing = MutableStateFlow(Outgoing())
    private var facesAsked = 0
    private var queueAsked = 0
    private var faces: () -> FacesState = { state() }
    private var queue: () -> FaceQueue = { questions() }

    private fun state(finding: Boolean = false, enabled: Boolean = true) =
        FacesState(enabled, "m", emptyList(), FaceProgress(1u, 2u, finding), none)

    private fun questions(current: Boolean = true) =
        FaceQueue(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), none, false, current)

    private fun TestScope.feed() = ReviewFeed(
        faces = { facesAsked++; faces() },
        people = { emptyList() },
        queue = { queueAsked++; queue() },
        outgoing = outgoing,
        now = { currentTime + 1 },
    )

    private fun TestScope.open(feed: ReviewFeed) = backgroundScope.launch { feed.run() }.also { runCurrent() }

    @Test
    fun `with nothing going on it reads once and again only after an answer`() = runTest {
        open(feed())
        advanceTimeBy(60_000)
        assertEquals(1 to 1, facesAsked to queueAsked)
        outgoing.value = Outgoing(sentAt = currentTime + 1)
        runCurrent()
        assertEquals(2 to 2, facesAsked to queueAsked)
        advanceTimeBy(60_000)
        assertEquals(2 to 2, facesAsked to queueAsked)
    }

    @Test
    fun `it reads the questions quickly while the server catches up with the answers`() = runTest {
        queue = { questions(current = false) }
        open(feed())
        advanceTimeBy(2_001)
        assertEquals(6, queueAsked)
        assertEquals(1, facesAsked)
        queue = { questions() }
        advanceTimeBy(60_000)
        assertEquals(7, queueAsked)
    }

    @Test
    fun `it follows the finding of faces, and reads once more when that ends`() = runTest {
        faces = { state(finding = true) }
        val feed = feed()
        open(feed)
        advanceTimeBy(6_001)
        assertEquals(3 to 3, facesAsked to queueAsked)
        faces = { state() }
        advanceTimeBy(60_000)
        assertFalse(feed.state.value.progress.running)
        assertEquals(4, facesAsked)
        assertTrue("the questions were read after it ended", queueAsked in 4..5)
    }

    @Test
    fun `a first reading that fails says why and waits to be asked`() = runTest {
        faces = { throw IOException("no network") }
        queue = { throw IOException("no network") }
        val feed = feed()
        open(feed)
        advanceTimeBy(60_000)
        assertEquals("no network", feed.state.value.problem?.message)
        assertEquals(1, facesAsked)
        faces = { state() }
        queue = { questions() }
        feed.tryAgain()
        assertNull(feed.state.value.problem)
        assertEquals(questions(), feed.state.value.queue)
    }

    @Test
    fun `a later reading that fails keeps what is shown`() = runTest {
        val feed = feed()
        open(feed)
        faces = { throw IOException("no network") }
        queue = { throw IOException("no network") }
        outgoing.value = Outgoing(sentAt = currentTime + 1)
        advanceTimeBy(10)
        assertNull(feed.state.value.problem)
        assertEquals(questions(), feed.state.value.queue)
    }

    @Test
    fun `it ends when faces are off or not for this account`() = runTest {
        faces = { state(enabled = false) }
        val off = feed()
        off.run()
        assertTrue(off.state.value.off)
        faces = { throw ServerException(404, "not_found", null) }
        val notForThem = feed()
        notForThem.run()
        assertTrue(notForThem.state.value.off)
        assertEquals(0, queueAsked)
    }
}
