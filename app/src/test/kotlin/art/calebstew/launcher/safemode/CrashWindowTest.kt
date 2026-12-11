package art.calebstew.launcher.safemode

import art.calebstew.launcher.safemode.CrashWindow.CRASHES_FOR_SAFE_MODE
import art.calebstew.launcher.safemode.CrashWindow.HEALTHY_AFTER_MS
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
    fun `a crash anywhere in the window adds to the history`() {
        val start = 1_000L
        for (offset in listOf(30_000L, 40_000L, STARTUP_WINDOW_MS)) {
            assertTrue("counts at $offset", CrashWindow.isStartupCrash(start, start + offset))
            // The healthy reset must not have cleared the history before a counted crash.
            assertTrue("history cleared before a crash at $offset", offset < HEALTHY_AFTER_MS)
            assertFalse("healthy at $offset", CrashWindow.isHealthy(start, start + offset))
        }
        assertFalse("just past the window", CrashWindow.isStartupCrash(start, start + STARTUP_WINDOW_MS + 1))
        assertTrue(CrashWindow.isHealthy(start, start + HEALTHY_AFTER_MS))
    }

    @Test
    fun `three crashes late in the window reach safe mode`() {
        // Each start crashes at 40 s: past the old 30 s healthy reset, inside the window.
        var history = emptyList<Long>()
        repeat(CRASHES_FOR_SAFE_MODE) { i ->
            val start = i * 1_000_000L
            val crashAt = start + 40_000L
            assertTrue(CrashWindow.isStartupCrash(start, crashAt))
            if (CrashWindow.isHealthy(start, crashAt)) history = emptyList() // the reset ran first
            history = CrashWindow.record(history, crashAt)
        }
        assertTrue(CrashWindow.shouldStartInSafeMode(history, tryOnceFor = null))
    }

    @Test
    fun `safe mode after enough start-up crashes`() {
        var history = emptyList<Long>()
        repeat(CRASHES_FOR_SAFE_MODE - 1) { i ->
            history = CrashWindow.record(history, i.toLong())
            assertFalse(CrashWindow.shouldStartInSafeMode(history, tryOnceFor = null))
        }
        history = CrashWindow.record(history, 99)
        assertTrue(CrashWindow.shouldStartInSafeMode(history, tryOnceFor = null))
    }

    @Test
    fun `try again starts normally once, and one more crash is back in safe mode`() {
        val history = List(CRASHES_FOR_SAFE_MODE) { it.toLong() }
        assertFalse(CrashWindow.shouldStartInSafeMode(history, tryOnceFor = history))
        // Still back in safe mode if clearing the try failed and it's still stored.
        assertTrue(CrashWindow.shouldStartInSafeMode(CrashWindow.record(history, 10), tryOnceFor = history))
        assertTrue(CrashWindow.shouldStartInSafeMode(CrashWindow.record(history, 10), tryOnceFor = null))
    }

    @Test
    fun `a stale try from an earlier crash loop doesn't skip safe mode`() {
        val earlier = List(CRASHES_FOR_SAFE_MODE) { it.toLong() }
        val now = List(CRASHES_FOR_SAFE_MODE) { 100 + it.toLong() }
        assertTrue(CrashWindow.shouldStartInSafeMode(now, tryOnceFor = earlier))
        // A full history that drops its oldest entry still differs.
        val full = List(CrashWindow.MAX_RECORDED) { it.toLong() }
        assertTrue(CrashWindow.shouldStartInSafeMode(CrashWindow.record(full, 99), tryOnceFor = full))
    }

    @Test
    fun `the plain fallback after safe mode itself crashes repeatedly`() {
        assertFalse(CrashWindow.useFallback(List(CRASHES_FOR_SAFE_MODE - 1) { it.toLong() }))
        assertTrue(CrashWindow.useFallback(List(CRASHES_FOR_SAFE_MODE) { it.toLong() }))
    }

    @Test
    fun `a healthy start clears the history`() {
        assertFalse(CrashWindow.shouldStartInSafeMode(CrashWindow.decode(null), tryOnceFor = null))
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
