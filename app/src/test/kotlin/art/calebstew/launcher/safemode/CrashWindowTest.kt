package art.calebstew.launcher.safemode

import art.calebstew.launcher.safemode.CrashWindow.CRASHES_FOR_SAFE_MODE
import art.calebstew.launcher.safemode.CrashWindow.MAX_RECORDED
import art.calebstew.launcher.safemode.CrashWindow.STARTUP_WINDOW_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashWindowTest {
    @Test
    fun `a crash counts only within the window after home started in this process`() {
        assertFalse("home never started", CrashWindow.isStartupCrash(null, 5_000))
        assertTrue(CrashWindow.isStartupCrash(1_000, 1_000))
        assertTrue(CrashWindow.isStartupCrash(1_000, 1_000 + STARTUP_WINDOW_MS))
        assertFalse(CrashWindow.isStartupCrash(1_000, 1_001 + STARTUP_WINDOW_MS))
        assertFalse("before the start (clock confusion)", CrashWindow.isStartupCrash(1_000, 999))
    }

    @Test
    fun `safe mode after enough start-up crashes`() {
        var history = emptyList<Long>()
        repeat(CRASHES_FOR_SAFE_MODE - 1) { i ->
            history = CrashWindow.record(history, i.toLong())
            assertFalse(CrashWindow.shouldStartInSafeMode(history, tryOnce = false))
        }
        history = CrashWindow.record(history, 99)
        assertTrue(CrashWindow.shouldStartInSafeMode(history, tryOnce = false))
    }

    @Test
    fun `try again starts normally once, and one more crash is back in safe mode`() {
        val history = List(CRASHES_FOR_SAFE_MODE) { it.toLong() }
        assertFalse(CrashWindow.shouldStartInSafeMode(history, tryOnce = true))
        assertTrue(CrashWindow.shouldStartInSafeMode(CrashWindow.record(history, 10), tryOnce = false))
    }

    @Test
    fun `a healthy start clears the history`() {
        assertFalse(CrashWindow.shouldStartInSafeMode(CrashWindow.decode(null), tryOnce = false))
    }

    @Test
    fun `the history is bounded`() {
        var history = emptyList<Long>()
        repeat(MAX_RECORDED + 5) { history = CrashWindow.record(history, it.toLong()) }
        assertEquals(MAX_RECORDED, history.size)
        assertEquals((MAX_RECORDED + 4).toLong(), history.last())
    }

    @Test
    fun `stored history round-trips and tolerates garbage`() {
        val history = listOf(1_700_000_000_000L, 1_700_000_005_000L)
        assertEquals(history, CrashWindow.decode(CrashWindow.encode(history)))
        assertEquals(emptyList<Long>(), CrashWindow.decode(""))
        assertEquals(listOf(5L, 7L), CrashWindow.decode("5,x,, 7 ,"))
    }
}
