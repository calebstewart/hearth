package art.calebstew.launcher.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    @Test
    fun `portrait-sized cells keep full-size labelled icons`() {
        // A 5x5 grid on a typical phone in portrait: about 80 x 110 dp cells.
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(80.dp, 110.dp))
    }

    @Test
    fun `a typical phone at 5x5 keeps full-size labelled icons`() {
        // A 411 dp wide phone: (411 - 16) / 5 dp wide cells, rows of 90 dp and more.
        listOf(90.dp, 100.dp, 120.dp).forEach { assertEquals(IconFit(IconSize, showLabel = true), fitIcon(79.dp, it)) }
    }

    @Test
    fun `a cell just tall enough for icon and label keeps both`() {
        val exact = IconSize + IconPadding * 2 + LabelHeight
        assertEquals(90.dp, exact)
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(100.dp, exact))
    }

    @Test
    fun `short portrait rows shrink the icon to keep its label`() {
        // 5x6 on a 360x780 dp phone with 3-button navigation (#109).
        assertEquals(IconFit(43.dp, showLabel = true), fitIcon(68.8.dp, 77.dp))
        // 5x5 there, with an event under At a Glance.
        assertEquals(IconFit(53.dp, showLabel = true), fitIcon(68.8.dp, 87.dp))
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(68.8.dp, 90.dp))
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(68.8.dp, 100.dp))
    }

    @Test
    fun `at a large font size labels take more room, and go last`() {
        // Font scaling is non-linear for large text: a 16 sp line is about 20 dp, not 20.8.
        val label = labelHeight(Density(1f, fontScale = 1.3f))
        assertTrue("label $label", label > LabelHeight + 3.dp && label <= 6.dp + 20.8.dp)
        // 77 dp: an icon over the label would be under 40 dp, the minimum. The label goes,
        // and the icon fits the cell alone.
        assertEquals(IconFit(IconSize, showLabel = false), fitIcon(68.8.dp, 77.dp, label))
        fitIcon(68.8.dp, 87.dp, label).let {
            assertTrue(it.showLabel)
            assertDp(87.dp - IconPadding * 2 - label, it.size)
        }
        fitIcon(68.8.dp, 90.dp, label).let {
            assertTrue(it.showLabel)
            assertDp(90.dp - IconPadding * 2 - label, it.size)
        }
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(68.8.dp, 100.dp, label))
    }

    @Test
    fun `the default font scale's label height is LabelHeight`() {
        assertEquals(LabelHeight, labelHeight(Density(1f, fontScale = 1f)))
        assertEquals(LabelHeight, labelHeight(Density(3f, fontScale = 1f)))
    }

    @Test
    fun `labels go only when the icon would be smaller than the minimum`() {
        val justEnough = MinLabelledIconSize + IconPadding * 2 + LabelHeight
        assertEquals(IconFit(MinLabelledIconSize, showLabel = true), fitIcon(80.dp, justEnough))
        assertFalse(fitIcon(80.dp, justEnough - 0.5.dp).showLabel)
    }

    @Test
    fun `short landscape cells drop the label before shrinking the icon`() {
        // Room for a full icon, but not its label.
        val fit = fitIcon(150.dp, IconSize + IconPadding * 2 + 10.dp, minLabelled = IconSize)
        assertFalse(fit.showLabel)
        assertEquals(IconSize, fit.size)
    }

    @Test
    fun `shorter cells shrink the icon to fit`() {
        // About 54 dp: a 5-row grid in landscape on a phone.
        listOf(MinLabelledIconSize, IconSize).forEach { min ->
            val fit = fitIcon(120.dp, 54.dp, minLabelled = min)
            assertFalse(fit.showLabel)
            assertEquals(54.dp - IconPadding * 2, fit.size)
        }
    }

    @Test
    fun `narrow cells shrink the icon too`() {
        val fit = fitIcon(50.dp, 200.dp)
        assertTrue(fit.showLabel)
        assertEquals(50.dp - IconPadding * 2, fit.size)
    }

    @Test
    fun `with names hidden icons fit the cell alone, up to the normal size`() {
        // Tall cells: same size as with a label (no growth), just no label.
        assertEquals(IconFit(IconSize, showLabel = false), fitIcon(80.dp, 110.dp, labels = false))
        // Short portrait rows: the icon takes the label's height back.
        assertEquals(IconFit(IconSize, showLabel = false), fitIcon(68.8.dp, 77.dp, labels = false))
        assertEquals(IconFit(50.dp, showLabel = false), fitIcon(68.8.dp, 62.dp, labels = false))
        // Landscape too, and the width still limits it.
        assertEquals(IconFit(IconSize, showLabel = false), fitIcon(150.dp, 80.dp, minLabelled = IconSize, labels = false))
        assertEquals(IconFit(38.dp, showLabel = false), fitIcon(50.dp, 200.dp, labels = false))
    }

    @Test
    fun `icons never shrink below the minimum`() {
        assertEquals(MinIconSize, fitIcon(10.dp, 10.dp).size)
        assertEquals(MinIconSize, fitDockIcon(10.dp))
    }

    @Test
    fun `dock icons only depend on the slot width`() {
        assertEquals(IconSize, fitDockIcon(79.dp))
        assertEquals(IconSize, fitDockIcon(68.8.dp))
        assertEquals(40.dp, fitDockIcon(52.dp))
    }

    @Test
    fun `the icon size setting is the most an icon grows to`() {
        // Tall 80 x 110 dp cells: each preset as it is, up to the width (80 less padding).
        assertEquals(IconFit(48.dp, showLabel = true), fitIcon(80.dp, 110.dp, maxSize = 48.dp))
        assertEquals(IconFit(64.dp, showLabel = true), fitIcon(80.dp, 110.dp, maxSize = 64.dp))
        assertEquals(IconFit(68.dp, showLabel = true), fitIcon(80.dp, 110.dp, maxSize = 72.dp))
        // Room for exactly a large icon and its label.
        assertEquals(IconFit(64.dp, showLabel = true), fitIcon(100.dp, 64.dp + IconPadding * 2 + LabelHeight, maxSize = 64.dp))
        // Wide cells: only the setting limits it.
        assertEquals(IconFit(72.dp, showLabel = true), fitIcon(120.dp, 140.dp, maxSize = 72.dp))
        // Hiding names doesn't make icons bigger than the setting either.
        assertEquals(IconFit(48.dp, showLabel = false), fitIcon(80.dp, 110.dp, labels = false, maxSize = 48.dp))
    }

    @Test
    fun `big icons still shrink to fit short cells, then drop their labels`() {
        // The 5x6 rows of a small phone (#109): an extra large icon shrinks as a medium one does.
        assertEquals(fitIcon(68.8.dp, 77.dp), fitIcon(68.8.dp, 77.dp, maxSize = 72.dp))
        assertEquals(IconFit(43.dp, showLabel = true), fitIcon(68.8.dp, 77.dp, maxSize = 64.dp))
        // Below the smallest labelled size, the label goes.
        assertFalse(fitIcon(80.dp, 50.dp, maxSize = 72.dp).showLabel)
        // Rows with room for a medium icon and its label hold an extra large one at medium size.
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(68.8.dp, 90.dp, maxSize = 72.dp))
    }

    @Test
    fun `in landscape labels go as soon as an icon of the chosen size and its label don't fit`() {
        val cell = 48.dp + IconPadding * 2 + LabelHeight
        // A small icon and its label fit; a large one would have to shrink, so the label goes.
        assertEquals(IconFit(48.dp, showLabel = true), fitIcon(150.dp, cell, minLabelled = 48.dp, maxSize = 48.dp))
        assertEquals(IconFit(64.dp, showLabel = false), fitIcon(150.dp, cell, minLabelled = 64.dp, maxSize = 64.dp))
        // A minimum above the setting is capped at it.
        assertTrue(fitIcon(150.dp, cell, minLabelled = 64.dp, maxSize = 48.dp).showLabel)
    }

    @Test
    fun `dock and drawer icons take the setting where the width allows`() {
        assertEquals(48.dp, fitDockIcon(79.dp, 48.dp))
        assertEquals(64.dp, fitDockIcon(79.dp, 64.dp))
        assertEquals(67.dp, fitIconWidth(79.dp, 72.dp))
        assertEquals(72.dp, fitIconWidth(98.75.dp, 72.dp))
        assertEquals(MinIconSize, fitIconWidth(10.dp, 72.dp))
    }

    @Test
    fun `drawer icons up to medium are never shrunk to their column`() {
        // A 304 dp drawer (largest display size) in 5 columns: 60.8 dp columns.
        assertEquals(IconSize, fitDrawerIcon(60.8.dp, IconSize))
        assertEquals(48.dp, fitDrawerIcon(60.8.dp, 48.dp))
        assertEquals(IconSize, fitDrawerIcon(60.8.dp, 72.dp))
        assertEquals(IconSize, fitDrawerIcon(10.dp, IconSize))
        // Room for more: larger presets grow to the column.
        assertEquals(67.dp, fitDrawerIcon(79.dp, 72.dp))
        assertEquals(72.dp, fitDrawerIcon(98.75.dp, 72.dp))
    }

    private fun assertDp(expected: Dp, actual: Dp) = assertEquals(expected.value, actual.value, 0.01f)
}
