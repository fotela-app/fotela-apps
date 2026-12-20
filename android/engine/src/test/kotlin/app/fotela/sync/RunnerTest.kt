package app.fotela.sync

import java.time.Duration.ofHours
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunnerTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val status = MutableStateFlow(SyncStatus(known = true))
    private val allowed = MutableStateFlow<Boolean?>(true)

    /** Each start of the sending, by the name it was given, and how many of them are going. */
    private val started = MutableStateFlow<List<String>>(emptyList())
    private val going = MutableStateFlow(0)
    private val looks = MutableStateFlow(0)
    private val runner = Runner(scope, status, allowed, patience = 80.milliseconds, look = { looks.update { it + 1 } }) { who ->
        started.update { it + who() }
        going.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            going.update { it - 1 }
        }
    }

    @After fun end() = scope.cancel()

    private fun soon(what: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(5_000) { what() } }

    @Test
    fun `sending goes on without a break while one leaves and another has joined`() = soon {
        val app = CompletableDeferred<Unit>()
        val closed = launch { runner.wanted(Wish.App) { app.await() } }
        going.first { it == 1 }
        val job = launch { runner.work(Wish.Transfer) }
        looks.first { it == 1 }
        app.complete(Unit)
        closed.join()
        delay(50)
        assertEquals(listOf("app"), started.value)
        assertEquals(1, going.value)
        job.cancel()
        going.first { it == 0 }
    }

    @Test
    fun `work ends with the run that ends after it began, and not with one before`() = soon {
        status.update { it.copy(runs = 4, end = End.Done(0)) }
        val work = async { runner.work(Wish.NewPhotos) }
        going.first { it == 1 }
        status.update { it.copy(progress = Progress(waiting = 1)) }
        delay(50)
        assertFalse(work.isCompleted)
        // The run counts only once its last status is in.
        status.update { it.copy(runs = 5) }
        status.update { it.copy(progress = null) }
        assertEquals(Worked.Done, work.await())
        assertEquals(listOf("new-photos"), started.value)
    }

    @Test
    fun `a server that stays silent ends the work for later, and one that answers again does not`() = soon {
        val work = async { runner.work(Wish.Check) }
        going.first { it == 1 }
        status.update { it.copy(progress = Progress(waiting = 3, serverSilent = true)) }
        delay(30)
        status.update { it.copy(progress = Progress(waiting = 3)) }
        delay(120)
        assertFalse(work.isCompleted)
        status.update { it.copy(progress = Progress(waiting = 3, hold = Hold.BatterySaver)) }
        assertEquals(Worked.Later, work.await())
        going.first { it == 0 }
    }

    @Test
    fun `nothing is begun that is not allowed, and what is under way ends when it no longer is`() = soon {
        allowed.value = false
        assertEquals(Worked.No, runner.work(Wish.Check))
        assertTrue(started.value.isEmpty())
        allowed.value = true
        val work = async { runner.work(Wish.Transfer) }
        going.first { it == 1 }
        allowed.value = false
        assertEquals(Worked.No, work.await())
    }

    @Test
    fun `a full server is tried later, and a login that ended is the person's to mend`() = soon {
        for ((end, worked) in listOf(End.NoSpace to Worked.Later, End.Broken(IllegalStateException()) to Worked.Later, End.LogInAgain to Worked.No)) {
            val before = looks.value
            val work = async { runner.work(Wish.Check) }
            looks.first { it > before }
            status.update { it.copy(runs = it.runs + 1, end = end) }
            assertEquals(worked, work.await())
        }
    }

    private val day = Instant.parse("2026-12-20T08:00:00Z")
    private fun hours(n: Long) = day + ofHours(n)

    @Test
    fun `the person is told once when photos waited a day and nothing reached the server`() {
        var stall = Stall().look(5, lastReached = hours(-70), now = day)
        assertEquals(Stall(day), stall)
        stall = stall.look(6, hours(-70), hours(12))
        assertFalse(stall.told)
        stall = stall.look(6, hours(-70), hours(24))
        assertTrue(stall.told)
        assertEquals(stall, stall.look(9, hours(-70), hours(200)))
    }

    @Test
    fun `something sent starts the day over, and nothing waiting ends it`() {
        val told = Stall(day, told = true)
        assertEquals(Stall(hours(30)), told.look(3, hours(30), hours(40)))
        assertTrue(told.look(3, hours(30), hours(54)).told)
        assertEquals(Stall(), told.look(0, hours(30), hours(40)))
    }

    @Test
    fun `a clock that was set back does not keep it silent for good`() {
        assertEquals(Stall(hours(-500)), Stall(day).look(3, null, hours(-500)))
    }
}
