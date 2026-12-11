package art.calebstew.launcher.ui

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DrawerState.opening] changes only when the drawer turns towards open (#123): a drag that
 * springs back open or a cancelled back peek isn't a new opening, so search doesn't take focus
 * again. [DrawerState.isSettledOpen] is set only once the drawer comes to rest open.
 */
class DrawerStateTest {
    /** A frame every 16 ms, as fast as the animations ask for them. */
    private object Frames : MonotonicFrameClock {
        private var nanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            yield()
            nanos += 16_000_000L
            return onFrame(nanos)
        }
    }

    private fun drawerTest(block: suspend DrawerTest.() -> Unit) = runBlocking(Frames) {
        val job = Job()
        try {
            DrawerTest(CoroutineScope(coroutineContext + job), job).block()
        } finally {
            job.cancel()
        }
    }

    private class DrawerTest(scope: CoroutineScope, private val job: Job) {
        val drawer = DrawerState(scope, flingThresholdPx = 1_000f).apply { travelPx = TRAVEL }

        /** Lets running animations finish. */
        suspend fun idle() = job.children.toList().joinAll()
    }

    @Test
    fun swipeOpensOnceSettled() = drawerTest {
        drawer.dragBy(-TRAVEL * 0.7f)
        assertNull("mid-drag", drawer.opening)
        assertFalse(drawer.isSettledOpen)
        drawer.settle(velocityPx = 0f)
        assertEquals(DrawerOpening.Swipe, drawer.opening)
        assertFalse("still animating", drawer.isSettledOpen)
        idle()
        assertEquals(1f, drawer.progress)
        assertTrue(drawer.isSettledOpen)
    }

    @Test
    fun cancelledSwipeIsNoOpening() = drawerTest {
        drawer.dragBy(-TRAVEL * 0.2f)
        drawer.settle(velocityPx = 0f)
        assertNull(drawer.opening)
        idle()
        assertEquals(0f, drawer.progress)
        assertFalse(drawer.isSettledOpen)
    }

    @Test
    fun springBackKeepsOpening() = drawerTest {
        drawer.open()
        idle()
        assertEquals(DrawerOpening.Tap, drawer.opening)

        // Dragged part way down, then let go: back to open, still opened by the tap.
        drawer.dragBy(TRAVEL * 0.2f)
        assertFalse(drawer.isSettledOpen)
        drawer.settle(velocityPx = 0f)
        assertEquals(DrawerOpening.Tap, drawer.opening)
        idle()
        assertTrue(drawer.isSettledOpen)
    }

    @Test
    fun cancelledBackPeekKeepsOpening() = drawerTest {
        drawer.dragBy(-TRAVEL * 0.7f)
        drawer.settle(velocityPx = 0f)
        idle()

        val back = drawer.startBack()
        back.onProgress(0.5f)
        assertFalse(drawer.isSettledOpen)
        back.onCancel()
        assertEquals(DrawerOpening.Swipe, drawer.opening)
        idle()
        assertEquals(1f, drawer.progress)
        assertTrue(drawer.isSettledOpen)

        // Completed, it closes.
        drawer.startBack().onBack()
        assertNull(drawer.opening)
        idle()
        assertEquals(0f, drawer.progress)
    }

    private companion object {
        const val TRAVEL = 1_000f
    }
}
