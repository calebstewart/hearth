package art.calebstew.launcher.ui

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
    fun `a cell just tall enough for icon and label keeps both`() {
        val exact = IconSize + IconPadding * 2 + LabelHeight
        assertEquals(IconFit(IconSize, showLabel = true), fitIcon(100.dp, exact))
    }

    @Test
    fun `short landscape cells drop the label before shrinking the icon`() {
        // Room for a full icon, but not its label.
        val fit = fitIcon(150.dp, IconSize + IconPadding * 2 + 10.dp)
        assertFalse(fit.showLabel)
        assertEquals(IconSize, fit.size)
    }

    @Test
    fun `shorter cells shrink the icon to fit`() {
        // About 54 dp: a 5-row grid in landscape on a phone.
        val fit = fitIcon(120.dp, 54.dp)
        assertFalse(fit.showLabel)
        assertEquals(54.dp - IconPadding * 2, fit.size)
    }

    @Test
    fun `narrow cells shrink the icon too`() {
        val fit = fitIcon(50.dp, 200.dp)
        assertTrue(fit.showLabel)
        assertEquals(50.dp - IconPadding * 2, fit.size)
    }

    @Test
    fun `icons never shrink below the minimum`() {
        assertEquals(MinIconSize, fitIcon(10.dp, 10.dp).size)
    }
}
