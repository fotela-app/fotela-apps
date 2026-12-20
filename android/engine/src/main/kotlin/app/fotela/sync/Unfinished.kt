package app.fotela.sync

import java.io.File
import java.util.Properties

/**
 * The uploads that were begun and not finished: where the server keeps each, by the file's key. A
 * cut upload goes on from there, also after the app was ended. Losing this file costs only bytes
 * sent again.
 */
class Unfinished(private val file: File) {
    /** [to] is the server and library it was begun for: finished, it arrives there and nowhere else. */
    data class Upload(val location: String, val hash: String, val length: Long, val to: String)

    private val uploads = Properties()

    init {
        runCatching { if (file.exists()) file.inputStream().use(uploads::load) }.onFailure { uploads.clear() }
    }

    @Synchronized
    operator fun get(key: String): Upload? {
        val (length, hash, to, location) = uploads.getProperty(key)?.split(' ', limit = 4)?.takeIf { it.size == 4 } ?: return null
        return Upload(location, hash, length.toLongOrNull() ?: return null, to)
    }

    @Synchronized
    operator fun set(key: String, upload: Upload?) {
        if (upload == null) {
            if (uploads.remove(key) == null) return
        } else {
            uploads.setProperty(key, "${upload.length} ${upload.hash} ${upload.to} ${upload.location}")
        }
        val next = File(file.path + ".next")
        next.outputStream().use { uploads.store(it, null) }
        check(next.renameTo(file)) { "could not save the unfinished uploads" }
    }

    /** Forgets the uploads of files that are not waiting any more. */
    @Synchronized
    fun keepOnly(keys: Set<String>) {
        uploads.stringPropertyNames().filter { it !in keys }.forEach { set(it, null) }
    }
}
