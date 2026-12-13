package art.calebstew.launcher.ui

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Polish batch (#128): haptic types, the drawer's open threshold, and *Move to page N* targets. */
class HomePolishTest {
    @Test
    fun `each haptic moment has one feedback type`() {
        assertEquals(HapticFeedbackType.GestureEnd, HapticEvent.Drop.feedbackType())
        assertEquals(HapticFeedbackType.LongPress, HapticEvent.LongPress.feedbackType())
        assertEquals(HapticFeedbackType.SegmentTick, HapticEvent.FolderArmed.feedbackType())
        assertEquals(HapticFeedbackType.SegmentTick, HapticEvent.ReflowStart.feedbackType())
        assertEquals(HapticFeedbackType.SegmentTick, HapticEvent.TargetHover.feedbackType())
        assertEquals(HapticFeedbackType.GestureThresholdActivate, HapticEvent.DrawerThreshold.feedbackType())
        assertEquals(HapticFeedbackType.GestureThresholdActivate, HapticEvent.SwipeDismiss.feedbackType())
        assertEquals(HapticFeedbackType.SegmentFrequentTick, HapticEvent.PageSnap.feedbackType())
    }

    @Test
    fun `the drawer ticks once, as a swipe up passes the point where letting go opens it`() {
        assertTrue(crossesOpenThreshold(0.4f, 0.6f))
        assertTrue(crossesOpenThreshold(OPEN_THRESHOLD, 0.51f))
        assertFalse(crossesOpenThreshold(0.6f, 0.7f))
        assertFalse(crossesOpenThreshold(0.1f, 0.5f))
        // Closing past it doesn't.
        assertFalse(crossesOpenThreshold(0.6f, 0.4f))
    }

    @Test
    fun `the drawer state calls back at the threshold while dragged open`() {
        val drawer = DrawerState(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), flingThresholdPx = 100f)
        drawer.travelPx = 100f
        var ticks = 0
        drawer.onOpenThreshold = { ticks++ }
        drawer.dragBy(-30f)
        assertEquals(0, ticks)
        drawer.dragBy(-30f)
        assertEquals(1, ticks)
        drawer.dragBy(-30f)
        drawer.dragBy(40f)
        drawer.dragBy(-20f)
        assertEquals("again after going back below it", 2, ticks)
    }

    @Test
    fun `move to page offers every other page with room, then a new page`() {
        val cells = 4
        assertEquals(listOf(1, 2, 3), moveToPageTargets(from = 0, pageCount = 3, taken = mapOf(0 to 2, 1 to 1, 2 to 3), cellsPerPage = cells))
        // Page 1 full.
        assertEquals(listOf(2, 3), moveToPageTargets(from = 0, pageCount = 3, taken = mapOf(0 to 2, 1 to 4, 2 to 3), cellsPerPage = cells))
        // Alone on the last page: a new page would change nothing.
        assertEquals(listOf(0), moveToPageTargets(from = 1, pageCount = 2, taken = mapOf(0 to 2, 1 to 1), cellsPerPage = cells))
        // Alone on the only page.
        assertEquals(emptyList<Int>(), moveToPageTargets(from = 0, pageCount = 1, taken = mapOf(0 to 1), cellsPerPage = cells))
        // Not alone on the only page.
        assertEquals(listOf(1), moveToPageTargets(from = 0, pageCount = 1, taken = mapOf(0 to 3), cellsPerPage = cells))
    }
}
