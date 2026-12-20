package app.fotela.sync

import java.time.Duration.ofHours
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Who wants photos sent. [who] is its name in the event log; of several, the first here gives it. */
enum class Wish(val who: String) { App("app"), Transfer("transfer"), NewPhotos("new-photos"), Check("check") }

/** What became of some work in the background. */
enum class Worked {
    /** What could be sent was. */
    Done,

    /** The server, the network or the phone does not let it go on now: to be tried again. */
    Later,

    /** Nothing may be sent until the person does something. */
    No,
}

/**
 * Sends while at least one wants it: the open app, and Android's jobs. Somebody joining or leaving
 * meanwhile does not break an upload off, so what the open app began goes on when it closes.
 */
class Runner(
    private val scope: CoroutineScope,
    private val status: StateFlow<SyncStatus>,
    /** Whether photos may be sent while the app is closed; null until that is known. */
    private val allowed: Flow<Boolean?>,
    /** How long work in the background waits for a server, or for what holds sending up. */
    private val patience: Duration = 2.minutes,
    private val look: () -> Unit,
    private val send: suspend (who: () -> String) -> Unit,
) {
    private val wishes = MutableStateFlow<Map<Int, Wish>>(emptyMap())
    private val ids = AtomicInteger()

    init {
        scope.launch {
            wishes.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { wanted ->
                if (wanted) send { wishes.value.values.minOrNull()?.who ?: Wish.App.who }
            }
        }
    }

    /** Has photos sent until [until] ends, however it does. */
    suspend fun <T> wanted(wish: Wish, until: suspend () -> T): T {
        val id = ids.incrementAndGet()
        wishes.update { it + (id to wish) }
        try {
            return until()
        } finally {
            wishes.update { it - id }
        }
    }

    /** Sends what there is to send in the background, and says how far that came. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun work(wish: Wish): Worked {
        if (!allowed.filterNotNull().first()) return Worked.No
        return wanted(wish) {
            val before = status.value.runs
            // A run that is over, and one that waits for something new, do not know of this yet.
            look()
            merge(
                status.filter { it.runs > before && it.progress == null }.map { ended(it.end) },
                allowed.filter { it == false }.map { Worked.No },
                status.map(::stuck).distinctUntilChanged().mapLatest {
                    if (it) delay(patience)
                    it
                }.filter { it }.map { Worked.Later },
            ).first()
        }
    }

    private fun ended(end: End?) = when (end) {
        is End.Done, null -> Worked.Done
        End.NoSpace, is End.Refused, is End.Broken -> Worked.Later
        End.LogInAgain, End.OriginalsRefused -> Worked.No
    }

    private fun stuck(now: SyncStatus) = now.progress?.let { it.serverSilent || it.hold != null } ?: (now.unreachable != null)
}

/** Since when photos wait, and whether the person was told that nothing is sent. Kept between looks. */
data class Stall(val since: Instant? = null, val told: Boolean = false) {
    /**
     * Looks again: [waiting] photos, the last one at the server at [lastReached]. The person is to be
     * told when [told] is new in the answer, which it is once until something reaches the server.
     */
    fun look(waiting: Int, lastReached: Instant?, now: Instant): Stall {
        if (waiting == 0) return Stall()
        val since = since
        // A clock that was set back would otherwise keep it silent.
        if (since == null || since > now) return Stall(now)
        if (lastReached != null && lastReached > since && lastReached <= now) return Stall(lastReached).look(waiting, null, now)
        return copy(told = told || since <= now - ofHours(24))
    }
}
