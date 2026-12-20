package app.fotela.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.family.AccountEnds
import app.fotela.android.ui.family.EndRow
import app.fotela.android.ui.family.EndSaver
import app.fotela.android.ui.family.LinkCode
import app.fotela.android.ui.family.RelationSheet
import app.fotela.android.ui.photos.Dates
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.Family
import uniffi.fotela_app_core.FamilyMember

/** The pieces the screens about family, invitations, accounts and sharing share. */
@RunWith(AndroidJUnit4::class)
class FamilyPartsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeServer()

    @After fun tidy() = fake.close()

    private fun until(what: String, yes: () -> Boolean) = rule.waitUntil(what, 5_000, yes)

    @Test
    fun the_code_of_a_link_is_read_back_as_the_link() {
        val link = "https://photos.example.net/join#01J0ABCDEFGHJKMNPQRSTVWXYZ0123456789abcdef"
        rule.setContent { FotelaTheme(isDark = true) { LinkCode(link, 220.dp) } }
        val code = rule.onNodeWithContentDescription("QR code of the link")
        fun read(): String? {
            val picture = code.captureToImage().asAndroidBitmap()
            val pixels = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
            return runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(picture.width, picture.height, pixels)))).text }.getOrNull()
        }
        until("the code is drawn") { read() != null }
        assertEquals(link, read())
    }

    @Test
    fun an_end_is_picked_from_the_list_or_as_a_day_and_is_kept_when_the_phone_is_turned() {
        val restore = StateRestorationTester(rule)
        var chosen: EndChoice = EndChoice.Never
        restore.setContent {
            var end by rememberSaveable(stateSaver = EndSaver) { mutableStateOf(EndChoice.Never) }
            chosen = end
            FotelaTheme { EndRow("Account ends", AccountEnds, end, { end = it }) }
        }
        rule.onNodeWithText("Account ends").performClick()
        rule.onNodeWithText("In 30 days").performClick()
        rule.waitForIdle()
        assertEquals(EndChoice.Days30, chosen)
        rule.onNodeWithText("Account ends").performClick()
        rule.onNodeWithText("On a date…").performClick()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Choose").performClick()
        rule.waitForIdle()
        // The first day there is to choose.
        val tomorrow = LocalDate.now().plusDays(1)
        assertEquals(EndChoice.Date(tomorrow.toString()), chosen)
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(Dates().short(tomorrow)).assertExists()
    }

    @Test
    fun saying_who_somebody_is_makes_the_own_member_first_and_a_refusal_stays_in_the_sheet() {
        val ada = FamilyMember("m2", "Ada", false, null, null, false, false, false, null)
        val empty = """{"members":[],"relations":[]}"""
        fake.onPost("/api/v1/family/me", empty)
        fake.onPost("/api/v1/family/relations", """{"error":"no"}""", 403)
        var closed = 0
        val account = fake.account()
        rule.setContent { FotelaTheme { RelationSheet(account, Family(null, listOf(ada), emptyList()), ada) { closed++ } } }
        rule.onNodeWithText("Not related").assertIsSelected()
        rule.onNodeWithText("Parent").performClick()
        until("the refusal is said") { rule.onAllNodesWithText("Only they, their family, or an administrator can change this.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, closed)
        assertEquals(listOf("/api/v1/family/me", "/api/v1/family/relations"), fake.posted.map { it.first })
        assertTrue(fake.posted.last().second.contains(""""a":"m2""""))
        fake.onPost("/api/v1/family/relations", empty)
        rule.onNodeWithText("Parent").performClick()
        until("the sheet is closed") { closed == 1 }
    }
}
