package art.calebstew.launcher.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastColorTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val darkMenu = 0xFF2B2930.toInt() // Material 3 dark surfaceContainer
    private val lightMenu = 0xFFF3EDF7.toInt() // Material 3 light surfaceContainer

    @Test
    fun `contrast ratio follows WCAG`() {
        assertEquals(21.0, contrastRatio(white, black), 0.01)
        assertEquals(1.0, contrastRatio(darkMenu, darkMenu), 0.0001)
        assertEquals(contrastRatio(white, darkMenu), contrastRatio(darkMenu, white), 0.0)
    }

    @Test
    fun `colours with enough contrast are kept, made opaque`() {
        val red = 0xFFD32F2F.toInt()
        assertTrue(contrastRatio(red, white) >= MIN_NOTIFICATION_CONTRAST)
        assertEquals(red, ensureContrast(red, white))
        assertEquals(red, ensureContrast(red and 0x00FFFFFF, white))
    }

    @Test
    fun `dark colours are lightened on a dark menu, just enough`() {
        val navy = 0xFF1A237E.toInt()
        val adjusted = ensureContrast(navy, darkMenu)
        val ratio = contrastRatio(adjusted, darkMenu)
        assertTrue("ratio $ratio", ratio >= MIN_NOTIFICATION_CONTRAST)
        assertTrue("barely more than needed: $ratio", ratio < MIN_NOTIFICATION_CONTRAST + 0.2)
        assertTrue(relativeLuminance(adjusted) > relativeLuminance(navy))
        // Same hue, so still recognisably the app's colour.
        assertEquals(rgbToHsl(navy).first, rgbToHsl(adjusted).first, 2.0)
    }

    @Test
    fun `light colours are darkened on a light menu`() {
        val yellow = 0xFFFFEB3B.toInt()
        val adjusted = ensureContrast(yellow, lightMenu)
        assertTrue(contrastRatio(adjusted, lightMenu) >= MIN_NOTIFICATION_CONTRAST)
        assertTrue(relativeLuminance(adjusted) < relativeLuminance(yellow))
        assertEquals(rgbToHsl(yellow).first, rgbToHsl(adjusted).first, 2.0)
    }

    @Test
    fun `an unreachable ratio gives the extreme`() {
        // Mid grey: black contrasts more (about 4.7 against 4.5 for white), but not 15:1.
        val grey = 0xFF777777.toInt()
        assertEquals(black, ensureContrast(0xFF707070.toInt(), grey, minRatio = 15.0))
    }

    @Test
    fun `hsl round-trips`() {
        listOf(0xFF1A237E, 0xFFFFEB3B, 0xFFD32F2F, 0xFF00897B, 0xFF808080, 0xFF000000, 0xFFFFFFFF).map { it.toInt() }.forEach { c ->
            val (h, s, l) = rgbToHsl(c)
            assertEquals(Integer.toHexString(c), c, hslToRgb(h, s, l))
        }
    }
}
