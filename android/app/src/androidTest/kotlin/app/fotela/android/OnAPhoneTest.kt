package app.fotela.android

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.ContentHasher
import uniffi.fotela_app_core.apiVersions

@RunWith(AndroidJUnit4::class)
class OnAPhoneTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test
    fun the_core_answers_on_a_phone() {
        assertEquals(listOf(1u), apiVersions())
        ContentHasher().use {
            it.update("abc".toByteArray())
            assertEquals("6437b3ac38465133ffb63b75273a8db548c558465d79db03fd359c6cd5bd9d85", it.finish())
        }
    }

    @Test
    fun each_of_the_four_places_opens() {
        for (place in listOf("Search", "Albums", "More", "Photos")) {
            val item = screen.onNode(hasText(place) and isSelectable())
            item.performClick()
            item.assertIsSelected()
        }
    }

    @Test
    fun a_full_screen_covers_the_bar_and_closes_back_to_where_it_was_opened() {
        screen.onNode(hasText("More") and isSelectable()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(hasText("Set up sync")).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Set up sync").performClick()
        screen.onNode(hasText("Albums") and isSelectable()).assertDoesNotExist()
        screen.onNodeWithContentDescription("Close").performClick()
        screen.onNode(hasText("More") and isSelectable()).assertIsSelected()
    }
}
