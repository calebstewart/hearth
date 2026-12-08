package art.calebstew.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPillTest {
    // A 2400 px screen with a 100 px status bar and a 60 px navigation bar; 52/12/16 px
    // stand in for the dp values.
    private val pill = pillGeometry(
        screenHeightPx = 2400f,
        statusTopPx = 100f,
        navBottomPx = 60f,
        heightPx = 52f,
        openPaddingPx = 12f,
        bottomMarginPx = 16f,
    )

    @Test
    fun `open header sits under the status bar`() {
        assertEquals(112f, pill.openTopPx)
        assertEquals(164f, pill.openBottomPx)
    }

    @Test
    fun `parked header lands exactly in home's pill spot`() {
        // Home's pill: bottom 16 px above the navigation bar.
        val homePillTop = 2400f - 60f - 16f - 52f
        assertEquals(homePillTop, pill.openTopPx + pill.travelPx)
    }

    @Test
    fun `travel never collapses to zero`() {
        val tiny = pillGeometry(100f, 50f, 40f, 52f, 12f, 16f)
        assertEquals(1f, tiny.travelPx)
    }

    @Test
    fun `closed, only the header is drawn and hit-tested`() {
        assertEquals(pill.openTopPx to pill.openBottomPx, drawerClip(0f, pill, 2400f))
    }

    @Test
    fun `opening uncovers everything below the header and lifts the top edge`() {
        val (top, bottom) = drawerClip(0.5f, pill, 2400f)
        assertEquals(56f, top)
        assertEquals(2400f, bottom)
        assertEquals(0f to 2400f, drawerClip(1f, pill, 2400f))
    }

    @Test
    fun `clip top only rises as progress grows`() {
        var last = Float.MAX_VALUE
        for (i in 0..100) {
            val top = drawerClip(i / 100f, pill, 2400f).first
            assertTrue(top <= last)
            last = top
        }
    }

    @Test
    fun `nothing behind the pill shows while parked`() {
        assertEquals(0f, drawerSheetAlpha(0f))
        assertEquals(0f, drawerBodyAlpha(0f))
        assertEquals(1f, drawerSheetAlpha(1f))
        assertEquals(1f, drawerBodyAlpha(1f))
        // The sheet is in before the content on it.
        assertTrue(drawerSheetAlpha(0.2f) > drawerBodyAlpha(0.2f))
    }

    @Test
    fun `lerp blends the parked and open styles`() {
        assertEquals(20f, lerp(20f, 16f, 0f))
        assertEquals(18f, lerp(20f, 16f, 0.5f))
        assertEquals(16f, lerp(20f, 16f, 1f))
    }
}
