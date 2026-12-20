package app.fotela.android.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import app.fotela.android.MainActivity
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.sync.Hold
import app.fotela.sync.SyncStatus
import java.text.NumberFormat
import java.time.Instant

/** The three notifications: photos are being sent, none could be for a day, and sync has stopped. */
class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(SENDING, context.getString(R.string.notice_channel_sending), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ATTENTION, context.getString(R.string.notice_channel_attention), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    private fun count(n: Int) = NumberFormat.getIntegerInstance().format(n)

    private fun photos(id: Int, n: Int) = context.resources.getQuantityString(id, n, count(n))

    private fun notice(channel: String, title: String, text: String, open: PendingIntent = open()) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notice).setColor(context.getColor(R.color.notice))
            .setContentTitle(title).setContentText(text).setContentIntent(open)

    private fun open(action: String = Intent.ACTION_MAIN) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    /** How far the sending is, with Pause. */
    fun sending(status: SyncStatus): Notification {
        val run = status.progress
        val left = status.waiting
        val done = run?.done ?: 0
        val title = when {
            run?.serverSilent == true -> context.getString(R.string.sync_silent)
            run?.hold == Hold.NoNetwork -> context.getString(R.string.sync_waiting_network)
            run?.hold == Hold.WaitingForWifi -> context.getString(R.string.sync_waiting_wifi)
            run?.hold == Hold.BatterySaver -> context.getString(R.string.sync_battery_saver)
            run?.hold == Hold.Hot -> context.getString(R.string.sync_hot)
            run == null || left == 0 -> context.getString(R.string.sync_checking)
            else -> photos(R.plurals.notice_sending, left)
        }
        val host = context.app.store.account?.server?.toUri()?.host.orEmpty()
        val text = if (left == 0) host else context.getString(R.string.notice_done_of, count(done), count(done + left), host)
        return notice(SENDING, title, text)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(done + left, done, left == 0)
            .addAction(
                0, context.getString(R.string.notice_pause),
                PendingIntent.getBroadcast(context, 0, Intent(context, Signals::class.java).setAction(Signals.PAUSE), PendingIntent.FLAG_IMMUTABLE),
            )
            .build()
    }

    fun update(sending: Notification) = manager.notify(SENDING_ID, sending)

    /** Nothing was sent since [since], with [left] photos waiting; 0 when the app may not see them. */
    fun openTheApp(since: Instant, left: Int) {
        val text = if (left == 0) context.getString(R.string.notice_no_access) else {
            val day = since.toEpochMilli()
            val nothing = if (DateUtils.isToday(day + DateUtils.DAY_IN_MILLIS)) context.getString(R.string.notice_since_yesterday)
            else context.getString(R.string.notice_since, DateUtils.formatDateTime(context, day, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))
            nothing + " " + photos(R.plurals.notice_photos_left, left)
        }
        manager.notify(
            OPEN_ID,
            notice(ATTENTION, context.getString(R.string.notice_open), text).setAutoCancel(true)
                .addAction(0, context.getString(R.string.notice_open_button), open()).build(),
        )
    }

    /** The server logged this phone out, with [waiting] photos still to send. */
    fun logInAgain(waiting: Int) {
        val out = context.getString(R.string.notice_logged_out)
        val text = if (waiting == 0) out else out + " " + photos(R.plurals.notice_photos_waiting, waiting)
        val logIn = open(LOG_IN)
        manager.notify(
            LOGIN_ID,
            notice(ATTENTION, context.getString(R.string.sync_stopped), text, logIn).setAutoCancel(true)
                .addAction(0, context.getString(R.string.sync_button_log_in_again), logIn).build(),
        )
    }

    /** The app is open, and says it itself. */
    fun takeAway() {
        manager.cancel(LOGIN_ID)
        manager.cancel(OPEN_ID)
    }

    fun takeAwayOpenTheApp() = manager.cancel(OPEN_ID)

    companion object {
        const val SENDING = "sending"
        const val ATTENTION = "attention"
        const val SENDING_ID = 1
        const val OPEN_ID = 2
        const val LOGIN_ID = 3

        /** Opens the app where the person logs in again. */
        const val LOG_IN = "app.fotela.android.LOG_IN"
    }
}
