package art.calebstew.launcher.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class DotColorTest {
    private val red = 0xFFE53935.toInt()
    private val blue = 0xFF1E88E5.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val transparentGreen = 0x2000FF00

    /** A [size]² icon: [main] everywhere except the first [otherRows] rows of [other]. */
    private fun icon(size: Int, main: Int, other: Int, otherRows: Int) =
        IntArray(size * size) { i -> if (i / size < otherRows) other else main }

    @Test
    fun `picks the most common saturated colour`() {
        assertEquals(red, dominantColor(icon(48, main = red, other = blue, otherRows = 10), 48))
        assertEquals(blue, dominantColor(icon(48, main = blue, other = red, otherRows = 10), 48))
    }

    @Test
    fun `white background doesn't win over a smaller coloured logo`() {
        // A mostly white icon with a red logo: white has no saturation, so it scores nothing.
        assertEquals(red, dominantColor(icon(48, main = white, other = red, otherRows = 8), 48))
    }

    @Test
    fun `ignores transparent pixels`() {
        assertEquals(blue, dominantColor(icon(48, main = transparentGreen, other = blue, otherRows = 4), 48))
    }

    @Test
    fun `grey or empty icons fall back to grey`() {
        val grey = 0xFF757575.toInt()
        assertEquals(grey, dominantColor(IntArray(16 * 16) { white }, 16))
        assertEquals(grey, dominantColor(IntArray(0), 0))
    }

    @Test
    fun `muting blends towards white`() {
        assertEquals(white, muted(red, 1f))
        assertEquals(red, muted(red, 0f))
        // 54% white over pure black is a light grey.
        assertEquals(0xFF8A8A8A.toInt(), muted(0xFF000000.toInt(), 0.54f))
    }

    @Test
    fun `hsv matches android's conversion`() {
        val hsv = FloatArray(3)
        rgbToHsv(0xFF0000FF.toInt(), hsv)
        assertEquals(240f, hsv[0], 0.01f)
        assertEquals(1f, hsv[1], 0.01f)
        assertEquals(1f, hsv[2], 0.01f)
        rgbToHsv(0xFFFF00FF.toInt(), hsv)
        assertEquals(300f, hsv[0], 0.01f)
        rgbToHsv(0xFF808080.toInt(), hsv)
        assertEquals(0f, hsv[1], 0.01f)
    }
}
