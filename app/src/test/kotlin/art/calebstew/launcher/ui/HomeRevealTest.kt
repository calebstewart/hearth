package art.calebstew.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When home plays its reveal after an app ([shouldRevealHome]), and how it looks (#121). */
class HomeRevealTest {
    @Test
    fun revealsWithAnimationsOnAndNothingOpen() {
        assertTrue(shouldRevealHome(animatorDurationScale = 1f, animatorsEnabled = true, overlayOpen = false))
        assertTrue(shouldRevealHome(animatorDurationScale = 0.5f, animatorsEnabled = true, overlayOpen = false))
    }

    @Test
    fun notWithTheDurationScaleAtZero() {
        assertFalse(shouldRevealHome(animatorDurationScale = 0f, animatorsEnabled = true, overlayOpen = false))
    }

    @Test
    fun notWithAnimatorsOff() {
        assertFalse(shouldRevealHome(animatorDurationScale = 1f, animatorsEnabled = false, overlayOpen = false))
    }

    @Test
    fun notOverTheDrawerOrAFolder() {
        assertFalse(shouldRevealHome(animatorDurationScale = 1f, animatorsEnabled = true, overlayOpen = true))
    }

    @Test
    fun growsAndFadesInToFullSize() {
        assertEquals(REVEAL_START_SCALE, revealScale(0f), 0.0001f)
        assertEquals(0f, revealAlpha(0f), 0.0001f)
        assertEquals(1f, revealScale(1f), 0.0001f)
        assertEquals(1f, revealAlpha(1f), 0.0001f)
        assertEquals((REVEAL_START_SCALE + 1f) / 2, revealScale(0.5f), 0.0001f)
        // Kept in range, should the curve ever overshoot.
        assertEquals(1f, revealScale(1.2f), 0.0001f)
        assertEquals(0f, revealAlpha(-0.1f), 0.0001f)
    }

    @Test
    fun startsOnlySlightlySmallerAndIsShort() {
        assertTrue(REVEAL_START_SCALE in 0.9f..0.95f)
        assertTrue(REVEAL_MS in 200..300)
    }
}
