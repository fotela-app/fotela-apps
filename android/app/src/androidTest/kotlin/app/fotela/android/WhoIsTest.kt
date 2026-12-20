package app.fotela.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.people.IsThisYouScreen
import app.fotela.android.ui.people.PersonScreen
import app.fotela.android.ui.people.WhoIsScreen
import app.fotela.android.ui.people.asksWhoYouAre
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.LibraryInfo

/** Who a person in photos is, and "Is one of these you?", from a made-up server. */
@RunWith(AndroidJUnit4::class)
class WhoIsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val loader by lazy { fake.images(context) }

    @After fun tidy() = fake.close()

    private fun face(asset: String) = """{"asset":"$asset","box":[10,10,200,200]}"""

    private fun theMember(id: String, name: String, account: Boolean = false, relation: String? = null, gender: String? = null) =
        """{"member_id":"$id","name":"$name","has_account":$account,"relation":${relation?.let { "\"$it\"" }},"gender":${gender?.let { "\"$it\"" }}}"""

    private fun person(id: String, name: String, faces: Int, member: String? = null, cover: Boolean = true) =
        """{"person_id":"$id","name":"$name","faces":$faces,"cover":${if (cover) face("c-$id") else "null"}${member?.let { ""","member":$it""" }.orEmpty()}}"""

    private fun familyMember(id: String, name: String, account: Boolean = false, memorial: Boolean = false, picture: Boolean = false, relation: String? = null, gender: String? = null) =
        """{"member_id":"$id","name":"$name","has_account":$account,"account_id":${if (account) "\"a-$id\"" else "null"},"gender":${gender?.let { "\"$it\"" }},""" +
            """"memorial":$memorial,"rename_self":false,"has_picture":$picture,"relation":${relation?.let { "\"$it\"" }}}"""

    private fun family(me: String?, vararg members: String) =
        """{"me":${me?.let { "\"$it\"" }},"members":[${members.joinToString(",")}],"relations":[]}"""

    private fun people(path: String, vararg each: String, status: Int = 200) = fake.on(path, """{"people":[${each.joinToString(",")}],"more":false}""", status)

    private val garden = LibraryInfo("L2", "garden", "Garden", "writer", true, 5uL, 0uL, 0uL)

    /** Four members: two with an account, Ada who has none and is the viewer's child, and the viewer. */
    private fun theFamily() = fake.on(
        FAMILY,
        family(
            "01J000000000000000000000M1", familyMember("01J000000000000000000000M1", "Me", account = true), familyMember("01J000000000000000000000M4", "Noor", account = true),
            familyMember("01J000000000000000000000M2", "Ada", relation = "child", gender = "female"), familyMember("01J000000000000000000000M3", "Beatrix"), familyMember("01J000000000000000000000M5", "Cleo"),
        ),
    )

    private fun show(library: Library, account: ServerAccount, personId: String = "p1", onBack: () -> Unit = {}) =
        rule.setContent { FotelaTheme { WhoIsScreen(library, account, personId, onBack, loader) } }

    private fun waitFor(what: () -> Boolean) = rule.waitUntil(10_000) { what() }

    private fun none(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun sent() = fake.posted.map { it.first }

    private fun lastBody() = JSONObject(fake.posted.last().second)

    private fun open(account: ServerAccount = fake.account(), level: String = "owner") = fake.library(level = level).also { show(it, account) }

    @Test
    fun the_members_are_offered_with_accounts_first_then_by_name_and_the_present_one_is_ticked() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada", relation = "child", gender = "female")))
        open()
        waitFor { !none("Ada W") }
        rule.onNodeWithText("Account").performClick()
        val order = listOf("No one", "Me", "Noor", "Ada", "Beatrix", "Cleo").map { inDialog(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(order.sorted(), order)
        inDialog("Ada").assertIsSelected()
        inDialog("Noor").assertIsNotSelected()
    }

    @Test
    fun linking_and_unlinking_send_the_person_and_the_member_in_this_library() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214))
        open()
        waitFor { !none("Ada W") }
        rule.onNodeWithText("No one").assertExists()
        rule.onNodeWithText("Account").performClick()
        inDialog("Beatrix").performClick()
        waitFor { fake.posted.isNotEmpty() }
        assertEquals(listOf(OPS_FAMILY), sent())
        assertEquals("person.link", lastBody().getString("op"))
        assertEquals("p1", lastBody().getJSONObject("args").getString("person_id"))
        assertEquals("01J000000000000000000000M3", lastBody().getJSONObject("args").getString("member_id"))
        // The page is drawn from the server: it still holds nobody.
        rule.onNodeWithText("Account").assertExists()
        assertTrue(none("Beatrix"))
    }

    @Test
    fun no_one_unlinks_the_person_and_picking_the_present_member_sends_nothing() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada", relation = "child", gender = "female")))
        open()
        waitFor { !none("Ada W") }
        rule.onNodeWithText("Account").performClick()
        inDialog("Ada").performClick()
        rule.waitForIdle()
        assertTrue(fake.posted.isEmpty())
        rule.onNodeWithText("Account").performClick()
        inDialog("No one").performClick()
        waitFor { fake.posted.isNotEmpty() }
        assertEquals("person.unlink", lastBody().getString("op"))
        assertEquals("p1", lastBody().getJSONObject("args").getString("person_id"))
    }

    @Test
    fun the_own_member_has_no_relation_row_and_a_member_with_an_account_has_no_in_memory_row() {
        theFamily()
        people(
            PEOPLE_FAMILY, person("p1", "Me W", 3, theMember("01J000000000000000000000M1", "Me", account = true)), person("p2", "Noor W", 3, theMember("01J000000000000000000000M4", "Noor", account = true)),
            person("p3", "Ada W", 3, theMember("01J000000000000000000000M2", "Ada", relation = "child", gender = "female")),
        )
        val library = fake.library()
        val account = fake.account()
        var shown by mutableStateOf("p1")
        // A new person is a new screen: a reading begins with its own composition.
        rule.setContent { FotelaTheme { key(shown) { WhoIsScreen(library, account, shown, {}, loader) } } }
        waitFor { !none("Me W") }
        assertTrue(none("To you, your"))
        assertTrue(none("In memory"))
        rule.runOnIdle { shown = "p2" }
        waitFor { !none("Noor W") }
        rule.onNodeWithText("To you, your").assertExists()
        assertTrue(none("In memory"))
        rule.runOnIdle { shown = "p3" }
        waitFor { !none("Ada W") }
        rule.onNodeWithText("Daughter").assertExists()
        rule.onNodeWithText("In memory").assertExists()
        rule.onNodeWithText("Left out of “On this day” unless you ask").assertExists()
    }

    @Test
    fun in_memory_changes_the_member_and_a_reader_is_not_shown_it() {
        theFamily()
        fake.onPost("/api/v1/family/members/01J000000000000000000000M2", """{"member":${familyMember("01J000000000000000000000M2", "Ada", memorial = true)}}""")
        people(PEOPLE_FAMILY, person("p1", "Ada W", 3, theMember("01J000000000000000000000M2", "Ada")))
        open()
        waitFor { !none("In memory") }
        rule.onNodeWithText("In memory").performClick()
        waitFor { fake.posted.isNotEmpty() }
        assertEquals(listOf("/api/v1/family/members/01J000000000000000000000M2"), sent())
        assertEquals(true, lastBody().getBoolean("memorial"))
    }

    @Test
    fun a_reader_can_look_but_not_change_who_the_person_is() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 3, theMember("01J000000000000000000000M2", "Ada")))
        open(fake.account(level = "reader"), level = "reader")
        waitFor { !none("Ada W") }
        assertTrue(none("In memory"))
        rule.onNodeWithText("Account").performClick()
        rule.waitForIdle()
        assertTrue(none("Cancel"))
        assertTrue(fake.posted.isEmpty())
    }

    @Test
    fun saying_who_the_member_is_to_you_opens_the_relation_sheet() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 3, theMember("01J000000000000000000000M2", "Ada", relation = "child", gender = "female")))
        open()
        waitFor { !none("To you, your") }
        rule.onNodeWithText("To you, your").performClick()
        rule.onNodeWithText("Who is Ada to you?").assertExists()
    }

    @Test
    fun the_same_person_elsewhere_is_listed_with_that_library_and_unlinked_there() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada")))
        people(PEOPLE_GARDEN, person("t1", "Ada T", 31, theMember("01J000000000000000000000M2", "Ada")), person("t2", "Cleo T", 4))
        open(fake.account(more = listOf(garden)))
        waitFor { !none("Ada T") }
        rule.onNodeWithText("The same person elsewhere").assertExists()
        rule.onNodeWithText("Garden · 31 photos").assertExists()
        assertTrue(none("Cleo T"))
        rule.onNodeWithContentDescription("Unlink Ada T in Garden").performClick()
        waitFor { fake.posted.isNotEmpty() }
        assertEquals(listOf(OPS_GARDEN), sent())
        assertEquals("person.unlink", lastBody().getString("op"))
        assertEquals("t1", lastBody().getJSONObject("args").getString("person_id"))
    }

    @Test
    fun somebody_from_another_library_is_linked_there_in_two_steps() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada")))
        people(PEOPLE_GARDEN, person("t1", "Beatrix T", 31, theMember("01J000000000000000000000M3", "Beatrix")), person("t2", "Cleo T", 4))
        open(fake.account(more = listOf(garden)))
        waitFor { !none("Link a person from another library") }
        rule.onNodeWithText("Link a person from another library").performScrollTo().performClick()
        inDialog("Garden").performClick()
        assertTrue("those linked already are not offered", none("Beatrix T"))
        inDialog("Cleo T").performClick()
        waitFor { fake.posted.isNotEmpty() }
        assertEquals(listOf(OPS_GARDEN), sent())
        assertEquals("person.link", lastBody().getString("op"))
        assertEquals("t2", lastBody().getJSONObject("args").getString("person_id"))
        assertEquals("01J000000000000000000000M2", lastBody().getJSONObject("args").getString("member_id"))
    }

    @Test
    fun a_library_with_nobody_left_to_link_says_so() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada")))
        people(PEOPLE_GARDEN, person("t1", "Ada T", 31, theMember("01J000000000000000000000M2", "Ada")))
        open(fake.account(more = listOf(garden)))
        waitFor { !none("Link a person from another library") }
        rule.onNodeWithText("Link a person from another library").performScrollTo().performClick()
        inDialog("Garden").performClick()
        inDialog("No one there is left to link.").assertExists()
        assertTrue(fake.posted.isEmpty())
    }

    @Test
    fun a_library_that_cannot_be_read_adds_none_and_one_that_may_not_be_changed_has_no_unlink() {
        theFamily()
        val shared = LibraryInfo("L3", "shared", "Shared", "reader", false, 5uL, 0uL, 0uL)
        val broken = LibraryInfo("L4", "broken", "Broken", "writer", true, 5uL, 0uL, 0uL)
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada")))
        people("/api/v1/libraries/shared/people", person("s1", "Ada S", 8, theMember("01J000000000000000000000M2", "Ada")))
        people("/api/v1/libraries/broken/people", status = 500)
        open(fake.account(more = listOf(shared, broken)))
        waitFor { !none("Ada S") }
        rule.onNodeWithText("Shared · 8 photos").assertExists()
        assertTrue(none("Unlink"))
        assertTrue(none("Broken"))
        // The one that may be changed could not be read, so there is nobody to link from.
        assertTrue(none("Link a person from another library"))
    }

    @Test
    fun a_refusal_is_said_and_the_page_shows_what_the_server_holds() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada")))
        open()
        waitFor { !none("Ada W") }
        for ((status, words) in listOf(400 to "The server did not accept this link.", 403 to "You cannot change this library.", 404 to "This person is no longer there.")) {
            fake.made = status to """{"error":"no","code":"refused"}"""
            rule.onNodeWithText("Account").performClick()
            inDialog("Beatrix").performClick()
            waitFor { !none(words) }
            // What the server holds: still Ada, never what was asked for.
            rule.onNodeWithText("Ada").assertExists()
        }
        rule.onNodeWithText("Back").assertExists()
    }

    @Test
    fun the_choice_of_a_member_is_still_open_after_the_phone_is_turned() {
        theFamily()
        people(PEOPLE_FAMILY, person("p1", "Ada W", 214))
        val library = fake.library()
        val account = fake.account()
        val restore = StateRestorationTester(rule)
        restore.setContent { FotelaTheme { WhoIsScreen(library, account, "p1", {}, loader) } }
        waitFor { !none("Ada W") }
        rule.onNodeWithText("Account").performClick()
        inDialog("Cleo").assertExists()
        restore.emulateSavedInstanceStateRestore()
        waitFor { rule.onAllNodesWithText("Cleo").fetchSemanticsNodes().isNotEmpty() }
        inDialog("Cleo").assertExists()
    }

    // Is one of these you?

    private fun thisYou(account: ServerAccount, onDone: () -> Unit = {}) =
        rule.setContent { FotelaTheme { IsThisYouScreen(account, onDone, loader) } }

    private fun pools() {
        fake.on(FAMILY, family(null))
        people(PEOPLE_FAMILY, person("p1", "Ada W", 12), person("p2", "Noor W", 3, theMember("01J000000000000000000000M4", "Noor", account = true)))
        people(PEOPLE_GARDEN, person("t1", "Beatrix T", 30), person("t2", "Cleo T", 5))
    }

    @Test
    fun thats_me_makes_the_own_member_first_links_in_the_right_library_and_sets_the_picture() {
        pools()
        fake.onPost("/api/v1/family/me", family("01J000000000000000000000M1", familyMember("01J000000000000000000000M1", "Me", account = true)))
        fake.onPost("/api/v1/family/members/01J000000000000000000000M1", """{"member":${familyMember("01J000000000000000000000M1", "Me", account = true)}}""")
        var done = 0
        thisYou(fake.account(more = listOf(garden))) { done++ }
        waitFor { !none("Beatrix T") }
        rule.onNodeWithText("Is one of these you?").assertExists()
        rule.onNodeWithText("fotela found these people in Family and Garden. Pick yourself and your photos carry your name.").assertExists()
        // The most faces first; the one already linked is not offered.
        assertTrue(none("Noor W"))
        rule.onNodeWithText("That’s me").assertIsNotEnabled()
        rule.onNodeWithText("Beatrix T").performClick()
        rule.onNodeWithText("That’s me").assertIsEnabled()
        rule.onNodeWithText("That’s me").performClick()
        waitFor { done == 1 }
        assertEquals(listOf("/api/v1/family/me", OPS_GARDEN, "/api/v1/family/members/01J000000000000000000000M1"), sent())
        val link = JSONObject(fake.posted[1].second)
        assertEquals("person.link", link.getString("op"))
        assertEquals("t1", link.getJSONObject("args").getString("person_id"))
        assertEquals("01J000000000000000000000M1", link.getJSONObject("args").getString("member_id"))
        val picture = lastBody().getJSONObject("picture")
        assertEquals("L2", picture.getString("library_id"))
        assertEquals("c-t1", picture.getString("asset_id"))
    }

    @Test
    fun without_a_cover_no_picture_is_sent_and_an_own_member_that_exists_is_not_made_again() {
        fake.on(FAMILY, family("01J000000000000000000000M1", familyMember("01J000000000000000000000M1", "Me", account = true)))
        people(PEOPLE_FAMILY, person("p1", "Ada W", 12, cover = false))
        people(PEOPLE_GARDEN)
        var done = 0
        thisYou(fake.account(more = listOf(garden))) { done++ }
        waitFor { !none("Ada W") }
        rule.onNodeWithText("Ada W").performClick()
        rule.onNodeWithText("That’s me").performClick()
        waitFor { done == 1 }
        assertEquals(listOf(OPS_FAMILY), sent())
    }

    @Test
    fun a_refusal_keeps_the_choice_and_the_second_try_does_not_make_a_member_again() {
        pools()
        fake.onPost("/api/v1/family/me", family("01J000000000000000000000M1", familyMember("01J000000000000000000000M1", "Me", account = true)))
        fake.onPost("/api/v1/family/members/01J000000000000000000000M1", """{"member":${familyMember("01J000000000000000000000M1", "Me", account = true)}}""")
        fake.made = 403 to """{"error":"no","code":"forbidden"}"""
        var done = 0
        thisYou(fake.account(more = listOf(garden))) { done++ }
        waitFor { !none("Cleo T") }
        rule.onNodeWithText("Cleo T").performClick()
        rule.onNodeWithText("That’s me").performClick()
        waitFor { !none("You cannot change this library.") }
        assertEquals(0, done)
        rule.onNodeWithText("Cleo T").assertIsSelected()
        rule.onNodeWithText("That’s me").assertIsEnabled()
        fake.made = 200 to """{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":[]}"""
        rule.onNodeWithText("That’s me").performClick()
        waitFor { done == 1 }
        assertEquals(1, sent().count { it == "/api/v1/family/me" })
        assertEquals(2, sent().count { it == OPS_GARDEN })
    }

    @Test
    fun nobody_to_choose_from_says_so_and_none_of_these_sends_nothing() {
        fake.on(FAMILY, family(null))
        people(PEOPLE_FAMILY)
        var done = 0
        thisYou(fake.account()) { done++ }
        waitFor { !none("No faces to choose from yet.") }
        rule.onNodeWithText("Close").performClick()
        assertEquals(1, done)
        assertTrue(fake.posted.isEmpty())
    }

    @Test
    fun none_of_these_leaves_without_sending_anything() {
        pools()
        var done = 0
        thisYou(fake.account(more = listOf(garden))) { done++ }
        waitFor { !none("Cleo T") }
        rule.onNodeWithText("Cleo T").performClick()
        rule.onNodeWithText("None of these").performClick()
        assertEquals(1, done)
        assertTrue(fake.posted.isEmpty())
    }

    @Test
    fun a_library_that_cannot_be_read_adds_no_face_and_is_not_named() {
        fake.on(FAMILY, family(null))
        people(PEOPLE_FAMILY, person("p1", "Ada W", 12))
        people(PEOPLE_GARDEN, status = 500)
        thisYou(fake.account(more = listOf(garden)))
        waitFor { !none("Ada W") }
        rule.onNodeWithText("fotela found these people in Family. Pick yourself and your photos carry your name.").assertExists()
    }

    @Test
    fun the_chosen_face_is_still_chosen_after_the_phone_is_turned() {
        pools()
        val account = fake.account(more = listOf(garden))
        val restore = StateRestorationTester(rule)
        restore.setContent { FotelaTheme { IsThisYouScreen(account, {}, loader) } }
        waitFor { !none("Cleo T") }
        rule.onNodeWithText("Cleo T").performClick()
        restore.emulateSavedInstanceStateRestore()
        waitFor { !none("Cleo T") }
        rule.onNodeWithText("Cleo T").assertIsSelected()
    }

    @Test
    fun it_asks_who_you_are_only_when_there_are_named_people_and_none_is_the_own_member() {
        val account = fake.account(more = listOf(garden))
        people(PEOPLE_FAMILY, person("p1", "Ada W", 12))
        people(PEOPLE_GARDEN)
        fake.on(FAMILY, family(null))
        assertTrue(runBlocking { asksWhoYouAre(account) })
        fake.on(FAMILY, family("01J000000000000000000000M1", familyMember("01J000000000000000000000M1", "Me", account = true)))
        assertTrue("an own member with no face of theirs is still to be asked", runBlocking { asksWhoYouAre(account) })
        people(PEOPLE_GARDEN, person("t1", "Me T", 3, theMember("01J000000000000000000000M1", "Me", account = true)))
        assertFalse(runBlocking { asksWhoYouAre(account) })
        people(PEOPLE_FAMILY)
        people(PEOPLE_GARDEN)
        assertFalse("nobody is named", runBlocking { asksWhoYouAre(account) })
    }

    @Test
    fun it_does_not_ask_when_the_server_is_away() {
        people(PEOPLE_FAMILY, person("p1", "Ada W", 12))
        fake.on(FAMILY, family(null))
        val account = fake.account()
        fake.away = true
        assertFalse(runBlocking { asksWhoYouAre(account) })
    }

    // Pictures for looking at: files under the app's own folder, pulled after the run.

    @Test
    fun zz_screens_are_written_out_for_looking_at() {
        val folder = File(context.getExternalFilesDir(null), "who").apply { mkdirs() }
        var dark by mutableStateOf(false)
        var scale by mutableStateOf(1f)
        var which by mutableStateOf(0)
        theFamily()
        fake.onPost("/api/v1/family/me", family("01J000000000000000000000M1", familyMember("01J000000000000000000000M1", "Me", account = true)))
        people(
            PEOPLE_FAMILY,
            person("p1", "Ada W", 214, theMember("01J000000000000000000000M2", "Ada", relation = "child", gender = "female")), person("p2", "Cleo W", 40),
            person("p3", "Me W", 3, theMember("01J000000000000000000000M1", "Me", account = true)),
        )
        people(PEOPLE_GARDEN, person("t1", "Ada T", 31, theMember("01J000000000000000000000M2", "Ada")), person("t2", "Beatrix T", 9), person("t3", "Noor T", 7))
        fake.on("/api/v1/libraries/family/assets", FakeServer.page(FakeServer.item("a"), FakeServer.item("b")), query = "person=p1")
        val account = fake.account(more = listOf(garden))
        val library = fake.library()
        // An account whose libraries have nobody named, on a server of its own.
        val quiet = FakeServer()
        quiet.on(FAMILY, family(null))
        quiet.on(PEOPLE_FAMILY, """{"people":[],"more":false}""")
        val alone = quiet.account()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FotelaTheme(isDark = dark) {
                    when (which) {
                        0 -> WhoIsScreen(library, account, "p1", {}, loader)
                        1 -> WhoIsScreen(library, account, "p2", {}, loader)
                        2 -> WhoIsScreen(library, account, "p3", {}, loader)
                        3 -> IsThisYouScreen(account, {}, loader)
                        5 -> PersonScreen(library, "p1", { _, _ -> }, {}, loader)
                        else -> IsThisYouScreen(alone, {}, loader)
                    }
                }
            }
        }
        fun shoot(name: String, ready: String) {
            waitFor { !none(ready) }
            rule.waitForIdle()
            Thread.sleep(400)
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (night in listOf(false, true)) {
            dark = night
            val tag = if (night) "dark" else "light"
            which = 0; shoot("who-linked-$tag", "Ada W")
            rule.onNodeWithText("Account").performClick(); shoot("who-members-$tag", "Cleo")
            inDialog("Cancel").performClick()
            rule.onNodeWithText("Link a person from another library").performScrollTo().performClick(); shoot("who-library-$tag", "Library")
            inDialog("Garden").performClick(); shoot("who-elsewhere-$tag", "Beatrix T")
            inDialog("Cancel").performClick()
            which = 5; shoot("person-line-$tag", "Ada · Your daughter · No account")
            which = 1; shoot("who-unlinked-$tag", "Cleo W")
            which = 3; shoot("you-choice-$tag", "Is one of these you?")
            rule.onNodeWithText("Beatrix T").performClick(); shoot("you-chosen-$tag", "That’s me")
            which = 4; shoot("you-empty-$tag", "No faces to choose from yet.")
        }
        dark = false
        scale = 2f
        which = 0; shoot("who-linked-big", "Ada W")
        which = 3; shoot("you-choice-big", "Is one of these you?")
        rule.onNodeWithText("Beatrix T").performClick(); shoot("you-chosen-big", "That’s me")
        dark = true
        shoot("you-chosen-big-dark", "That’s me")
        quiet.close()
    }

    private companion object {
        const val FAMILY = "/api/v1/family"
        const val PEOPLE_FAMILY = "/api/v1/libraries/family/people"
        const val PEOPLE_GARDEN = "/api/v1/libraries/garden/people"
        const val OPS_FAMILY = "/api/v1/libraries/family/ops"
        const val OPS_GARDEN = "/api/v1/libraries/garden/ops"
    }
}
