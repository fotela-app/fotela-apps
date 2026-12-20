package app.fotela.sync

import app.fotela.server.Server
import app.fotela.server.ServerException
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.Event
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.readSession
import uniffi.fotela_app_core.resourceKey
import uniffi.fotela_app_core.sessionPath

/** What the person set about sync on this phone. */
data class SyncSettings(
    /** Null until the person has chosen which photos. */
    val choice: SyncChoice? = null,
    val paused: Boolean = false,
    /** Also while the app is closed. */
    val background: Boolean = true,
    val mobileData: Boolean = false,
    val keepScreenOn: Boolean = false,
)

/** Where sync stands, as far as the log, the phone's photos and the run under way tell. */
data class SyncStatus(
    /** False until it was worked out for the first time. */
    val known: Boolean = false,
    /** Photos chosen and not on the server, those that failed for good left out. */
    val waiting: Int = 0,
    /** Those of [waiting] that the phone itself does not give out; counted while no run counts. */
    val unreadable: Int = 0,
    /** The run under way; null when nothing is being sent. */
    val progress: Progress? = null,
    /** How the last run ended, and null once another began. */
    val end: End? = null,
    /** How many runs went to their end since the app's process began. */
    val runs: Int = 0,
    /** The last failure of each file that has not reached the server since, newest first. */
    val failures: List<Event> = emptyList(),
    val lastReached: Instant? = null,
    /** Since when, and how, the server has not answered. */
    val unreachable: Event? = null,
    /** The log's key of each file known to be on the server. */
    val onServer: Set<String> = emptySet(),
    /** The server's asset id of those, where an answer named it. */
    val serverAssets: Map<String, String> = emptyMap(),
) {
    /** Photos wait and the last run did not come to an end with them: worth going on without the app. */
    val unsent get() = waiting > unreadable && (end == null || end == End.NoSpace || end is End.Broken)
}

/**
 * Keeps the phone's photos going to the server while somebody asks it to: the open app now, and
 * Android's jobs. It decides when to look again; how a photo is sent is [Sender]'s.
 */
class Sync(
    private val files: PhoneFiles,
    /** Something among the phone's photos changed. */
    private val changes: Flow<Unit>,
    private val settings: StateFlow<SyncSettings>,
    /** The server as this phone is logged in to it; null while it is not, or has to log in again. */
    private val server: Flow<Server?>,
    private val hold: Flow<Hold?>,
    private val log: EventLog,
    private val unfinished: Unfinished,
    /** The server refused this phone's token; the log says so already. */
    private val onRefused: suspend () -> Unit,
    /** Between two looks at whether the server answers, while nothing is sent. */
    private val lookAgain: Duration = 30.seconds,
    /** Until the next run without a change on the phone: for what failed, and for a change not told of. */
    private val tryAgain: Duration = 5.minutes,
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** Counts up when the person asks for a new start. */
    private val asked = MutableStateFlow(0)
    private val looks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val reading = Mutex()

    /** Has a [keepSending] that waits for something new look now. */
    fun look() {
        looks.tryEmit(Unit)
    }

    /**
     * Sends what is waiting, and what comes after, until it is cancelled. Starts over when the
     * login or the choice changes, and does nothing while paused.
     */
    suspend fun keepSending(who: () -> String) {
        val chosen = settings.map { it.choice to it.paused }.distinctUntilChanged()
        combine(server, chosen, asked) { server, (choice, paused), _ -> Triple(server, choice, paused) }
            .collectLatest { (server, choice, paused) ->
                coroutineScope {
                    // Before the first look, or a photo taken just after it would be missed.
                    val changed = Channel<Unit>(Channel.CONFLATED)
                    launch(start = CoroutineStart.UNDISPATCHED) { merge(changes, looks).collect { changed.trySend(Unit) } }
                    read()
                    when {
                        server == null -> while (true) { changed.receive(); read() }
                        choice == null || paused -> watch(server, changed)
                        else -> follow(who, server, choice, changed)
                    }
                }
            }
    }

    private suspend fun follow(who: () -> String, server: Server, choice: SyncChoice, changed: Channel<Unit>): Nothing {
        while (true) {
            send(who(), server, choice)
            val ended = TimeSource.Monotonic.markNow()
            do {
                val new = withTimeoutOrNull(lookAgain) { changed.receive() } != null
                if (!new) check(server)
            } while (!new && ended.elapsedNow() < tryAgain)
        }
    }

    /** Nothing may be sent, but what is waiting and whether the server answers is still shown. */
    private suspend fun watch(server: Server, changed: Channel<Unit>): Nothing {
        while (true) {
            check(server)
            if (withTimeoutOrNull(lookAgain) { changed.receive() } != null) read()
        }
    }

    /** One run, from what is wanted now until nothing is or it cannot go on. */
    private suspend fun send(who: String, server: Server, choice: SyncChoice): End = coroutineScope {
        // So that a server that is away, or a login that ended, shows also with nothing to send.
        check(server)
        val sender = Sender(files, server, choice, log, unfinished, hold)
        val show = launch {
            launch {
                var held = false
                sender.progress.collect { now ->
                    _status.update {
                        if (now.counted) it.copy(progress = now, waiting = now.waiting, unreadable = 0, end = null)
                        else it.copy(progress = now, end = null)
                    }
                    if (now.hold != null && !held) launch { read() }
                    held = now.hold != null
                }
            }
            // A held run looks at nothing, and may be held for days.
            launch { changes.collect { if (_status.value.progress?.hold != null) read() } }
            // The marks on the photos follow the run, at a pace that does not slow it.
            while (true) {
                delay(MARKS_EVERY)
                readLog()
            }
        }
        try {
            val end = try {
                sender.run(who)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Not thrown on: that would end the app, again at every try, and nobody would be told.
                End.Broken(e)
            }
            if (end == End.LogInAgain) onRefused()
            _status.update { it.copy(end = end, runs = it.runs + 1) }
            end
        } finally {
            show.cancel()
            withContext(NonCancellable) {
                show.join()
                _status.update { it.copy(progress = null) }
                read()
            }
        }
    }

    /**
     * Starts over now: files given up are tried again, except those the server itself refused.
     * For the person's "Send what's missing".
     */
    suspend fun sendMissing() {
        withContext(Dispatchers.IO) {
            val ledger = log.ledger()
            try {
                for (failure in ledger.failures()) {
                    val (asset, resource) = (failure.asset ?: continue) to (failure.resource ?: continue)
                    log.add("app", EventKind.RESET, PhoneFile(asset, resource, failure.name.orEmpty(), failure.taken ?: failure.t, ""), detail = "tried again at the person's request")
                }
            } catch (_: CoreException) {
                // As in [note].
            }
        }
        asked.update { it + 1 }
    }

    /** Asks the server who this phone is, and logs when it falls silent, answers again or refuses. */
    suspend fun check(server: Server) {
        val silent = withContext(Dispatchers.IO) { log.ledger().use { it.unreachable() } } != null
        try {
            val account = readSession(server.get(sessionPath()))
            if (silent) note(EventKind.REACHABLE)
            if (account == null) refused(null)
        } catch (e: ServerException) {
            if (e.passing) {
                if (!silent) note(EventKind.UNREACHABLE, e.message)
            } else {
                if (silent) note(EventKind.REACHABLE)
                if (e.needsLogin) refused(e.code)
            }
        } catch (e: IOException) {
            if (!silent) note(EventKind.UNREACHABLE, e.message ?: e.javaClass.simpleName)
        } catch (_: CoreException) {
            if (!silent) note(EventKind.UNREACHABLE, NOT_FOTELA)
        }
        readLog()
    }

    /** On a phone without room for another line the run says so; a look at the server does not fail for it. */
    private suspend fun note(kind: EventKind, detail: String? = null) = withContext(Dispatchers.IO) {
        try {
            log.add("app", kind, detail)
        } catch (_: CoreException) {
        }
    }

    private suspend fun refused(code: String?) {
        try {
            withContext(Dispatchers.IO) { log.refused("app", code) }
        } catch (_: CoreException) {
            // As in [note]: asked again at the next look.
            return
        }
        onRefused()
    }

    /** Works out the status again, from the log and from the phone's photos. */
    suspend fun read() {
        val chosen = settings.value.choice
        readLog { ledger ->
            if (chosen == null) return@readLog emptyList()
            try {
                ledger.wantedAmong(files.list().filter(chosen::wants).map { it.key })
            } catch (_: IOException) {
                // The phone's photos could not be listed just now: what was known stays.
                null
            }
        }
    }

    private suspend fun readLog(waiting: suspend (uniffi.fotela_app_core.Ledger) -> List<String>? = { null }) = reading.withLock {
        withContext(Dispatchers.IO) {
            log.ledger().use { ledger ->
                val left = waiting(ledger)
                val failures = ledger.failures()
                val shut = if (left.isNullOrEmpty()) 0 else {
                    val keys = failures.filter { it.detail?.startsWith(UNREADABLE) == true }
                        .mapNotNullTo(HashSet()) { resourceKey(it.asset ?: return@mapNotNullTo null, it.resource ?: return@mapNotNullTo null) }
                    left.count { it in keys }
                }
                val onServer = ledger.filesOnServer().toSet()
                val assets = ledger.serverAssets()
                _status.update {
                    val now = left?.takeIf { _ -> it.progress?.counted != true }
                    it.copy(
                        known = true, waiting = now?.size ?: it.waiting, unreadable = if (now != null) shut else it.unreadable,
                        failures = failures, lastReached = ledger.lastReached(), unreachable = ledger.unreachable(),
                        onServer = onServer, serverAssets = assets,
                    )
                }
            }
        }
    }

    private companion object {
        val MARKS_EVERY = 5.seconds
    }
}
