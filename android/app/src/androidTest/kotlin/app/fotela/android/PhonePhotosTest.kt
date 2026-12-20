package app.fotela.android

import android.graphics.Bitmap
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.PhonePhotos
import app.fotela.sync.OriginalsRefused
import app.fotela.sync.PhotoAccess
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Runs in name order: a permission cannot be taken back without killing the app, so the test of what is refused comes first. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PhonePhotosTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val photos = PhonePhotos(context)
    private val made = File(context.getExternalFilesDir(null), "photos-test").apply { mkdirs() }
    private val shared = "/sdcard/DCIM/FotelaTest"

    @Before fun start() {
        shell("rm -rf $shared")
    }

    @After fun clean() {
        shell("rm -rf $shared")
        scan()
        made.deleteRecursively()
    }

    @Test
    fun a_photo_is_listed_only_with_access_and_opens_only_with_the_location_permission() = runBlocking<Unit> {
        // A grant given before the test would hide what the app does without it.
        assertFalse("the test needs the app to start without ACCESS_MEDIA_LOCATION, so uninstall the app first", photos.givesLocations())
        assertEquals("the test needs the app to start without access to photos, so uninstall the app first", PhotoAccess.None, photos.access())
        val first = write("a.jpg", 40, 20, "2001:02:03 12:00:00", orientation = ExifInterface.ORIENTATION_ROTATE_90)
        put("a.jpg")
        assertEquals(emptyList<PhonePhoto>(), photos.photos())
        assertEquals(emptyList<Any>(), photos.list())

        grant("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        assertEquals(PhotoAccess.All, photos.access())
        val listed = ours().single()
        assertEquals("a.jpg", listed.file.name)
        assertEquals("FotelaTest", listed.folderName)

        try {
            photos.open(listed.file).close()
            fail("the photo opened without the location permission")
        } catch (_: OriginalsRefused) {
        }

        grant("android.permission.ACCESS_MEDIA_LOCATION")
        assertTrue(photos.givesLocations())
        val bytes = photos.open(listed.file).use { it.readBytes() }
        assertArrayEquals("the bytes are not the file's own", first.readBytes(), bytes)
        assertTrue("the place is gone", ExifInterface(bytes.inputStream()).getLatLong(FloatArray(2)))

        val other = listed.file.copy(asset = listed.file.asset.replaceBefore(':', "no-such-version"))
        try {
            photos.open(other).close()
            fail("an asset of another version opened")
        } catch (_: FileNotFoundException) {
        }

        write("a.jpg", 60, 30, "2001:02:03 12:00:00")
        put("a.jpg")
        val rewritten = ours().single()
        assertEquals(listed.file.asset, rewritten.file.asset)
        assertNotEquals(listed.file.resource, rewritten.file.resource)

        shell("rm $shared/a.jpg")
        scan()
        waitFor("the photo to leave the MediaStore") { ours().isEmpty() }
        try {
            photos.open(rewritten.file).close()
            fail("a deleted photo opened")
        } catch (_: FileNotFoundException) {
        }
    }

    @Test
    fun sizes_are_as_shown_the_date_is_the_exif_one_and_newest_is_first() = runBlocking<Unit> {
        grant("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        write("older.jpg", 40, 20, "2001:02:03 12:00:00", orientation = ExifInterface.ORIENTATION_ROTATE_90)
        write("newer.jpg", 30, 10, "2005:06:07 12:00:00")
        put("older.jpg")
        put("newer.jpg")

        val listed = ours()
        assertEquals(listOf("newer.jpg", "older.jpg"), listed.map { it.file.name })
        val older = listed[1]
        assertEquals(20, older.width)
        assertEquals(40, older.height)
        assertFalse(older.video)
        assertEquals("image/jpeg", older.mime)
        assertEquals(30, listed[0].width)
        val day = older.file.taken.atZone(ZoneId.systemDefault()).toLocalDate()
        assertEquals(LocalDate.of(2001, 2, 3), day)

        val began = System.nanoTime()
        val all = photos.photos()
        Log.i("PhonePhotosTest", "photos() gave ${all.size} items in ${(System.nanoTime() - began) / 1_000_000} ms")
    }

    @Test
    fun adding_a_photo_gives_one_value_and_collecting_alone_gives_none() = runBlocking<Unit> {
        var values = 0
        val job = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { photos.changes.collect { values++ } }
        delay(2_000)
        assertEquals("collecting gave a value", 0, values)

        write("c.jpg", 20, 20, "2003:03:03 12:00:00")
        put("c.jpg")
        delay(3_000)
        job.cancel()
        assertEquals(1, values)
    }

    /** The photos of this test, among any others on the phone. */
    private suspend fun ours() = photos.photos().filter { it.folderName == "FotelaTest" }

    private fun write(name: String, width: Int, height: Int, taken: String, orientation: Int? = null): File {
        val file = File(made, name)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF000000.toInt() + width * 4096 + height) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, taken)
            setAttribute(ExifInterface.TAG_DATETIME, taken)
            setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, taken)
            // Without the offset and the other dates the media scanner leaves the date taken empty.
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+00:00")
            orientation?.let { setAttribute(ExifInterface.TAG_ORIENTATION, it.toString()) }
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "51/1,30/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "0/1,7/1,12/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "W")
            saveAttributes()
        }
        return file
    }

    /** Copies the file where the media scanner reads it as another app's photo, and waits for its row. */
    private fun put(name: String) {
        val size = File(made, name).length()
        shell("mkdir -p $shared")
        val copied = shell("cp ${File(made, name).path} $shared/$name")
        scan()
        waitFor("$name to reach the MediaStore (cp said '$copied', the rows are '${rows()}')") { rows().lines().any { it.contains("/FotelaTest/$name,") && it.contains("_size=$size") } }
    }

    /** The command line is split at spaces without quotes, so the rows are filtered here, not by a where. */
    private fun rows() = shell("content query --uri content://media/external/file --projection _data:_size").lines().filter { "/FotelaTest/" in it }.joinToString("\n")

    private fun scan() {
        shell("content call --uri content://media --method scan_volume --arg external_primary")
    }

    private fun waitFor(what: String, ready: suspend () -> Boolean) {
        val limit = System.currentTimeMillis() + 60_000
        while (!runBlocking { ready() }) {
            if (System.currentTimeMillis() > limit) fail("gave up waiting for $what")
            Thread.sleep(250)
        }
    }

    private fun grant(vararg permissions: String) {
        for (permission in permissions) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
    }

    /** The command's whole output: the call returns before the command is done. */
    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }
}
