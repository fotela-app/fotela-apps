package app.fotela.faces

import app.fotela.server.ServerException
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.fotela_app_core.FaceCounts
import uniffi.fotela_app_core.FaceProgress
import uniffi.fotela_app_core.FaceQueue
import uniffi.fotela_app_core.FacesState
import uniffi.fotela_app_core.NamedPerson

/** What the review knows of the server. */
data class Reviewed(
    val queue: FaceQueue? = null,
    val faces: FacesState? = null,
    val people: List<NamedPerson> = emptyList(),
    /** Why there is nothing to show. A later reading that fails keeps what is there, and says nothing. */
    val problem: IOException? = null,
    /** Faces are not for this account, or they are off: nothing of them is shown. */
    val off: Boolean = false,
    /** When the latest reading of the queue was asked for: an answer sent after it is not in it. */
    val readAt: Long = 0,
) {
    val counts: FaceCounts get() = faces?.counts ?: FaceCounts(0u, 0u, 0u, 0u, 0u, 0u)
    val progress: FaceProgress get() = faces?.progress ?: FaceProgress(0u, 0u, false)
}

/**
 * Reads the questions about faces, and reads them again as they change: every 400 ms while the
 * server has not yet made them from every answer, every 3 s while it finds faces and once when that
 * ends, and after each answer that reached it.
 */
class ReviewFeed(
    private val faces: suspend () -> FacesState,
    private val people: suspend () -> List<NamedPerson>,
    private val queue: suspend () -> FaceQueue,
    private val outgoing: StateFlow<Outgoing>,
    /** In milliseconds, the clock of [Outgoing.sentAt]. */
    private val now: () -> Long,
) {
    private val _state = MutableStateFlow(Reviewed())
    val state: StateFlow<Reviewed> = _state
    private var facesAt = 0L

    /** Reads for as long as the screen is open, and until faces turn out to be off. */
    suspend fun run() {
        var wasFinding = false
        while (!_state.value.off) {
            val finding = _state.value.progress.running
            val sent = outgoing.value.sentAt
            val known = _state.value
            // A first reading that failed is not tried again by itself: the person asks.
            val facesDue = known.faces == null && known.problem == null || sent > facesAt || finding && facesAt + FINDING <= now()
            if (facesDue) readFaces()
            if (_state.value.off) return
            val read = _state.value
            val queueDue = when {
                read.queue == null -> read.problem == null
                !read.queue.current -> read.readAt + CATCHING_UP <= now()
                finding -> read.readAt + FINDING <= now()
                else -> wasFinding || sent > read.readAt
            }
            wasFinding = finding
            if (queueDue) readQueue()
            if (!facesDue && !queueDue) rest(sent)
        }
    }

    /** Until the next reading is due, an answer reaches the server, or the person asks to try again. */
    private suspend fun rest(sent: Long) {
        val shown = _state.value
        val next = listOfNotNull(
            if (shown.queue?.current == false) shown.readAt + CATCHING_UP else null,
            if (shown.progress.running) minOf(facesAt, shown.readAt) + FINDING else null,
        ).minOrNull()
        if (next == null) {
            outgoing.first { it.sentAt > sent }
        } else {
            withTimeoutOrNull(maxOf(1, next - now())) { outgoing.first { it.sentAt > sent } }
        }
    }

    /** Reads now, at the person's request, after a reading that failed. */
    suspend fun tryAgain() {
        _state.value = _state.value.copy(problem = null)
        readFaces()
        if (!_state.value.off) readQueue()
    }

    private suspend fun readFaces() {
        facesAt = now()
        try {
            val read = faces()
            _state.value = _state.value.copy(faces = read, off = !read.enabled)
            if (read.enabled) _state.value = _state.value.copy(people = people())
        } catch (e: IOException) {
            failed(e, nothingYet = _state.value.faces == null)
        }
    }

    private suspend fun readQueue() {
        val asked = now()
        _state.value = _state.value.copy(readAt = asked)
        try {
            _state.value = _state.value.copy(queue = queue(), problem = null)
        } catch (e: IOException) {
            failed(e, nothingYet = _state.value.queue == null)
        }
    }

    private fun failed(e: IOException, nothingYet: Boolean) {
        if (e is ServerException && e.status == 404) {
            _state.value = _state.value.copy(off = true)
        } else if (nothingYet) {
            _state.value = _state.value.copy(problem = e)
        }
    }

    private companion object {
        const val CATCHING_UP = 400L
        const val FINDING = 3_000L
    }
}
