package app.fotela.android

import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry

/** Photos put on the phone as another app's, in a folder under DCIM, and the permissions to see them. */
internal class SharedPhotos(private val folder: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The command's whole output: the call returns before the command is done. */
    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    /** The command line is split at spaces without quotes, so the rows are filtered here, not by a where. */
    fun rows() = shell("content query --uri content://media/external/file --projection _id:_data:_size").lines().filter { "/$folder/" in it }.joinToString("\n")

    fun scan() {
        if (Build.VERSION.SDK_INT >= 29) {
            shell("content call --uri content://media --method scan_volume --arg external_primary")
            return
        }
        // Android 9 has no scan of the whole phone to ask for: each file is named, and the rows of those gone are removed.
        val there = shell("ls /sdcard/DCIM/$folder").lines().filter { it.contains('.') && !it.startsWith("ls:") }.map { it.trim() }
        for (name in there) shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///storage/emulated/0/DCIM/$folder/$name")
        for (row in rows().lines().filter { it.isNotEmpty() }) {
            val (id, name) = Regex("_id=(\\d+), _data=.*/([^/]+), _size=").find(row)?.destructured ?: continue
            if (name !in there) shell("content delete --uri content://media/external/file/$id")
        }
    }

    fun allow() = grant(
        *if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO")
        else arrayOf("android.permission.READ_EXTERNAL_STORAGE"),
        *if (Build.VERSION.SDK_INT >= 34) arrayOf("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") else emptyArray(),
    )

    fun allowLocations() {
        if (Build.VERSION.SDK_INT >= 29) grant("android.permission.ACCESS_MEDIA_LOCATION")
    }

    private fun grant(vararg permissions: String) {
        for (permission in permissions) instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, permission)
    }
}
