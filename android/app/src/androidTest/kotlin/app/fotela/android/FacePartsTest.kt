package app.fotela.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.people.PersonPicker
import app.fotela.android.ui.people.TickableFace
import app.fotela.android.ui.people.UnsavedBanner
import app.fotela.faces.Outgoing
import app.fotela.faces.PersonPick
import app.fotela.server.ServerException
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.FaceBox
import uniffi.fotela_app_core.NamedPerson

/** The pieces the screens about people, the review and the viewer share. */
@RunWith(AndroidJUnit4::class)
class FacePartsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val face = Face("a", FaceBox(1000u, 1000u, 2000u, 2000u))

    @After fun tidy() = fake.close()

    @Test
    fun answers_that_stopped_are_counted_and_can_be_sent_again_unless_a_login_is_needed() {
        var outgoing by mutableStateOf(Outgoing(waiting = 2))
        var again = 0
        rule.setContent { FotelaTheme { UnsavedBanner(outgoing, { again++ }) } }
        rule.onNodeWithText("not saved", substring = true).assertDoesNotExist()
        outgoing = Outgoing(waiting = 2, stopped = IOException("gone"))
        rule.onNodeWithText("2 answers are not saved yet.").assertExists()
        rule.onNodeWithText(context.getString(R.string.try_again)).performClick()
        rule.waitForIdle()
        assertEquals(1, again)
        outgoing = Outgoing(waiting = 1, stopped = ServerException(401, "not_logged_in", null), loggedOut = true)
        rule.onNodeWithText("1 answer is not saved yet.").assertExists()
        rule.onNodeWithText(context.getString(R.string.server_log_in_again)).assertExists()
        rule.onNodeWithText(context.getString(R.string.try_again)).assertDoesNotExist()
        outgoing = Outgoing(refused = ServerException(404, "not_found", "there is no such person"))
        rule.onNodeWithText(context.getString(R.string.answer_refused)).assertExists()
        rule.onNodeWithText("there is no such person", substring = true).assertExists()
    }

    @Test
    fun a_name_picks_who_is_offered_and_the_empty_field_picks_nobody() {
        val library = fake.library()
        val people = listOf(NamedPerson("p1", "Beatrix", 9u, face, null), NamedPerson("p2", "Cleo", 1u, null, null))
        var typed by mutableStateOf("")
        val picked = ArrayList<PersonPick>()
        rule.setContent { FotelaTheme { PersonPicker(library, people, typed, { typed = it }, { picked += it }, imageLoader = fake.images(context)) } }
        val field = rule.onNodeWithText(context.getString(R.string.person_name))
        rule.onNodeWithText("9 photos").assertExists()
        rule.onNodeWithText("1 photo").assertExists()
        field.performClick()
        field.performImeAction()
        rule.waitForIdle()
        assertEquals(emptyList<PersonPick>(), picked)
        field.performTextInput("Gustav")
        rule.onNodeWithText("New person: Gustav").performClick()
        typed = ""
        field.performTextInput("bea")
        field.performImeAction()
        rule.waitForIdle()
        assertEquals(listOf(PersonPick.New("Gustav"), PersonPick.Known(people[0])), picked)
    }

    @Test
    fun a_face_says_whether_it_is_ticked() {
        val library = fake.library()
        var ticked by mutableStateOf(true)
        rule.setContent { FotelaTheme { Column { TickableFace(library, face, 3, ticked, { ticked = !ticked }, 56.dp, 14.dp, imageLoader = fake.images(context)) } } }
        rule.onNodeWithContentDescription("Face 3").assertIsOn().performClick()
        rule.onNodeWithContentDescription("Face 3").assertIsOff()
    }
}
