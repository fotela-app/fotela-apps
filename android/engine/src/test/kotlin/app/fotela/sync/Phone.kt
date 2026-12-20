package app.fotela.sync

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.random.Random

/** A phone's photos in memory. */
class Phone : PhoneFiles {
    private val files = LinkedHashMap<String, Pair<PhoneFile, ByteArray>>()
    val opened = AtomicInteger()
    var withoutPlaces = false

    /** Runs on each listing, before it: the phone changes while a run goes. */
    var onList: (Int) -> Unit = {}
    private var lists = 0

    fun add(
        id: String,
        bytes: ByteArray = picture(id.hashCode()),
        taken: Instant = Instant.parse("2026-12-01T10:00:00Z"),
        folder: String = "Camera",
        state: String = "1",
    ): PhoneFile {
        val file = PhoneFile(id, state, "$id.jpg", taken, folder)
        synchronized(files) { files[id] = file to bytes }
        return file
    }

    fun remove(id: String) = synchronized(files) { files.remove(id) }

    override suspend fun list(): List<PhoneFile> {
        onList(++lists)
        return synchronized(files) { files.values.map { it.first }.sortedByDescending { it.taken } }
    }

    override fun open(file: PhoneFile): InputStream {
        opened.incrementAndGet()
        if (withoutPlaces) throw OriginalsRefused()
        val (_, bytes) = synchronized(files) { files[file.asset] } ?: throw FileNotFoundException(file.asset)
        return ByteArrayInputStream(bytes)
    }

    companion object {
        /** A JPEG no other seed gives; noise, so its size follows its edge. */
        fun picture(seed: Int, edge: Int = 32): ByteArray {
            val random = Random(seed)
            val image = BufferedImage(edge, edge, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until edge) for (x in 0 until edge) image.setRGB(x, y, random.nextInt())
            return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
        }
    }
}
