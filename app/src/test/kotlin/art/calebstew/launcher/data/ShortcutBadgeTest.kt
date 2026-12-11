package art.calebstew.launcher.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Process
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Shortcut icons carry their app's icon as a badge in the bottom-end corner (#124). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShortcutBadgeTest {
    private val renderer = IconRenderer(RuntimeEnvironment.getApplication())
    private val style = IconStyle(IconShape.RoundedSquare, themed = false, themedBackground = Color.BLACK, themedForeground = Color.WHITE)
    private val me = Process.myUserHandle()

    // Legacy (non-adaptive) icons go on a white shape, shrunk: their colour shows in the middle.
    private fun render(rtl: Boolean): Bitmap =
        renderer.renderShortcut(ColorDrawable(Color.RED), ColorDrawable(Color.BLUE), me, SIZE, style, rtl)

    @Test
    fun `the app's badge sits in the bottom-right corner, the shortcut's icon in the middle`() {
        val icon = render(rtl = false)
        val badge = IconRenderer.shortcutBadgeSize(SIZE)
        assertEquals(40, badge)
        assertEquals(Color.RED, icon.getPixel(SIZE / 2, SIZE / 2))
        assertEquals(Color.BLUE, icon.getPixel(SIZE - badge / 2, SIZE - badge / 2))
        // Nothing of it elsewhere.
        assertEquals(Color.RED, icon.getPixel(badge / 2 + 20, SIZE - badge / 2))
    }

    @Test
    fun `bottom-left in right-to-left layouts`() {
        val icon = render(rtl = true)
        val badge = IconRenderer.shortcutBadgeSize(SIZE)
        assertEquals(Color.BLUE, icon.getPixel(badge / 2, SIZE - badge / 2))
        assertEquals(Color.RED, icon.getPixel(SIZE - badge / 2 - 20, SIZE - badge / 2))
    }

    @Test
    fun `without the app's icon, none`() {
        val icon = renderer.renderShortcut(ColorDrawable(Color.RED), null, me, SIZE, style, rtl = false)
        assertEquals(Color.RED, icon.getPixel(SIZE - 20, SIZE - 20))
    }

    private companion object {
        const val SIZE = 100
    }
}
