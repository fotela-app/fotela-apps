package app.fotela.android.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import app.fotela.sync.OriginalsRefused
import app.fotela.sync.PhotoAccess
import app.fotela.sync.PhoneFile
import app.fotela.sync.PhoneFiles
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A photo or video as a screen draws it. */
data class PhonePhoto(
    val file: PhoneFile,
    val uri: Uri,
    val video: Boolean,
    val mime: String,
    /** As shown, with the orientation applied; 0 when not known. */
    val width: Int,
    val height: Int,
    /** Videos only. */
    val durationMs: Long?,
    val bytes: Long,
    /** False before Android 11. */
    val favourite: Boolean,
    val folderName: String,
)

/**
 * The phone's photos and videos, read from the MediaStore. The sender gets each file's own bytes or
 * a refusal, never a copy Android changed.
 */
class PhonePhotos(private val context: Context) : PhoneFiles {
    fun access(): PhotoAccess = when {
        Build.VERSION.SDK_INT >= 34 -> when {
            granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> PhotoAccess.All
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.Some
            else -> PhotoAccess.None
        }
        Build.VERSION.SDK_INT >= 33 -> {
            val images = granted(Manifest.permission.READ_MEDIA_IMAGES)
            val videos = granted(Manifest.permission.READ_MEDIA_VIDEO)
            if (images && videos) PhotoAccess.All else if (images || videos) PhotoAccess.Some else PhotoAccess.None
        }
        else -> if (granted(Manifest.permission.READ_EXTERNAL_STORAGE)) PhotoAccess.All else PhotoAccess.None
    }

    /** Whether Android gives the app photos with their location in them. */
    fun givesLocations(): Boolean =
        Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_MEDIA_LOCATION)

    /** Newest first. */
    suspend fun photos(): List<PhonePhoto> = withContext(Dispatchers.IO) {
        if (access() == PhotoAccess.None) return@withContext emptyList()
        val rows = ArrayList<Row>()
        for (volume in volumes()) {
            try {
                read(volume, rows)
            } catch (e: Exception) {
                // A card taken out while it is read is not a failure; any other volume's is.
                if (volume in volumes()) throw if (e is IOException) e else IOException(e)
            }
        }
        rows.sortWith(compareByDescending<Row> { it.taken }.thenByDescending { it.id })
        rows.map { it.photo }
    }

    override suspend fun list(): List<PhoneFile> = photos().map { it.file }

    override fun open(file: PhoneFile): InputStream {
        if (!givesLocations()) throw OriginalsRefused()
        try {
            val (version, volume, id) = parse(file.asset) ?: throw FileNotFoundException(file.asset)
            if (volume !in volumes() || versionOf(volume) != version) throw FileNotFoundException(file.asset)
            var uri = ContentUris.withAppendedId(MediaStore.Files.getContentUri(volume), id)
            if (Build.VERSION.SDK_INT >= 29) uri = MediaStore.setRequireOriginal(uri)
            val resolver = context.contentResolver
            val opened = if (Build.VERSION.SDK_INT >= 31) {
                val options = Bundle().apply { putBoolean(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT, true) }
                resolver.openTypedAssetFileDescriptor(uri, "*/*", options)
            } else {
                resolver.openAssetFileDescriptor(uri, "r")
            }
            return (opened ?: throw FileNotFoundException(file.asset)).createInputStream()
        } catch (e: IOException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnsupportedOperationException) {
            throw if (aboutLocation(e)) OriginalsRefused() else IOException(e)
        } catch (e: SecurityException) {
            throw if (aboutLocation(e)) OriginalsRefused() else IOException(e)
        } catch (e: RuntimeException) {
            throw IOException(e)
        }
    }

    /** Something in the phone's photos changed. Bursts come as one. */
    val changes: Flow<Unit> = callbackFlow {
        var pending: Job? = null
        // The observer is called on the main thread, which is also where [pending] is used.
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                pending?.cancel()
                pending = launch {
                    delay(BURST_MS)
                    trySend(Unit)
                }
            }
        }
        val resolver = context.contentResolver
        // Android 9 tells of a new photo under its own kind alone, the later ones under the files as well.
        for (kind in listOf(MediaStore.Files.getContentUri("external"), MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
            resolver.registerContentObserver(kind, true, observer)
        }
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    private class Row(val photo: PhonePhoto, val taken: Long, val id: Long)

    private fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun volumes(): Set<String> =
        if (Build.VERSION.SDK_INT >= 29) MediaStore.getExternalVolumeNames(context) else setOf("external")

    private fun versionOf(volume: String): String =
        if (Build.VERSION.SDK_INT >= 29) MediaStore.getVersion(context, volume) else MediaStore.getVersion(context)

    private fun aboutLocation(e: Exception): Boolean {
        val said = e.message.orEmpty()
        return said.contains("ACCESS_MEDIA_LOCATION") || said.contains("original", ignoreCase = true)
    }

    /** The volume's name has no colon, so the id and the volume are taken from the right. */
    private fun parse(asset: String): Triple<String, String, Long>? {
        val last = asset.lastIndexOf(':')
        val middle = asset.lastIndexOf(':', last - 1)
        if (middle < 1) return null
        val id = asset.substring(last + 1).toLongOrNull() ?: return null
        return Triple(asset.substring(0, middle), asset.substring(middle + 1, last), id)
    }

    private fun read(volume: String, into: ArrayList<Row>) {
        val version = versionOf(volume)
        val files = MediaStore.Files.getContentUri(volume)
        val images = MediaStore.Images.Media.getContentUri(volume)
        val videos = MediaStore.Video.Media.getContentUri(volume)
        val columns = ArrayList(
            listOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.Images.ImageColumns.DATE_TAKEN, MediaStore.Images.ImageColumns.ORIENTATION,
                MediaStore.Images.ImageColumns.BUCKET_ID, MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME,
                MediaStore.Video.VideoColumns.DURATION,
            ),
        )
        if (Build.VERSION.SDK_INT >= 29) columns += MediaStore.MediaColumns.RELATIVE_PATH
        if (Build.VERSION.SDK_INT >= 30) columns += MediaStore.MediaColumns.IS_FAVORITE
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val arguments = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val cursor = try {
            context.contentResolver.query(files, columns.toTypedArray(), selection, arguments, null)
        } catch (e: RuntimeException) {
            throw IOException("could not read the phone's photos", e)
        } ?: throw IOException("the phone's photos did not answer")
        cursor.use {
            val id = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mime = it.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val size = it.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modified = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val added = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val width = it.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val height = it.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            val type = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val taken = it.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.DATE_TAKEN)
            val orientation = it.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.ORIENTATION)
            val bucket = it.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.BUCKET_ID)
            val bucketName = it.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME)
            val duration = it.getColumnIndexOrThrow(MediaStore.Video.VideoColumns.DURATION)
            val path = if (Build.VERSION.SDK_INT >= 29) it.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH) else -1
            val favourite = if (Build.VERSION.SDK_INT >= 30) it.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_FAVORITE) else -1
            into.ensureCapacity(into.size + it.count)
            while (it.moveToNext()) {
                val rowId = it.getLong(id)
                val isVideo = it.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val bytes = it.getLong(size)
                val takenMs = it.getLong(taken).takeIf { ms -> ms > 0 } ?: (it.getLong(added) * 1000)
                val turned = it.getInt(orientation).let { degrees -> degrees == 90 || degrees == 270 }
                val folderName = it.getString(bucketName)?.takeIf { n -> n.isNotEmpty() }
                    ?: (if (path >= 0) it.getString(path) else null)
                        ?.trimEnd('/')?.substringAfterLast('/')?.takeIf { n -> n.isNotEmpty() }
                    ?: volume
                val asset = "$version:$volume:$rowId"
                val file = PhoneFile(
                    asset = asset,
                    resource = "$bytes:${it.getLong(modified)}",
                    name = it.getString(name).orEmpty(),
                    taken = Instant.ofEpochMilli(takenMs),
                    folder = it.getLong(bucket).toString(),
                )
                val w = it.getInt(width)
                val h = it.getInt(height)
                val photo = PhonePhoto(
                    file = file,
                    uri = ContentUris.withAppendedId(if (isVideo) videos else images, rowId),
                    video = isVideo,
                    mime = it.getString(mime).orEmpty(),
                    width = if (turned) h else w,
                    height = if (turned) w else h,
                    durationMs = if (isVideo && !it.isNull(duration)) it.getLong(duration) else null,
                    bytes = bytes,
                    favourite = favourite >= 0 && it.getInt(favourite) != 0,
                    folderName = folderName,
                )
                into.add(Row(photo, takenMs, rowId))
            }
        }
    }

    companion object {
        private const val BURST_MS = 500L

        /** The permissions to ask for on this Android version. */
        fun toAsk(): Array<String> = buildList {
            when {
                Build.VERSION.SDK_INT >= 34 -> {
                    add(Manifest.permission.READ_MEDIA_IMAGES)
                    add(Manifest.permission.READ_MEDIA_VIDEO)
                    add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
                Build.VERSION.SDK_INT >= 33 -> {
                    add(Manifest.permission.READ_MEDIA_IMAGES)
                    add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                else -> add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }.toTypedArray()
    }
}
