package app.fotela.library

import app.fotela.server.Server
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An original to fetch: where the server has it, and the name it gives it. */
data class Wanted(val path: String, val name: String)

/**
 * Fetches originals into [folder] to give them to another app. Whatever was in [folder] before is
 * removed when a fetch begins, and not after: the app that was given the files may still read them.
 */
class Originals(private val server: Server, private val folder: File) {
    /** The first file that could not be fetched, and why. */
    class Failure(val name: String, val problem: IOException)

    /** The files that were fetched, in the order they were asked for, and the first failure if there was one. */
    class Result(val files: List<File>, val failure: Failure?)

    /**
     * Fetches [files], four at a time and in the order given. After the first failure none is
     * begun; those running finish. [onFetched] is told how many are there, from any thread. When
     * the caller cancels, what was fetched is removed.
     */
    suspend fun fetch(files: List<Wanted>, onFetched: (Int) -> Unit): Result = oneAtATime.withLock { begin(files, onFetched) }

    private suspend fun begin(files: List<Wanted>, onFetched: (Int) -> Unit): Result = withContext(Dispatchers.IO) {
        clear()
        val fetched = arrayOfNulls<File>(files.size)
        val next = AtomicInteger(0)
        val count = AtomicInteger(0)
        val stop = AtomicBoolean(false)
        var failure: Failure? = null
        try {
            coroutineScope {
                repeat(minOf(PARALLEL, files.size)) {
                    launch {
                        while (!stop.get()) {
                            val at = next.getAndIncrement()
                            if (at >= files.size) break
                            try {
                                fetched[at] = one(at, files[at])
                                onFetched(count.incrementAndGet())
                            } catch (e: IOException) {
                                synchronized(stop) {
                                    if (failure == null) failure = Failure(files[at].name, e)
                                }
                                stop.set(true)
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            clear()
            throw e
        }
        Result(fetched.filterNotNull(), failure)
    }

    private fun clear() {
        folder.listFiles()?.forEach { it.deleteRecursively() }
        folder.mkdirs()
    }

    /** Into a folder of its own, so that two photos of one name both arrive. */
    private suspend fun one(at: Int, wanted: Wanted): File {
        val directory = File(folder, at.toString()).apply { mkdirs() }
        val file = File(directory, safeName(wanted.name))
        try {
            server.download(wanted.path, file)
        } catch (e: Throwable) {
            directory.deleteRecursively()
            throw e
        }
        return file
    }

    companion object {
        private const val PARALLEL = 4

        /** In bytes of UTF-8. Android's file systems take 255, which 85 Chinese characters fill. */
        private const val LONGEST = 200

        /** One that was cancelled removes its files, which must not be the next one's. */
        private val oneAtATime = Mutex()

        /**
         * The server's name for a file is not trusted: it becomes a single name that stays in the
         * folder it is put in, at most [LONGEST] bytes, its extension kept.
         */
        fun safeName(name: String): String {
            val plain = name.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }.joinToString("")
            if (plain.isEmpty() || plain == "." || plain == "..") return "photo"
            if (plain.encodeToByteArray().size <= LONGEST) return plain
            val dot = plain.lastIndexOf('.')
            val extension = if (dot > 0 && plain.length - dot <= MOST_EXTENSION) plain.substring(dot) else ""
            val room = LONGEST - extension.encodeToByteArray().size
            var end = 0
            var bytes = 0
            while (end < plain.length) {
                val next = end + Character.charCount(plain.codePointAt(end))
                bytes += plain.substring(end, next).encodeToByteArray().size
                if (bytes > room) break
                end = next
            }
            return plain.substring(0, end) + extension
        }

        private const val MOST_EXTENSION = 16
    }
}
