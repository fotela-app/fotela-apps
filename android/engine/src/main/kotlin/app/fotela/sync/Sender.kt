package app.fotela.sync

import app.fotela.server.RedirectException
import app.fotela.server.Server
import app.fotela.server.ServerException
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import uniffi.fotela_app_core.ContentHasher
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.hasPath
import uniffi.fotela_app_core.hasRequestBody
import uniffi.fotela_app_core.readHasAnswer
import uniffi.fotela_app_core.readUploadAnswer
import uniffi.fotela_app_core.uploadHeaders
import uniffi.fotela_app_core.uploadPath

/** Why nothing is sent for now though photos wait. It goes away by itself, and sending goes on. */
enum class Hold { NoNetwork, WaitingForWifi, BatterySaver, Hot }

/** How a run ended. */
sealed interface End {
    /** Everything wanted was looked at. [left] files could not be sent; the event log says why. */
    data class Done(val left: Int) : End

    /** The server asks this phone to log in again. */
    data object LogInAgain : End

    /** Only copies without their location could be had, and those are never sent. */
    data object OriginalsRefused : End

    /** The server has no room for the next file. */
    data object NoSpace : End

    /** The server does not take photos from this account, or not at this address. */
    data class Refused(val why: IOException) : End

    /** Something on the phone itself stopped it, as when its storage is full. To be tried again. */
    data class Broken(val why: Exception) : End
}

/** A run as it goes, for the screen and the notification. */
data class Progress(
    /** Files still to be sent or checked, once [counted]. */
    val waiting: Int = 0,
    /** Uploads going now. */
    val sending: Int = 0,
    /** Files that reached the server, or were found there, in this run. */
    val done: Int = 0,
    val sentBytes: Long = 0,
    val hold: Hold? = null,
    /** The server does not answer; it is asked again every half minute. */
    val serverSilent: Boolean = false,
    /** False before the first look at the phone, and while something holds: new photos are not seen then. */
    val counted: Boolean = false,
)

/**
 * Sends the phone's photos. It lists what is wanted, hashes each file, asks the server what it
 * lacks and sends that, several at a time. What was done is known only from the event log, so a
 * run may end at any moment, by the person, the system or a crash, and the next one goes on.
 *
 * Whoever runs it (the open app, or a job of the system) starts it and cancels it, and nothing
 * else: two runs never send at once.
 */
class Sender(
    private val files: PhoneFiles,
    private val server: Server,
    private val choice: SyncChoice,
    private val log: EventLog,
    private val unfinished: Unfinished,
    private val hold: Flow<Hold?> = flowOf(null),
    /** Between two tries while the server does not answer. */
    private val askAgain: Duration = 30.seconds,
    /** Files from this size on go up in a way that can go on after a cut. */
    private val resumableFrom: Long = 8L * 1024 * 1024,
) {
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    /** Ends the run, from however deep. */
    private class Stop(val end: End) : Exception(null, null, false, false)

    /** The phone's file, not the network, is why an upload broke off. */
    private class Unreadable(cause: IOException) : IOException(cause)

    /** Where this run sends to. An upload begun for another library is not gone on with. */
    private val to = "${server.base}#${choice.library}"

    private fun begun(file: PhoneFile) = unfinished[file.key]?.takeIf { it.to == to }

    private class Hashed(val file: PhoneFile, val hash: String, val length: Long)

    /** What one run has learned and the next starts without. */
    private class Run(val who: String) {
        /** Failed too often, or could not be read: not tried again in this run. */
        val givenUp: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val tries = ConcurrentHashMap<String, Int>()

        /** Whether the log already says that the server does not answer. */
        @Volatile var silent = false
    }

    /**
     * Sends until nothing is left or it cannot go on. [who] is the name in the event log. While
     * there is a [hold] nothing is sent, uploads under way included, and it goes on afterwards.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run(who: String): End = one.withLock {
        val run = Run(who)
        _progress.value = Progress()
        try {
            hold.distinctUntilChanged().transformLatest { held ->
                // Whether the server answers is not known any more: nobody asks it while something holds.
                _progress.update { it.copy(hold = held, sending = 0, serverSilent = false, counted = false) }
                if (held == null) emit(withContext(Dispatchers.IO) { sendAll(run) })
            }.first()
        } finally {
            _progress.update { it.copy(sending = 0) }
        }
    }

    private suspend fun sendAll(run: Run): End = try {
        var end: End? = null
        while (end == null) end = round(run)
        end
    } catch (stop: Stop) {
        stop.end
    }

    /** One look at the phone, and the first files of what is wanted. The end when nothing is. */
    private suspend fun round(run: Run): End? {
        val ledger = log.ledger()
        if (ledger.needsLogin() != null) return End.LogInAgain
        run.silent = ledger.unreachable() != null
        val chosen = files.list().filter(choice::wants).associateBy { it.key }
        val wanted = ledger.wantedAmong(chosen.keys.toList()).filter { it !in run.givenUp }
        unfinished.keepOnly(wanted.toSet())
        _progress.update { it.copy(waiting = wanted.size, counted = true) }
        if (wanted.isEmpty()) return End.Done(run.givenUp.size)

        // A round is short, so a photo taken meanwhile is sent in the next one.
        var group = mutableListOf<Hashed>()
        for (key in wanted.take(ROUND)) {
            val hashed = hash(run, chosen.getValue(key)) ?: continue
            // The same bytes twice on the phone: the second is found on the server next round.
            if (group.any { it.hash == hashed.hash }) continue
            group += hashed
            if (group.size >= GROUP_FILES || group.sumOf { it.length } >= GROUP_BYTES) {
                send(run, group)
                group = mutableListOf()
            }
        }
        if (group.isNotEmpty()) send(run, group)
        return null
    }

    private suspend fun hash(run: Run, file: PhoneFile): Hashed? {
        unfinished[file.key]?.let { return Hashed(file, it.hash, it.length) }
        return try {
            ContentHasher().use { hasher ->
                var length = 0L
                runInterruptible(Dispatchers.IO) {
                    files.open(file).use { input ->
                        input.chunks { buffer, n ->
                            hasher.update(if (n == buffer.size) buffer else buffer.copyOf(n))
                            length += n
                        }
                    }
                }
                Hashed(file, hasher.finish(), length)
            }
        } catch (_: OriginalsRefused) {
            throw Stop(End.OriginalsRefused)
        } catch (e: IOException) {
            giveUp(run, file, "$UNREADABLE: ${e.message}")
            null
        }
    }

    /** Asks the server what it lacks of [group], and sends that. */
    private suspend fun send(run: Run, group: List<Hashed>) {
        val answer = asking(run) {
            readHasAnswer(server.post(hasPath(choice.library), hasRequestBody(group.map { it.hash })))
        }
        val lacking = (answer.missing + answer.trashed).toSet()
        val purged = answer.purged.toSet()
        coroutineScope {
            val places = Semaphore(PARALLEL)
            for (item in group) {
                when (item.hash) {
                    in purged -> {
                        log.add(
                            run.who, EventKind.FAILED, item.file, outcome = "skipped", isFinal = true,
                            detail = PURGED,
                        )
                        _progress.update { it.copy(waiting = it.waiting - 1) }
                    }
                    !in lacking -> {
                        log.add(
                            run.who, EventKind.PRESENT, item.file, assetId = answer.found[item.hash],
                            detail = "the server has it (checked with has)",
                        )
                        arrived(item.file)
                    }
                    else -> launch { places.withPermit { upload(run, item) } }
                }
            }
        }
    }

    private fun arrived(file: PhoneFile) {
        unfinished[file.key] = null
        _progress.update { it.copy(waiting = it.waiting - 1, done = it.done + 1) }
    }

    private fun giveUp(run: Run, file: PhoneFile, why: String, job: String? = null, e: ServerException? = null) {
        run.givenUp += file.key
        unfinished[file.key] = null
        log.add(
            run.who, EventKind.FAILED, file, isFinal = true, detail = why, job = job,
            outcome = e?.outcome, code = e?.code,
        )
        _progress.update { it.copy(waiting = it.waiting - 1) }
    }

    /** Sends one file, trying again after a cut, until there is an answer about the file itself. */
    private suspend fun upload(run: Run, item: Hashed) {
        while (true) {
            val job = "up-${UUID.randomUUID()}"
            log.add(run.who, EventKind.QUEUED, item.file, job = job)
            _progress.update { it.copy(sending = it.sending + 1) }
            val moved = AtomicLong()
            try {
                val response = transfer(item, moved)
                if (response == null) {
                    // It had arrived whole and only the answer was lost: `has` finds it next round.
                    log.add(run.who, EventKind.CANCELLED, item.file, job = job, detail = "already received")
                    return
                }
                val outcome = response.header("Fotela-Outcome")
                // Something between can say "fine" in the server's place. Believed, the photo would never be sent.
                if (outcome !in ARRIVED) throw IOException("the answer to the upload is not fotela's")
                val answer = readUploadAnswer(response.headers.toMap())
                log.add(
                    run.who, EventKind.SENT, item.file, outcome = outcome,
                    assetId = answer.assetId, isFinal = true, serverDate = response.header("Date"), job = job,
                )
                return arrived(item.file)
            } catch (e: CancellationException) {
                log.add(run.who, EventKind.CANCELLED, item.file, job = job)
                throw e
            } catch (_: OriginalsRefused) {
                log.add(run.who, EventKind.CANCELLED, item.file, job = job)
                throw Stop(End.OriginalsRefused)
            } catch (e: Unreadable) {
                return giveUp(run, item.file, "$UNREADABLE: ${e.cause?.message}", job)
            } catch (e: ServerException) {
                if (e.needsLogin) {
                    log.add(run.who, EventKind.FAILED, item.file, isFinal = false, job = job, detail = e.message, code = e.code)
                    logInAgain(run, e)
                }
                when (e.status) {
                    // Says nothing about the file.
                    429, 503 -> {
                        log.add(run.who, EventKind.CANCELLED, item.file, job = job, detail = e.message)
                        delay(e.retryAfterSeconds?.seconds ?: askAgain)
                    }
                    507 -> {
                        log.add(run.who, EventKind.CANCELLED, item.file, job = job, detail = e.message)
                        throw Stop(End.NoSpace)
                    }
                    // The upload is not there any more, or not where this phone thought: ask again.
                    404, 409, 410 -> {
                        log.add(run.who, EventKind.FAILED, item.file, isFinal = false, job = job, detail = e.message, code = e.code)
                        if (e.status != 409) unfinished[item.file.key] = null
                        if (again(run, item.file)) continue
                        return giveUp(run, item.file, e.message.orEmpty(), job, e)
                    }
                    else -> {
                        // fotela's own word on the file counts in the log for good, three times at most.
                        val final = e.outcome != null || e.status == 413 || e.code == "hash_mismatch"
                        if (final || !again(run, item.file)) return giveUp(run, item.file, e.message.orEmpty(), job, e)
                        log.add(run.who, EventKind.FAILED, item.file, isFinal = false, job = job, detail = e.message, code = e.code)
                        delay(askAgain)
                    }
                }
            } catch (e: RedirectException) {
                log.add(run.who, EventKind.CANCELLED, item.file, job = job, detail = e.message)
                throw Stop(End.Refused(e))
            } catch (e: IOException) {
                log.add(run.who, EventKind.FAILED, item.file, isFinal = false, job = job, detail = e.message ?: e.javaClass.simpleName)
                // A cut that got somewhere costs no try: a large file on a poor network arrives.
                if (moved.get() >= resumableFrom && begun(item.file) != null) run.tries.remove(item.file.key)
                asking(run) { server.get("api/v1") }
                if (!again(run, item.file)) return giveUp(run, item.file, e.message ?: e.javaClass.simpleName, job)
            } finally {
                _progress.update { it.copy(sending = maxOf(0, it.sending - 1)) }
            }
        }
    }

    /** Whether the file has a try left in this run. */
    private fun again(run: Run, file: PhoneFile) = run.tries.merge(file.key, 1, Int::plus)!! < TRIES

    /** The bytes of one file on their way. Null when the server had all of them already. */
    private suspend fun transfer(item: Hashed, moved: AtomicLong): Response? {
        val headers = uploadHeaders(item.file.name, null)
        fun create(path: String) = server.request(path).apply {
            headers.forEach { header(it.name, it.value) }
            header("Fotela-Content-Hash", item.hash)
        }
        val path = uploadPath(choice.library)
        if (item.length < resumableFrom) {
            return sent(create(path).post(body(item, 0, moved)).build())
        }
        val begun = begun(item.file)
        val (location, offset) = if (begun == null) {
            // Begun empty, so the server's address for it is known before the first byte is sent.
            val made = sent(create(path).header("Upload-Complete", "?0").post(ByteArray(0).toRequestBody()).build())
            val at = made.header("Location")?.let(server.base::resolve)?.encodedPath
                ?: throw IOException("the server did not say where the upload goes on")
            unfinished[item.file.key] = Unfinished.Upload(at, item.hash, item.length, to)
            at to 0L
        } else {
            val state = sent(server.request(begun.location).head().build())
            if (state.header("Upload-Complete") == "?1") {
                unfinished[item.file.key] = null
                return null
            }
            begun.location to (state.header("Upload-Offset")?.toLongOrNull() ?: throw IOException("no Upload-Offset"))
        }
        return sent(
            server.request(location)
                .header("Upload-Offset", offset.toString())
                .header("Upload-Complete", "?1")
                .header("Content-Type", "application/partial-upload")
                .patch(body(item, offset, moved))
                .build(),
        )
    }

    /** The answer's headers; what is in its body, they say as well. */
    private suspend fun sent(request: okhttp3.Request): Response = server.send(request, server.uploads).also { it.close() }

    private fun body(item: Hashed, from: Long, moved: AtomicLong) = object : RequestBody() {
        override fun contentType() = null
        override fun contentLength() = item.length - from

        // A second try starts with asking the server how far the first one came.
        override fun isOneShot() = true

        override fun writeTo(sink: BufferedSink) {
            reading { files.open(item.file) }.use { input ->
                var left = contentLength()
                val buffer = ByteArray(BUFFER)
                var skip = from
                while (skip > 0) skip -= reading { input.some(buffer, skip) }
                while (left > 0) {
                    val n = reading { input.some(buffer, left) }
                    sink.write(buffer, 0, n)
                    left -= n
                    moved.addAndGet(n.toLong())
                    _progress.update { p -> p.copy(sentBytes = p.sentBytes + n) }
                }
            }
        }
    }

    /**
     * Asks the server something that is not about one file, again and again while it does not
     * answer. The log gets one line when it falls silent and one when it answers again.
     */
    private suspend fun <T> asking(run: Run, question: suspend () -> T): T {
        while (true) {
            val wait = try {
                val answer = question()
                if (run.silent) log.add(run.who, EventKind.REACHABLE)
                run.silent = false
                _progress.update { it.copy(serverSilent = false) }
                return answer
            } catch (e: ServerException) {
                if (e.needsLogin) logInAgain(run, e)
                if (!e.passing) throw Stop(End.Refused(e))
                silent(run, e)
                e.retryAfterSeconds?.seconds ?: askAgain
            } catch (e: RedirectException) {
                throw Stop(End.Refused(e))
            } catch (e: IOException) {
                silent(run, e)
                askAgain
            } catch (_: CoreException.Invalid) {
                silent(run, IOException(NOT_FOTELA))
                askAgain
            }
            delay(wait)
        }
    }

    @Synchronized
    private fun silent(run: Run, e: IOException) {
        if (!run.silent) log.add(run.who, EventKind.UNREACHABLE, detail = e.message ?: e.javaClass.simpleName)
        run.silent = true
        _progress.update { it.copy(serverSilent = true) }
    }

    @Synchronized
    private fun logInAgain(run: Run, e: ServerException): Nothing {
        log.refused(run.who, e.code)
        throw Stop(End.LogInAgain)
    }

    private companion object {
        /** One run at a time in this process, whoever starts it. */
        val one = Mutex()

        const val PARALLEL = 4
        const val ROUND = 200

        /** Files read before the server is asked about them: few, so the first is sent soon. */
        const val GROUP_FILES = 10
        const val GROUP_BYTES = 200_000_000L

        /** Tries per run of a file that fails while the server answers. */
        const val TRIES = 3
        const val BUFFER = 64 * 1024

        /** What fotela says of an upload that it has now, whole. */
        val ARRIVED = setOf("imported", "duplicate", "held")

        /** Tells a failure of the phone's file from one of the network. */
        inline fun <T> reading(read: () -> T): T = try {
            read()
        } catch (e: OriginalsRefused) {
            throw e
        } catch (e: IOException) {
            throw Unreadable(e)
        }

        fun InputStream.some(buffer: ByteArray, most: Long): Int {
            val n = read(buffer, 0, minOf(most, buffer.size.toLong()).toInt())
            if (n < 0) throw IOException("the file became shorter while it was sent")
            return n
        }

        inline fun InputStream.chunks(take: (ByteArray, Int) -> Unit) {
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = read(buffer)
                if (n < 0) return
                take(buffer, n)
            }
        }
    }
}

/** How the event log says that a photo was not sent because the server deleted it for good. */
const val PURGED = "deleted for good on the server"

/** Why a server counts as silent though there was an answer. */
const val NOT_FOTELA = "something else answers at the server's address"

/** What the event log's line begins with when the phone did not give out a photo's file. */
const val UNREADABLE = "could not read the original"
