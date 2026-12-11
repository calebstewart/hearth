package art.calebstew.launcher.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

/** Predictive back on the drawer ([DrawerState.startBack]): where it heads after (#110). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DrawerBackTest {
    /** Never runs what it's given: the drawer's animations stay where they start, and only [DrawerState.target] moves. */
    private val paused = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
    }

    private fun openDrawer() = DrawerState(CoroutineScope(Job() + paused), flingThresholdPx = 100f).apply {
        snapTo(1f)
        open()
    }

    @Test
    fun cancelledWhileOpenStaysOpen() {
        val drawer = openDrawer()

        val back = drawer.startBack()
        back.onProgress(0.5f)
        back.onCancel()

        assertEquals(1f, drawer.target)
    }

    @Test
    fun cancelledWhileClosingKeepsClosing() {
        val drawer = openDrawer()
        // Flung closed: still most of the way open when the back gesture starts.
        drawer.settle(velocityPx = 1000f)
        assertEquals(0f, drawer.target)

        val back = drawer.startBack()
        back.onProgress(0.5f)
        back.onCancel()

        assertEquals(0f, drawer.target)
    }

    @Test
    fun sinksWithTheGestureThenCloses() {
        val drawer = openDrawer()

        val back = drawer.startBack()
        back.onProgress(1f)
        assertEquals(0.88f, drawer.progress, 0.001f)
        back.onBack()

        assertEquals(0f, drawer.target)
    }
}
