package app.fotela.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.account.Account
import app.fotela.android.data.PhoneStore
import app.fotela.sync.SyncChoice
import app.fotela.sync.SyncSettings
import java.io.File
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.dataDir, "shared_prefs/test-account.xml")
    private fun store() = PhoneStore(context, "test-account")
    private val account = Account("https://photos.example/", "lee", "D1", "family", "Family")

    @After fun clean() = store().remove()

    @Test
    fun the_token_comes_back_and_is_not_readable_in_the_file() {
        store().check()
        store().save(account, "fd1_secret")
        assertEquals("fd1_secret", store().token)
        assertEquals(account, store().account)
        assertTrue(file.readText().contains("photos.example"))
        assertFalse(file.readText().contains("fd1_secret"))
    }

    @Test
    fun logging_out_forgets_the_token_and_the_choices() {
        store().save(account, "fd1_secret")
        store().change { it.copy(choice = SyncChoice("family", Instant.ofEpochMilli(5), true, setOf("Camera")), paused = true, mobileData = true) }
        store().remove()
        assertNull(store().token)
        assertNull(store().account)
        assertEquals(SyncSettings(), store().settings.value)
    }

    @Test
    fun a_token_the_phone_lost_leaves_the_account_to_log_in_again() {
        store().save(account, "fd1_secret")
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("app.fotela.test-account")
        assertNull(store().token)
        assertEquals(account, store().account)
        store().check()
        store().save(account, "fd1_new")
        assertEquals("fd1_new", store().token)
    }

    @Test
    fun a_choice_is_kept_through_a_new_login_and_follows_the_library() {
        val store = store()
        store.save(account, "fd1_a")
        assertNull(store.settings.value.choice)
        val choice = SyncChoice("family", Instant.ofEpochMilli(1_800_000_000_123), everything = false, folders = setOf("Camera", "Screenshots"))
        store.change { it.copy(choice = choice) }
        store.save(account.copy(deviceId = "D2"), "fd1_b")
        assertEquals(choice, store.settings.value.choice)
        assertEquals(choice, store().settings.value.choice)
        store.sendTo("travel", "Trips")
        assertEquals(choice.copy(library = "travel"), store.settings.value.choice)
        assertEquals("Trips", store().account!!.libraryName)
    }

    @Test
    fun every_setting_is_kept() {
        val set = SyncSettings(paused = true, background = false, mobileData = true, keepScreenOn = true)
        store().change { set }
        assertEquals(set, store().settings.value)
    }
}
