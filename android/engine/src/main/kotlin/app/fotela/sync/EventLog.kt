package app.fotela.sync

import app.fotela.account.Account
import java.io.File
import java.time.Instant
import uniffi.fotela_app_core.ContentHasher
import uniffi.fotela_app_core.Event
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.Ledger
import uniffi.fotela_app_core.appendEvent
import uniffi.fotela_app_core.readEvents

/**
 * The record of everything that happens to sync: lines only ever added to a file, from which the
 * core works out what is on the server, what failed and when the last photo arrived.
 */
class EventLog(private val now: () -> Instant = Instant::now, private val current: () -> File) {
    constructor(file: File) : this(current = { file })

    private val file get() = current()

    /** What the log says now. Reads the whole file. */
    fun ledger(): Ledger = Ledger(readEvents(file.path))

    /** The server refused this phone's token: said once, until a new login. */
    @Synchronized
    fun refused(who: String, code: String?) {
        if (ledger().use { it.needsLogin() } == null) add(who, EventKind.LOG_IN, "the server refused this phone's token", code)
    }

    fun add(who: String, kind: EventKind, detail: String? = null, code: String? = null) =
        appendEvent(file.path, Event(t = now(), who = who, kind = kind, detail = detail, code = code))

    fun add(
        who: String,
        kind: EventKind,
        about: PhoneFile,
        outcome: String? = null,
        assetId: String? = null,
        isFinal: Boolean? = null,
        serverDate: String? = null,
        detail: String? = null,
        job: String? = null,
        code: String? = null,
    ) = appendEvent(
        file.path,
        Event(
            t = now(), who = who, kind = kind, asset = about.asset, resource = about.resource, name = about.name,
            outcome = outcome, assetId = assetId, isFinal = isFinal, taken = about.taken, serverDate = serverDate,
            detail = detail, job = job, code = code,
        ),
    )
}

/**
 * One record for each login and library on each server, in [folder]. What one has says nothing
 * about another: with one record for all, a photo sent to the first would never be sent to the
 * second, also after the person chose another library to send to. Logging in again, or choosing
 * the same library again, finds its record.
 */
fun eventLogs(folder: File, account: () -> Account?) = EventLog(current = {
    val whose = account()?.let { "${it.server}\n${it.login}\n${it.library}" }
    val name = whose?.let { ContentHasher().use { h -> h.update(it.toByteArray()); h.finish() }.take(16) } ?: "nobody"
    folder.mkdirs()
    File(folder, "$name.jsonl")
})
