package app.fotela.android.ui.photos

import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import app.fotela.android.data.PhonePhoto
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.pxOrElse
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The thumbnail Android keeps of a photo or video on the phone. Nothing is put in Coil's disk
 * cache: Android has its own.
 */
class PhoneThumbnailFetcher(private val photo: PhonePhoto, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val wanted = Size(options.size.width.pxOrElse { MAX_SIDE }.coerceIn(1, MAX_SIDE), options.size.height.pxOrElse { MAX_SIDE }.coerceIn(1, MAX_SIDE))
        val resolver = options.context.contentResolver
        val bitmap = cancellable { signal -> load(resolver, wanted, signal) }
        return ImageFetchResult(bitmap.asImage(shareable = true), isSampled = true, dataSource = DataSource.DISK)
    }

    private fun load(resolver: ContentResolver, wanted: Size, signal: CancellationSignal): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return resolver.loadThumbnail(photo.uri, wanted, signal)
        return before10(resolver, signal)
    }

    // Android 9 has only these, which give one size and no word on the orientation.
    @Suppress("DEPRECATION")
    private fun before10(resolver: ContentResolver, signal: CancellationSignal): Bitmap {
        val id = ContentUris.parseId(photo.uri)
        signal.setOnCancelListener {
            if (photo.video) MediaStore.Video.Thumbnails.cancelThumbnailRequest(resolver, id)
            else MediaStore.Images.Thumbnails.cancelThumbnailRequest(resolver, id)
        }
        val got = if (photo.video) MediaStore.Video.Thumbnails.getThumbnail(resolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        else MediaStore.Images.Thumbnails.getThumbnail(resolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        return got ?: throw IOException("Android has no thumbnail of ${photo.file.asset}")
    }

    class Factory : Fetcher.Factory<PhonePhoto> {
        override fun create(data: PhonePhoto, options: Options, imageLoader: ImageLoader): Fetcher = PhoneThumbnailFetcher(data, options)
    }

    companion object {
        /** The most that is asked of Android, in pixels. */
        const val MAX_SIDE = 360
    }
}

/** A photo changed in place has another resource, so it is read again. */
object PhoneThumbnailKeyer : Keyer<PhonePhoto> {
    override fun key(data: PhonePhoto, options: Options): String = "phone:${data.file.asset}:${data.file.resource}"
}

/** Runs [block] off the main thread, and tells Android to stop when the coroutine is cancelled, as when a tile leaves the screen. */
private suspend fun <T> cancellable(block: (CancellationSignal) -> T): T = coroutineScope {
    val signal = CancellationSignal()
    val watch = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            signal.cancel()
        }
    }
    try {
        withContext(Dispatchers.IO) { block(signal) }
    } finally {
        watch.cancel()
    }
}
