package app.fotela.android.background

import android.app.Service
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import app.fotela.android.app
import app.fotela.sync.Wish
import app.fotela.sync.Worked
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A few minutes of sending, as Android gives them, without a notification. */
abstract class ShortJob(private val wish: Wish) : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = app.scope.launch(Dispatchers.Main) {
            app.background.work(wish)
            over(params)
        }
        return true
    }

    /** Called also when this job was made again, which ends the one before: then nothing is left to do. */
    override fun onStopJob(params: JobParameters): Boolean {
        val cut = work?.isActive == true
        work?.cancel()
        if (cut) app.background.cutOff()
        return cut
    }

    protected abstract fun over(params: JobParameters)
}

/** Started by a new photo. */
class NewPhotosJob : ShortJob(Wish.NewPhotos) {
    override fun over(params: JobParameters) {
        if (!app.background.watch()) jobFinished(params, false)
    }
}

/** Started every hour. */
class CheckJob : ShortJob(Wish.Check) {
    override fun over(params: JobParameters) = jobFinished(params, false)
}

/** The older photos, on Android 14 and newer: a transfer the person started, which may take as long as it needs. */
@RequiresApi(34)
class TransferJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val show = {
            setNotification(
                params, Notices.SENDING_ID, app.background.notices.sending(app.sync.status.value), JOB_END_NOTIFICATION_POLICY_REMOVE,
            )
        }
        // Android waits only a moment for it.
        show()
        work = app.scope.launch(Dispatchers.Main) {
            jobFinished(params, app.background.transfer(show) == Worked.Later)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        if (params.stopReason == JobParameters.STOP_REASON_USER) app.background.endedByPerson()
        return true
    }
}

/** The older photos, before Android 14. */
class TransferService : Service() {
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notices = app.background.notices
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, Notices.SENDING_ID, notices.sending(app.sync.status.value), type)
        } catch (_: IllegalStateException) {
            // Started again by Android at a moment when it does not allow it itself.
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive != true) work = app.scope.launch(Dispatchers.Main) {
            val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fotela:transfer")
            @Suppress("WakelockTimeout") // Held while photos are sent, and that has no known end.
            awake.acquire()
            try {
                app.background.transfer { notices.update(notices.sending(app.sync.status.value)) }
            } finally {
                awake.release()
                ServiceCompat.stopForeground(this@TransferService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        work?.cancel()
    }
}

/** A restart of the phone, an update of the app, the half-daily look and the notification's Pause. */
class Signals : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val what: suspend () -> Unit = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> app.background::restarted
            LOOK -> app.background::look
            PAUSE -> ({ app.store.change { it.copy(paused = true) } })
            else -> return
        }
        val pending = goAsync()
        app.scope.launch(Dispatchers.IO) {
            try {
                // Android takes the app for stuck after ten.
                withTimeoutOrNull(8.seconds) { what() }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val LOOK = "app.fotela.android.LOOK"
        const val PAUSE = "app.fotela.android.PAUSE"
    }
}
