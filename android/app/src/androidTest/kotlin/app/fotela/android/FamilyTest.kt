package app.fotela.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.family.FamilyScreen
import app.fotela.android.ui.family.GroupScreen
import app.fotela.android.ui.family.MemberScreen
import app.fotela.android.ui.photos.Dates
import app.fotela.library.Ends
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Family & friends, one member and a group, from a made-up server. */
@RunWith(AndroidJUnit4::class)
class FamilyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()

    /** Goes up with every change, as the app's does: the screens read again. */
    private var round by mutableIntStateOf(0)

    @After fun tidy() = fake.close()

    private fun account(role: String): ServerAccount = fake.account(role, round = round, onChanged = { round++ })

    private fun waitFor(what: () -> Boolean) = rule.waitUntil(10_000) { what() }

    private fun none(text: String) = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    private fun present(text: String) = !none(text)

    private fun day(ends: String) = Ends.day(ends)!!.let { Dates().short(it) }

    private fun member(id: String, name: String, account: String? = null, relation: String? = null, gender: String? = null, memorial: Boolean = false) =
        """{"member_id":"$id","name":"$name","has_account":${account != null}${account?.let { ""","account_id":"$it"""" }.orEmpty()},""" +
            """"memorial":$memorial${relation?.let { ""","relation":"$it"""" }.orEmpty()}${gender?.let { ""","gender":"$it"""" }.orEmpty()}}"""

    private fun family(vararg members: String, me: String? = "m1", facts: String = "") =
        fake.on(FAMILY, """{"me":${me?.let { "\"$it\"" }},"members":[${members.joinToString(",")}],"relations":[$facts]}""")

    private fun login(id: String, name: String, role: String = "member", grants: String = "", ends: String? = null, disabled: Boolean = false, removed: Boolean = false) =
        """{"account_id":"$id","login":"$id","name":"$name","role":"$role","disabled":$disabled,"removed":$removed,"created":"2026-01-01T00:00:00Z",""" +
            """"grants":[$grants]${ends?.let { ""","ends":"$it"""" }.orEmpty()}}"""

    private fun grant(library: String, level: String) = """{"library":"$library","level":"$level"}"""

    private fun accounts(vararg each: String) = fake.on(ACCOUNTS, """{"accounts":[${each.joinToString(",")}]}""")

    private fun invitation(id: String, name: String, ends: String? = null, state: String = "live") =
        """{"link_id":"$id","name":"$name","role":"member","created":"2026-12-01T00:00:00Z","state":"$state"${ends?.let { ""","ends":"$it"""" }.orEmpty()}}"""

    private fun invitations(vararg each: String) = fake.on(INVITATIONS, """{"invitations":[${each.joinToString(",")}]}""")

    private fun group(id: String, name: String, vararg members: Pair<String, String>) =
        """{"group_id":"$id","name":"$name","members":[${members.joinToString(",") { """{"account_id":"${it.first}","name":"${it.second}"}""" }}]}"""

    private fun groups(vararg each: String) = fake.on(GROUPS, """{"groups":[${each.joinToString(",")}]}""")

    private val everyone = listOf(
        login("me", "Me", role = "administrator"),
        login("a2", "Ada", grants = grant("family", "reader") + "," + grant("x", "writer") + "," + grant("y", "reader")),
        login("a3", "Noor", disabled = true, grants = grant("family", "owner")),
        login("a4", "Beatrix", removed = true, grants = grant("x", "reader")),
        login("a5", "Gustav", ends = "2099-01-31T10:00:00Z"),
        login("a6", "Cleo", grants = grant("family", "writer")),
        login("a7", "Dov", grants = grant("family", "reader")),
    )

    private val familyOfAll = arrayOf(
        member("m1", "Me", "me"), member("m2", "Ada", "a2", relation = "parent", gender = "female"),
        member("m8", "Edith", relation = "child", gender = "female", memorial = true), member("m9", "Fenn"),
    )

    private val taken = CopyOnWriteArrayList<String>()

    private fun showList(role: String, onAccount: (String) -> Unit = { taken += "account $it" }, onMember: (String) -> Unit = { taken += "member $it" }, onInvitation: (String) -> Unit = { taken += "invitation $it" }, onGroup: (String?) -> Unit = { taken += "group $it" }) =
        rule.setContent {
            FotelaTheme {
                val account = remember(round) { account(role) }
                FamilyScreen(account, onAccount, onMember, onInvite = { taken += "invite" }, onInvitation, onGroup, onBack = {})
            }
        }

    private fun everythingForAnAdministrator() {
        family(*familyOfAll, facts = """{"kind":"parent","a":"m2","b":"m1"}""")
        accounts(*everyone.toTypedArray())
        invitations(invitation("L1", "Hugo", ends = "2099-12-26T10:00:00Z"), invitation("L2", "Used one", state = "used"))
        groups(group("g1", "Cousins", "a2" to "Ada", "a6" to "Cleo"), group("g2", "Empty"))
    }

    @Test
    fun the_rows_say_who_they_are_what_they_see_and_their_pill_each_kind_of_them() {
        everythingForAnAdministrator()
        showList("administrator")
        waitFor { present("Ada") }
        rule.onNodeWithText("Me (you)").assertExists()
        rule.onNodeWithText("Administrator").assertExists()
        // Hugo is invited: the live invitation only, the used one is not there.
        rule.onNodeWithText("Hugo").assertExists()
        assertTrue(none("Used one"))
        rule.onNodeWithText("Invited · until ${day("2099-12-26T10:00:00Z")}").assertExists()
        rule.onNodeWithText("Your mother · 3 libraries").assertExists()
        assertTrue(present("Family"))
        rule.onNodeWithText("Off").assertExists()
        rule.onNodeWithText("Until ${day("2099-01-31T10:00:00Z")}").assertExists()
        assertTrue(present("can add") && present("can view") && present("No library yet"))
        rule.onNodeWithText("Removed").assertExists()
        rule.onNodeWithText("In your photos, no account").assertExists()
        rule.onNodeWithText("Your daughter · in memory").assertExists()
        rule.onNodeWithContentDescription("Invite").assertExists()
        rule.onNodeWithText("New group").assertExists()
    }

    @Test
    fun choosing_a_group_shows_its_members_only_and_everyone_keeps_its_count() {
        everythingForAnAdministrator()
        showList("administrator")
        waitFor { present("Ada") }
        // Seven accounts and two people without one.
        rule.onNode(hasText("Everyone") and hasText("9")).assertExists()
        rule.onNodeWithText("Cousins").performClick()
        waitFor { none("Noor") }
        rule.onNodeWithText("Ada").assertExists()
        rule.onNodeWithText("Cleo").assertExists()
        assertTrue(none("Edith") && none("Hugo") && none("In your photos, no account"))
        rule.onNode(hasText("Everyone") and hasText("9")).assertExists()
        rule.onNodeWithText("Share a library or an album with Cousins and everyone in the group gets it, also people who join later.").assertExists()
        rule.onNodeWithText("Edit the group").performClick()
        assertEquals(listOf("group g1"), taken.toList())
    }

    @Test
    fun the_group_chosen_survives_turning_the_phone_and_a_group_that_went_away_shows_everyone() {
        everythingForAnAdministrator()
        val turned = StateRestorationTester(rule)
        turned.setContent {
            FotelaTheme {
                val account = remember(round) { account("administrator") }
                FamilyScreen(account, {}, {}, {}, {}, {}, {})
            }
        }
        waitFor { present("Ada") }
        rule.onNodeWithText("Cousins").performClick()
        waitFor { none("Noor") }
        turned.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertTrue(none("Noor"))
        rule.onNodeWithText("Ada").assertExists()
        groups(group("g2", "Empty"))
        rule.runOnIdle { round++ }
        waitFor { present("Noor") }
        assertTrue(none("Cousins"))
        rule.onNode(hasText("Everyone") and hasText("9")).assertExists()
    }

    @Test
    fun a_member_who_is_no_administrator_is_asked_for_no_accounts_sees_no_invite_and_a_row_goes_to_the_member() {
        family(member("m1", "Me", "me"), member("m2", "Ada", "a2", relation = "child", gender = "male"), member("m8", "Edith", relation = "parent"))
        groups()
        showList("member")
        waitFor { present("Ada") }
        rule.onNodeWithText("Your son").assertExists()
        rule.onNodeWithContentDescription("Invite").assertDoesNotExist()
        assertTrue(none("New group") && none("Me (you)"))
        assertTrue(fake.asked.none { it.contains("/accounts") || it.contains("/invitations") })
        rule.onNodeWithText("Ada").performClick()
        assertEquals(listOf("member m2"), taken.toList())
        rule.onNodeWithText("In your photos, no account").assertExists()
    }

    @Test
    fun a_member_with_nobody_around_them_is_told_so() {
        family(member("m1", "Me", "me"))
        groups()
        showList("member")
        waitFor { present("Nobody is connected to you yet.") }
    }

    @Test
    fun an_invitation_an_account_and_a_member_each_open_their_own() {
        everythingForAnAdministrator()
        showList("administrator")
        waitFor { present("Ada") }
        rule.onNodeWithText("Hugo").performClick()
        rule.onNodeWithText("Ada").performClick()
        rule.onNodeWithText("Edith").performClick()
        rule.onNodeWithContentDescription("Invite").performClick()
        rule.onNodeWithText("New group").performClick()
        assertEquals(listOf("invitation L1", "account a2", "member m8", "invite", "group null"), taken.toList())
    }

    private fun showMember(id: String, role: String = "member", onBack: () -> Unit = { taken += "back" }) =
        rule.setContent {
            FotelaTheme {
                val account = remember(round) { account(role) }
                MemberScreen(account, id, onBack)
            }
        }

    @Test
    fun a_members_relation_is_changed_and_shown_and_a_refusal_is_said_with_the_old_one_kept() {
        family(member("m1", "Me", "me"), member("m2", "Ada", "a2"), me = "m1")
        fake.on("POST $RELATIONS", """{"error":"no"}""", 403)
        showMember("m2")
        waitFor { present("Not related to you yet") }
        rule.onNodeWithText("Not related to you yet").performClick()
        rule.onNodeWithText("Friend").performClick()
        waitFor { present("Only they, their family, or an administrator can change this.") }
        rule.onNodeWithText("Not related").assertExists()
        fake.on("POST $RELATIONS") {
            family(member("m1", "Me", "me"), member("m2", "Ada", "a2", relation = "friend"))
            MockResponse(200, body = """{"me":"m1","members":[],"relations":[]}""")
        }
        rule.onNodeWithText("Friend").performClick()
        waitFor { present("Ada is your") }
        rule.onNodeWithText("Friend").assertExists()
        assertTrue(fake.posted.all { it.first == RELATIONS } && fake.posted.last().second.contains(""""kind":"friend""""))
    }

    @Test
    fun nobody_is_asked_what_they_are_to_themselves() {
        family(member("m1", "Me", "me"))
        showMember("m1")
        waitFor { present("Not linked to anyone in photos") }
        assertTrue(none("Not related to you yet") && none("is your"))
    }

    @Test
    fun a_member_shows_the_people_in_photos_linked_to_them_each_name_once() {
        family(member("m1", "Me", "me"), member("m2", "Ada", "a2"))
        fake.on(PEOPLE, """{"people":[{"person_id":"p1","name":"Ada B.","faces":3,"member":{"member_id":"m2","name":"Ada","has_account":true}},""" +
            """{"person_id":"p2","name":"Someone","faces":1}],"more":false}""")
        showMember("m2")
        waitFor { present("Ada B.") }
        rule.onNodeWithText("In photos").assertExists()
        assertTrue(none("Someone"))
    }

    @Test
    fun in_memory_is_drawn_from_what_the_server_holds_also_after_a_refusal() {
        family(member("m1", "Me", "me"), member("m3", "Gustav"))
        val switch = { rule.onNode(isToggleable()) }
        fake.on("POST /api/v1/family/members/m3", """{"error":"no"}""", 403)
        showMember("m3")
        waitFor { present("In memory") }
        switch().assertIsOff()
        switch().performClick()
        waitFor { present("Only they, their family, or an administrator can change this.") }
        switch().assertIsOff()
        assertEquals("""{"memorial":true}""", fake.posted.last().second)
        fake.on("POST /api/v1/family/members/m3") {
            family(member("m1", "Me", "me"), member("m3", "Gustav", memorial = true))
            MockResponse(200, body = """{"member":${member("m3", "Gustav", memorial = true)}}""")
        }
        switch().performClick()
        waitFor { runCatching { switch().assertIsOn() }.isSuccess }
    }

    @Test
    fun removing_asks_first_goes_back_once_and_says_nothing_is_gone_while_it_goes() {
        family(member("m1", "Me", "me"), member("m3", "Gustav"))
        fake.on("POST $REMOVE") {
            family(member("m1", "Me", "me"))
            Thread.sleep(400)
            MockResponse(200, body = "{}")
        }
        showMember("m3")
        waitFor { present("Remove Gustav…") }
        rule.onNodeWithText("Remove Gustav…").performClick()
        rule.onNodeWithText("Remove Gustav?").assertExists()
        rule.onNodeWithText("Their relationships go too. People in photos linked to them stay, unlinked.").assertExists()
        assertTrue(fake.posted.isEmpty())
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Remove Gustav…").performClick()
        rule.onNodeWithText("Remove").performClick()
        val until = System.nanoTime() + 1_500_000_000L
        while (taken.isEmpty() && System.nanoTime() < until) {
            assertTrue(none("No longer in your family."))
            Thread.sleep(20)
        }
        waitFor { taken.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(listOf("back"), taken.toList())
        assertEquals(listOf(REMOVE), fake.posted.map { it.first })
        assertTrue(none("No longer in your family."))
    }

    @Test
    fun a_member_who_is_not_in_the_family_any_more_is_said_so_with_the_way_back() {
        family(member("m1", "Me", "me"))
        showMember("m3")
        waitFor { present("No longer in your family.") }
        rule.onNodeWithText("Back").performClick()
        assertEquals(listOf("back"), taken.toList())
    }

    private fun showGroup(id: String?, onDone: () -> Unit = { taken += "done" }) =
        rule.setContent {
            FotelaTheme {
                val account = remember(round) { account("administrator") }
                GroupScreen(account, id, onDone)
            }
        }

    private fun typedIs(text: String) = runCatching { typed() == text }.getOrDefault(false)

    private fun typed() = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** The latest body that went to a group's route says this name and, where given, these members; any other key it holds is a failure. */
    private fun assertSent(name: String, members: List<String>?) {
        val body = JSONObject(fake.posted.last().second)
        assertEquals(name, body.getString("name").takeIf { body.has("name") })
        assertEquals(members, body.optJSONArray("members")?.let { a -> List(a.length()) { a.getString(it) } })
    }

    private fun people() {
        accounts(login("me", "Me", role = "administrator"), login("a2", "Ada"), login("a3", "Noor"), login("a4", "Beatrix", removed = true))
        groups(group("g1", "Cousins", "a2" to "Ada"))
    }

    @Test
    fun a_new_group_is_sent_with_the_trimmed_name_and_those_ticked() {
        people()
        showGroup(null)
        waitFor { present("Noor") }
        assertTrue("an account that was removed is not offered", none("Beatrix"))
        rule.onNodeWithText("Make").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("  Cousins  ")
        rule.onNodeWithText("Share a library or an album with Cousins and everyone in the group gets it, also people who join later.").assertExists()
        rule.onNodeWithText("Noor").performClick()
        rule.onNodeWithText("Ada").performClick()
        rule.onNodeWithText("Make").assertIsEnabled().performClick()
        waitFor { taken.isNotEmpty() }
        assertEquals(listOf(GROUP_NEW), fake.posted.map { it.first })
        assertSent("Cousins", listOf("a3", "a2"))
        assertEquals(listOf("done"), taken.toList())
    }

    @Test
    fun a_taken_name_is_said_and_what_was_typed_and_ticked_stays() {
        people()
        fake.onPost(GROUP_NEW, """{"error":"taken"}""", 409)
        showGroup(null)
        waitFor { present("Noor") }
        rule.onNode(hasSetTextAction()).performTextInput("Cousins")
        rule.onNodeWithText("Noor").performClick()
        rule.onNodeWithText("Make").performClick()
        waitFor { present("Another group already has that name.") }
        assertEquals("Cousins", typed())
        assertTrue(taken.isEmpty())
        rule.onNodeWithText("Noor").assertExists()
        rule.onNodeWithText("Make").assertIsEnabled()
    }

    @Test
    fun changing_a_group_sends_only_what_changed_and_nothing_changed_sends_nothing() {
        people()
        showGroup("g1")
        waitFor { present("Edit Cousins") && typedIs("Cousins") }
        rule.onNodeWithText("Save").performClick()
        waitFor { taken.isNotEmpty() }
        assertTrue(fake.posted.isEmpty())
        assertEquals(listOf("done"), taken.toList())
    }

    @Test
    fun a_renamed_group_sends_its_name_alone() {
        people()
        showGroup("g1")
        waitFor { present("Edit Cousins") && typedIs("Cousins") }
        rule.onNode(hasSetTextAction()).performTextReplacement("Cousins Kin")
        rule.onNodeWithText("Save").performClick()
        waitFor { taken.isNotEmpty() }
        assertEquals(listOf(GROUP_G1), fake.posted.map { it.first })
        assertSent("Cousins Kin", null)
    }

    @Test
    fun a_changed_list_of_members_sends_the_members_alone() {
        people()
        showGroup("g1")
        waitFor { present("Edit Cousins") && typedIs("Cousins") }
        rule.onNodeWithText("Noor").performClick()
        rule.onNodeWithText("Ada").performClick()
        rule.onNodeWithText("Save").performClick()
        waitFor { taken.isNotEmpty() }
        assertEquals(listOf(GROUP_G1), fake.posted.map { it.first })
        val body = JSONObject(fake.posted.last().second)
        assertFalse(body.has("name"))
        assertEquals(listOf("a3"), body.getJSONArray("members").let { a -> List(a.length()) { a.getString(it) } })
    }

    @Test
    fun removing_a_group_asks_first_and_closes_the_screen_once() {
        people()
        showGroup("g1")
        waitFor { present("Remove the group") }
        rule.onNodeWithText("Remove the group").performClick()
        rule.onNodeWithText("Remove the group Cousins?").assertExists()
        rule.onNodeWithText("What was shared with the group stops being shared with its members, unless it was also shared with them by name.").assertExists()
        assertTrue(fake.posted.isEmpty())
        groups()
        rule.onNode(hasText("Remove the group") and hasAnyAncestor(isDialog())).performClick()
        waitFor { taken.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(listOf("done"), taken.toList())
        assertEquals(listOf("/api/admin/groups/g1/remove"), fake.posted.map { it.first })
    }

    @Test
    fun a_group_that_is_gone_closes_the_screen() {
        people()
        groups()
        showGroup("g1")
        waitFor { taken.isNotEmpty() }
        assertEquals(listOf("done"), taken.toList())
    }

    @Test
    fun turning_the_phone_keeps_the_typed_name_and_the_ticks_also_after_the_group_was_read_again() {
        people()
        val turned = StateRestorationTester(rule)
        turned.setContent {
            FotelaTheme {
                val account = remember(round) { account("administrator") }
                GroupScreen(account, "g1") {}
            }
        }
        waitFor { present("Edit Cousins") && typedIs("Cousins") }
        rule.onNode(hasSetTextAction()).performTextReplacement("Cousins!")
        rule.onNodeWithText("Noor").performClick()
        turned.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("Cousins!", typed())
        groups(group("g1", "Cousins", "a2" to "Ada"))
        rule.runOnIdle { round++ }
        waitFor { fake.asked.count { it.startsWith("GET $GROUPS") } >= 2 }
        rule.waitForIdle()
        assertEquals("Cousins!", typed())
        turned.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("Cousins!", typed())
        rule.onNodeWithText("Save").performClick()
        waitFor { fake.posted.isNotEmpty() }
        assertEquals(GROUP_G1, fake.posted.last().first)
        assertSent("Cousins!", listOf("a2", "a3"))
    }

    // Pictures of the screens for a person to look at, in the app's files (see the report). Nothing is checked.
    @Test
    fun the_family_screens_are_written_out_for_looking_at() {
        everythingForAnAdministrator()
        fake.on(PEOPLE, """{"people":[{"person_id":"p1","name":"Ada B.","faces":3,"member":{"member_id":"m2","name":"Ada","has_account":true}}],"more":false}""")
        var dark by mutableStateOf(false)
        var scale by mutableFloatStateOf(1f)
        var screen by mutableStateOf("administrator")
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                FotelaTheme(isDark = dark) {
                    val administrator = remember(round) { account("administrator") }
                    val plain = remember(round) { account("member") }
                    when (screen) {
                        "administrator" -> FamilyScreen(administrator, {}, {}, {}, {}, {}, {})
                        "member" -> FamilyScreen(plain, {}, {}, {}, {}, {}, {})
                        "ada" -> MemberScreen(plain, "m2") {}
                        "edith" -> MemberScreen(plain, "m8") {}
                        "new" -> GroupScreen(administrator, null) {}
                        else -> GroupScreen(administrator, "g1") {}
                    }
                }
            }
        }
        fun shots(name: String) {
            rule.waitForIdle()
            for (night in listOf(false, true)) {
                rule.runOnIdle { dark = night }
                rule.waitForIdle()
                shot("$name-${if (night) "dark" else "light"}")
            }
            rule.runOnIdle { dark = false }
        }
        fun go(to: String) = rule.runOnIdle { screen = to }
        waitFor { present("Ada") }
        shots("list-administrator")
        rule.runOnIdle { scale = 2f }
        shot("list-font-2")
        rule.runOnIdle { scale = 1f }
        rule.onNodeWithText("Cousins").performClick()
        shots("list-group")
        go("member")
        waitFor { present("Ada") && none("Invite") }
        shots("list-member")
        go("ada")
        waitFor { present("Ada is your") }
        shots("member-with-account")
        rule.onNodeWithText("Ada is your").performClick()
        waitFor { present("Who is Ada to you?") }
        shots("relation-sheet")
        go("edith")
        waitFor { present("Remove Edith…") }
        shots("member-without-account")
        rule.onNodeWithText("Remove Edith…").performClick()
        shots("removing")
        rule.onNodeWithText("Cancel").performClick()
        go("new")
        waitFor { present("Noor") }
        rule.onNode(hasSetTextAction()).performTextInput("Cousins")
        rule.onNodeWithText("Noor").performClick()
        shot("group-new-keyboard")
        hideKeyboard()
        shots("group-new")
        go("changed")
        waitFor { present("Edit Cousins") && typedIs("Cousins") }
        rule.onNode(hasSetTextAction()).performTextReplacement("Cousins Kin")
        hideKeyboard()
        shots("group-changed")
        rule.runOnIdle { scale = 2f }
        shot("group-font-2")
        rule.runOnIdle { scale = 1f }
        rule.onNodeWithText("Remove the group").performClick()
        shots("group-removing")
        rule.onNodeWithText("Cancel").performClick()
        family(member("m1", "Me", "me"))
        accounts(login("me", "Me", role = "administrator"))
        invitations()
        groups()
        go("administrator")
        rule.runOnIdle { round++ }
        waitFor { none("Ada") }
        shots("list-empty")
        family(member("m1", "Me", "me"))
        go("member")
        waitFor { present("Nobody is connected to you yet.") }
        shots("list-member-empty")
    }

    private fun hideKeyboard() = rule.runOnIdle {
        val window = rule.activity.window
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
    }

    /** The whole screen, windows over it too, as a PNG in the test run's output folder. */
    private fun shot(name: String) {
        rule.waitForIdle()
        // A sheet or a dialog is still coming in.
        Thread.sleep(500)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        // Where the test run keeps what a test wants to leave behind; the app's files otherwise.
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let(::File) ?: File(context.filesDir, "shots")
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val FAMILY = "/api/v1/family"
        const val ACCOUNTS = "/api/v1/accounts"
        const val INVITATIONS = "/api/v1/invitations"
        const val GROUPS = "/api/v1/groups"
        const val PEOPLE = "/api/v1/libraries/family/people"
        const val RELATIONS = "/api/v1/family/relations"
        const val REMOVE = "/api/v1/family/members/m3/remove"
        const val GROUP_NEW = "/api/admin/groups"
        const val GROUP_G1 = "/api/admin/groups/g1"
    }
}
