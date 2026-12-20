package app.fotela.android.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.util.concurrent.TimeUnit

/** What Android is asked to wake the app for while it is closed. */
class Jobs(private val context: Context) {
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    /**
     * Makes the jobs for new photos, or takes all of them away when not [wanted]. One that is there
     * already is left alone: made again, the hourly one would begin its hour again each time.
     */
    @Synchronized
    fun arrange(wanted: Boolean, mobileData: Boolean) {
        if (!wanted) {
            for (id in listOf(NEW_PHOTOS, CHECK, TRANSFER)) scheduler.cancel(id)
            context.stopService(Intent(context, TransferService::class.java))
            alarm(PendingIntent.FLAG_NO_CREATE)?.let {
                alarms.cancel(it)
                it.cancel()
            }
            return
        }
        if (!stands(NEW_PHOTOS, mobileData)) watch(mobileData)
        if (!stands(CHECK, mobileData)) scheduler.schedule(check(mobileData))
        if (alarm(PendingIntent.FLAG_NO_CREATE) == null) {
            alarms.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_HALF_DAY,
                AlarmManager.INTERVAL_HALF_DAY, alarm(0)!!,
            )
        }
    }

    /**
     * Has Android start [NewPhotosJob] at the next photo. It does so once, and the job asks again
     * in place of saying that it is over: then no photo falls between two of them.
     */
    fun watch(mobileData: Boolean) {
        scheduler.schedule(
            job(NEW_PHOTOS, NewPhotosJob::class.java, mobileData)
                .addTriggerContentUri(changesIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
                .addTriggerContentUri(changesIn(MediaStore.Video.Media.EXTERNAL_CONTENT_URI))
                .setTriggerContentUpdateDelay(TimeUnit.SECONDS.toMillis(5))
                .setTriggerContentMaxDelay(TimeUnit.SECONDS.toMillis(30))
                .build(),
        )
    }

    private fun changesIn(uri: android.net.Uri) = JobInfo.TriggerContentUri(uri, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS)

    /** For what [NewPhotosJob] missed, and after a restart of the phone. */
    private fun check(mobileData: Boolean) =
        job(CHECK, CheckJob::class.java, mobileData).setPeriodic(TimeUnit.HOURS.toMillis(1)).setPersisted(true).build()

    /** Starts sending the older photos, with a notification. False when Android does not allow it now. */
    fun startTransfer(mobileData: Boolean): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) {
            scheduler.schedule(
                job(TRANSFER, TransferJob::class.java, mobileData)
                    .setUserInitiated(true).setPersisted(true)
                    // When the server is away: after five minutes, then ten, and so on.
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(5), JobInfo.BACKOFF_POLICY_LINEAR)
                    .setEstimatedNetworkBytes(JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), JobInfo.NETWORK_BYTES_UNKNOWN.toLong())
                    .build(),
            ) == JobScheduler.RESULT_SUCCESS
        } else {
            ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java))
            true
        }
    } catch (_: IllegalStateException) {
        // Android 12 and newer: only an app on the screen may start it.
        false
    }

    private fun stands(id: Int, mobileData: Boolean) =
        scheduler.getPendingJob(id)?.extras?.let { it.getInt(MOBILE_DATA, -1) == if (mobileData) 1 else 0 } == true

    private fun job(id: Int, service: Class<*>, mobileData: Boolean) = JobInfo.Builder(id, ComponentName(context, service))
        .setRequiredNetwork(
            // The internet is not asked for, the server may be at home without it, nor a VPN minded.
            NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .apply { if (!mobileData) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
                .build(),
        )
        .setExtras(PersistableBundle().apply { putInt(MOBILE_DATA, if (mobileData) 1 else 0) })

    private fun alarm(flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        context, 0, Intent(context, Signals::class.java).setAction(Signals.LOOK), flag or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val NEW_PHOTOS = 1
        const val CHECK = 2
        const val TRANSFER = 3
        private const val MOBILE_DATA = "mobile_data"
    }
}
