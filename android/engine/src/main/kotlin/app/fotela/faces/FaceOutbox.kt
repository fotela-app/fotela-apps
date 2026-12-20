package app.fotela.faces

import app.fotela.library.LibraryClient
import app.fotela.library.NotUnderstood
import app.fotela.server.ServerException
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Change

/** Nobody is logged in, or the server no longer takes this phone's token. */
class NotLoggedIn : IOException("not logged in")

/** What became of the answers given. */
data class Outgoing(
    /** Changes the server has not answered yet. */
    val waiting: Int = 0,
    /** Why sending stopped. Nothing is lost: [FaceOutbox.tryAgain] goes on with the same change. */
    val stopped: IOException? = null,
    /** Stopped until a new login, so there is nothing to try again before it. */
    val loggedOut: Boolean = false,
    /** Why the server refused the latest change it refused. That one was dropped and the rest went on. */
    val refused: IOException? = null,
    /** When the server last answered a change, by the clock the outbox was given; 0 before. */
    val sentAt: Long = 0,
) {
    val sending: Boolean get() = waiting > 0 && stopped == null
}

/**
 * The answers about faces on their way to the server: one queue for the app, sent one at a time in
 * the order given, so that taking an answer back always lands after the answer. No screen waits for
 * it. It is in memory only: what was not sent when the app is ended is asked again by the server.
 */
class FaceOutbox(
    private val scope: CoroutineScope,
    /** Asks the server once for a change in a library, under an id, with the login there is now. */
    private val ask: suspend (slug: String, change: Change, id: String) -> Unit,
    private val now: () -> Long,
    /** The queue emptied: what the screens show is read again. */
    private val onDrained: suspend () -> Unit,
) {
    /** The id is given once, so that a change whose answer was lost is made once only. */
    private class Record(val slug: String, val change: Change, val id: String)

    private val _state = MutableStateFlow(Outgoing())
    val state: StateFlow<Outgoing> = _state

    private val queue = ArrayDeque<Record>()

    /** The run that is sending, null while none is. Guarded by this, as [queue] is. */
    private var run: Any? = null
    private var job: Job? = null

    fun send(slug: String, changes: List<Change>): Unit = synchronized(this) {
        if (changes.isEmpty()) return
        changes.mapTo(queue) { Record(slug, it, LibraryClient.newId()) }
        _state.value = _state.value.copy(waiting = queue.size, refused = null)
        start()
    }

    /** Goes on after it stopped: at the person's request, or after a new login. */
    fun tryAgain(): Unit = synchronized(this) {
        if (_state.value.stopped == null) return
        _state.value = _state.value.copy(stopped = null, loggedOut = false)
        start()
    }

    /** Forgets everything waiting: the next person to log in sends none of it. */
    fun clear(): Unit = synchronized(this) {
        job?.cancel()
        run = null
        queue.clear()
        _state.value = Outgoing(sentAt = _state.value.sentAt)
    }

    private fun start() {
        if (run != null || queue.isEmpty() || _state.value.stopped != null) return
        val mine = Any()
        run = mine
        job = scope.launch { drain(mine) }
    }

    private suspend fun drain(mine: Any) {
        while (true) {
            val record = synchronized(this) { if (run === mine) queue.first() else return }
            val problem = try {
                sendOne(record)
                null
            } catch (e: IOException) {
                e
            }
            val over = synchronized(this) {
                // Cleared while this was on its way.
                if (run !== mine) return
                if (problem != null && keeps(problem)) {
                    run = null
                    _state.value = _state.value.copy(stopped = problem, loggedOut = asksForLogin(problem))
                    return
                }
                // Made, or refused, as when the face or the person is gone: the rest still mean what they meant.
                queue.removeFirst()
                val before = _state.value
                _state.value = before.copy(waiting = queue.size, refused = problem ?: before.refused, sentAt = now())
                if (queue.isEmpty()) run = null
                queue.isEmpty()
            }
            if (over) return onDrained()
        }
    }

    private suspend fun sendOne(record: Record) {
        for (pause in PAUSES) {
            try {
                return ask(record.slug, record.change, record.id)
            } catch (e: IOException) {
                if (!keeps(e) || asksForLogin(e)) throw e
            }
            delay(pause)
        }
        ask(record.slug, record.change, record.id)
    }

    private companion object {
        val PAUSES = listOf(1.seconds, 2.seconds, 4.seconds)

        fun asksForLogin(e: IOException) = e is NotLoggedIn || e is ServerException && e.needsLogin

        /** The change may still be made, so it is not dropped. */
        fun keeps(e: IOException) = when (e) {
            is ServerException -> e.needsLogin || e.status >= 500 || e.status == 429
            is NotUnderstood -> false
            else -> true
        }
    }
}
