package app.fotela.sync

import java.io.InputStream
import java.time.Instant
import uniffi.fotela_app_core.resourceKey

/** One photo or video on the phone, as it is now. */
data class PhoneFile(
    /** Which photo: stays the same when the file is changed in place. */
    val asset: String,
    /** Which state of its file: changes whenever the file does, so a changed file is sent too. */
    val resource: String,
    val name: String,
    val taken: Instant,
    val folder: String,
) {
    /** What the event log knows this file by. */
    val key: String by lazy { resourceKey(asset, resource) }
}

/** The phone's photos. On Android this is the MediaStore. */
interface PhoneFiles {
    /** Every photo and video the app may see, newest first. */
    suspend fun list(): List<PhoneFile>

    /**
     * The file's own bytes, unchanged by the system. Throws [java.io.FileNotFoundException] when
     * it is gone, [OriginalsRefused] when only an altered copy could be had, and no exception that
     * is not an [java.io.IOException].
     */
    fun open(file: PhoneFile): InputStream
}

/** The system gives the app photos only with their location taken out. Nothing is sent like that. */
class OriginalsRefused : java.io.IOException("the app may not read where photos were taken")

/** What the person chose to sync, and where to. */
data class SyncChoice(
    /** The library's slug on the server. */
    val library: String,
    /** When sync was set up. */
    val since: Instant,
    /** Also what was taken before [since]. */
    val everything: Boolean,
    /** The folders to send from. */
    val folders: Set<String>,
) {
    fun wants(file: PhoneFile) = file.folder in folders && (everything || file.taken > since)
}
