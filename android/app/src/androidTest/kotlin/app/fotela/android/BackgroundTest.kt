package app.fotela.android

import android.app.Notification
import android.app.job.JobScheduler
import android.net.NetworkCapabilities
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.background.Jobs
import app.fotela.android.background.Notices
import app.fotela.sync.Hold
import app.fotela.sync.Progress
import app.fotela.sync.SyncStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Android is asked for. Whether it does it is seen only by walking with the app closed. */
class BackgroundTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val jobs = Jobs(context)

    @After fun none_is_left() = jobs.arrange(wanted = false, mobileData = false)

    @Test
    fun the_jobs_for_new_photos_ask_for_wifi_unless_mobile_data_is_allowed_and_all_go_again() {
        jobs.arrange(wanted = false, mobileData = false)
        for (mobile in listOf(false, true)) {
            jobs.arrange(wanted = true, mobileData = mobile)
            for (id in listOf(Jobs.NEW_PHOTOS, Jobs.CHECK)) {
                val needs = scheduler.getPendingJob(id)!!.requiredNetwork!!
                assertEquals(!mobile, needs.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                assertFalse("the server may be at home without the internet", needs.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                assertFalse("the server may be behind a VPN", needs.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
            }
        }
        assertEquals(2, scheduler.getPendingJob(Jobs.NEW_PHOTOS)!!.triggerContentUris!!.size)
        assertTrue("the hourly look outlives a restart of the phone", scheduler.getPendingJob(Jobs.CHECK)!!.isPersisted)
        assertNotNull(scheduler.getPendingJob(Jobs.NEW_PHOTOS))
        jobs.arrange(wanted = false, mobileData = true)
        assertNull(scheduler.getPendingJob(Jobs.NEW_PHOTOS))
        assertNull(scheduler.getPendingJob(Jobs.CHECK))
    }

    @Test
    fun a_job_that_ends_after_the_person_logged_out_does_not_ask_android_again() {
        assertFalse(context.app.background.watch())
        assertNull(scheduler.getPendingJob(Jobs.NEW_PHOTOS))
    }

    private fun text(n: Notification, key: String) = n.extras.getCharSequence(key).toString()

    @Test
    fun the_notification_says_how_far_the_sending_is_and_what_holds_it_up() {
        val notices = Notices(context)
        val sending = notices.sending(SyncStatus(known = true, waiting = 340, progress = Progress(waiting = 340, done = 1660)))
        assertEquals("Sending 340 photos", text(sending, Notification.EXTRA_TITLE))
        assertTrue(text(sending, Notification.EXTRA_TEXT).startsWith("1,660 of 2,000 done"))
        assertEquals(listOf("Pause"), sending.actions.map { it.title.toString() })
        val held = notices.sending(SyncStatus(known = true, waiting = 1, progress = Progress(waiting = 1, hold = Hold.WaitingForWifi)))
        assertEquals("Waiting for Wi-Fi", text(held, Notification.EXTRA_TITLE))
        val silent = notices.sending(SyncStatus(known = true, waiting = 1, progress = Progress(waiting = 1, serverSilent = true)))
        assertEquals("Server not answering", text(silent, Notification.EXTRA_TITLE))
        val before = notices.sending(SyncStatus(known = true, waiting = 5))
        assertEquals("Checking with the server", text(before, Notification.EXTRA_TITLE))
    }
}
