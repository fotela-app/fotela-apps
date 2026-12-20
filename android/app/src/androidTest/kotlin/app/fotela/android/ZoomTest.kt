package app.fotela.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.viewer.ViewerPager
import app.fotela.android.ui.viewer.ZoomState
import app.fotela.android.ui.viewer.Zoomable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What fingers do in the viewer, on plain pages in place of pictures. */
@RunWith(AndroidJUnit4::class)
class ZoomTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val pager = PagerState { 2 }
    private val zoom = ZoomState()
    private var taps = 0
    private var closed = 0

    private fun show(zooms: Boolean = true) = screen.setContent {
        FotelaTheme {
            ViewerPager(pager, key = { it }) { page ->
                // A picture of the shape of the page, so that it can be moved both ways once zoomed.
                Zoomable(if (page == 0) zoom else ZoomState(), 0f, { taps++ }, { closed++ }, Modifier.testTag("page-$page"), zooms) {
                    Box(Modifier.fillMaxSize().background(Color.Gray))
                }
            }
        }
    }

    private fun touch(how: TouchInjectionScope.() -> Unit) {
        screen.onNodeWithTag("page-0").performTouchInput(how)
        screen.waitForIdle()
    }

    @Test
    fun a_double_tap_zooms_in_around_the_finger_and_another_shows_the_whole_picture() {
        show()
        touch { doubleClick(Offset(width * 0.25f, height * 0.25f)) }
        assertEquals(2.5f, zoom.scale, 0.01f)
        assertTrue("the place tapped did not stay under the finger", zoom.offset.x > 0 && zoom.offset.y > 0)
        touch { doubleClick() }
        assertEquals(1f, zoom.scale, 0.01f)
        assertEquals(Offset.Zero, zoom.offset)
        assertEquals("a double tap also counted as a tap", 0, taps)
    }

    @Test
    fun a_pinch_zooms_no_further_than_five_times() {
        show()
        repeat(3) {
            touch { pinch(center - Offset(50f, 0f), center - Offset(400f, 0f), center + Offset(50f, 0f), center + Offset(400f, 0f)) }
        }
        assertEquals(5f, zoom.scale, 0.01f)
        assertTrue("the picture is nowhere: ${zoom.offset}", zoom.offset.x.isFinite() && zoom.offset.y.isFinite())
        assertEquals(0, pager.currentPage)
    }

    @Test
    fun a_swipe_on_a_zoomed_picture_moves_it_and_the_page_turns_only_from_its_edge() {
        show()
        touch { doubleClick() }
        touch { swipe(center, center - Offset(200f, 0f)) }
        assertTrue("the picture did not move", zoom.offset.x < 0)
        assertEquals(0, pager.currentPage)
        repeat(6) { if (pager.currentPage == 0) touch { swipeLeft() } }
        assertEquals("the page does not turn from the picture's edge", 1, pager.currentPage)
    }

    @Test
    fun a_swipe_turns_the_page_of_a_whole_picture() {
        show()
        touch { swipeLeft() }
        assertEquals(1, pager.currentPage)
    }

    @Test
    fun a_long_pull_down_closes_and_a_short_one_goes_back() {
        show()
        touch { swipe(center, center + Offset(0f, 100f)) }
        assertEquals(0, closed)
        assertEquals(0f, zoom.pull, 0.01f)
        touch { swipe(center, center + Offset(0f, 900f)) }
        assertEquals(1, closed)
    }

    @Test
    fun a_video_does_not_zoom_but_is_pulled_down_like_a_photo() {
        show(zooms = false)
        touch { doubleClick() }
        touch { pinch(center - Offset(50f, 0f), center - Offset(400f, 0f), center + Offset(50f, 0f), center + Offset(400f, 0f)) }
        assertEquals(1f, zoom.scale, 0.01f)
        touch { swipe(center, center + Offset(0f, 900f)) }
        assertEquals(1, closed)
    }
}
