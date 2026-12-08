package art.calebstew.launcher

import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrientationTest {
    @Test
    fun `phones stay in portrait by default`() {
        assertEquals(SCREEN_ORIENTATION_NOSENSOR, homeOrientation(allowRotation = false, smallestWidthDp = 411))
    }

    @Test
    fun `phones rotate when allowed`() {
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, homeOrientation(allowRotation = true, smallestWidthDp = 411))
    }

    @Test
    fun `large screens always rotate`() {
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, homeOrientation(allowRotation = false, smallestWidthDp = ROTATING_SMALLEST_WIDTH_DP))
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, homeOrientation(allowRotation = false, smallestWidthDp = 840))
    }
}
