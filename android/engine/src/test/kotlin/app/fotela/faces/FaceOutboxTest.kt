package app.fotela.faces

import app.fotela.server.ServerException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.fotela_app_core.Change

@OptIn(ExperimentalCoroutinesApi::class)
class FaceOutboxTest {
    /** Every change asked for, by its name, with its id. */
    private val asked = ArrayList<Pair<String, String>>()
    private val answers = ArrayDeque<suspend () -> Unit>()
    private var drained = 0

    private fun TestScope.outbox() = FaceOutbox(
        this,
        ask = { _, change, id ->
            asked += (change as Change.TagAdd).tag to id
            answers.removeFirstOrNull()?.invoke()
        },
        now = { currentTime + 1 },
        onDrained = { drained++ },
    )

    private fun change(name: String) = Change.TagAdd(listOf("a"), name)
    private fun fails(e: IOException): suspend () -> Unit = { throw e }
    private val names get() = asked.map { it.first }

    @Test
    fun `answers go one at a time in the order given, and the screens read again once at the end`() = runTest {
        val first = CompletableDeferred<Unit>()
        answers += { first.await() }
        val outbox = outbox()
        outbox.send("family", listOf(change("create"), change("assign")))
        outbox.send("family", listOf(change("undo")))
        runCurrent()
        assertEquals(listOf("create"), names)
        assertEquals(3, outbox.state.value.waiting)
        assertTrue(outbox.state.value.sending)
        first.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("create", "assign", "undo"), names)
        assertEquals(0, outbox.state.value.waiting)
        assertEquals(1, drained)
    }

    @Test
    fun `an answer that gets none is sent again under the same id, and then waits to be asked`() = runTest {
        repeat(4) { answers += fails(IOException("no network")) }
        val outbox = outbox()
        outbox.send("family", listOf(change("a"), change("b")))
        advanceUntilIdle()
        assertEquals(7_000, currentTime)
        assertEquals(listOf("a", "a", "a", "a"), names)
        assertEquals(1, asked.map { it.second }.distinct().size)
        assertEquals("no network", outbox.state.value.stopped?.message)
        assertEquals(2, outbox.state.value.waiting)
        assertEquals(0, drained)

        // Another answer joins the queue and does not go before those that wait.
        outbox.send("family", listOf(change("c")))
        advanceUntilIdle()
        assertEquals(4, asked.size)
        outbox.tryAgain()
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), names.drop(4))
        assertEquals(asked[0].second, asked[4].second)
        assertNotEquals(asked[4].second, asked[5].second)
        assertNull(outbox.state.value.stopped)
        assertEquals(1, drained)
    }

    @Test
    fun `a server that is busy is asked again, and one that refuses is not`() = runTest {
        answers += fails(ServerException(503, "busy", null))
        answers += {}
        answers += fails(ServerException(404, "not_found", "there is no such person"))
        val outbox = outbox()
        outbox.send("family", listOf(change("a"), change("gone"), change("b")))
        advanceUntilIdle()
        assertEquals(listOf("a", "a", "gone", "b"), names)
        assertEquals("there is no such person", (outbox.state.value.refused as ServerException).error)
        assertNull(outbox.state.value.stopped)
        outbox.send("family", listOf(change("c")))
        assertNull(outbox.state.value.refused)
        advanceUntilIdle()
        assertEquals(2, drained)
    }

    @Test
    fun `a refused login stops at once and drops nothing, and goes on after a new one`() = runTest {
        answers += fails(ServerException(401, "not_logged_in", null))
        val outbox = outbox()
        outbox.send("family", listOf(change("a")))
        advanceUntilIdle()
        assertEquals(0, currentTime)
        assertTrue(outbox.state.value.loggedOut)
        assertEquals(1, outbox.state.value.waiting)
        outbox.tryAgain()
        advanceUntilIdle()
        assertEquals(Outgoing(sentAt = 1), outbox.state.value)
    }

    @Test
    fun `what was waiting when somebody logged out is never sent, and the next person's answers are`() = runTest {
        answers += { CompletableDeferred<Unit>().await() }
        val outbox = outbox()
        outbox.send("family", listOf(change("theirs"), change("theirs too")))
        runCurrent()
        outbox.clear()
        assertEquals(0, outbox.state.value.waiting)
        outbox.send("other", listOf(change("mine")))
        advanceTimeBy(20_000)
        assertEquals(listOf("theirs", "mine"), names)
        assertEquals(1, drained)
    }
}
