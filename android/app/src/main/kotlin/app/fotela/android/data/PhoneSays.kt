package app.fotela.android.data

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import app.fotela.android.background.Notices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What Android lets the app do while it is closed, beside seeing the photos. */
class PhoneSays(private val context: Context) {
    data class State(
        /** Whether the app can tell the person that sync has stopped. */
        val notices: Boolean,
        /** "No battery limits": Android does not hold the app back to save the battery. */
        val unlimited: Boolean,
    )

    private val _state = MutableStateFlow(now())
    val state: StateFlow<State> = _state

    /** Reads it again: Android does not say when it changes. */
    fun read() {
        _state.value = now()
    }

    /** Whether Android has a question of its own about notifications, and it is not answered with yes. */
    fun asksForNotices() = Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    private fun now(): State {
        val notices = context.getSystemService(NotificationManager::class.java)
        return State(
            // Either all of them may be off, or only those that matter here.
            notices.areNotificationsEnabled() &&
                notices.getNotificationChannel(Notices.ATTENTION)?.importance != NotificationManager.IMPORTANCE_NONE,
            context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
        )
    }
}
