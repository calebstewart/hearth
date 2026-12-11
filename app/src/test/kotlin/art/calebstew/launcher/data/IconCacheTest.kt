package art.calebstew.launcher.data

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The icon cache is bounded by bytes, and shortcut icons share their app's badge (#152). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconCacheTest {
    private val icons = IconCache(RuntimeEnvironment.getApplication())
    private val style = IconStyle(IconShape.RoundedSquare, themed = false, themedBackground = Color.BLACK, themedForeground = Color.WHITE)
    private val me = Process.myUserHandle()
    private val mail = IconCache.AppBadge("com.example.mail", ComponentName("com.example.mail", "com.example.mail.Main"), me)

    private var loads = 0
    private val load: () -> Drawable? = { loads++; ColorDrawable(Color.BLUE) }

    @Test
    fun `the budget is a quarter of the memory class, within a floor and a ceiling`() {
        assertEquals(64 * 1024, IconCache.budgetKb(256))
        assertEquals(48 * 1024, IconCache.budgetKb(192))
        // Small heaps still hold a screenful or two; big ones don't take more than the old cap's worst case.
        assertEquals(24 * 1024, IconCache.budgetKb(32))
        assertEquals(96 * 1024, IconCache.budgetKb(512))
        assertEquals(96 * 1024, IconCache.budgetKb(Int.MAX_VALUE))
        assertEquals(24 * 1024, IconCache.budgetKb(0))
    }

    @Test
    fun `an icon weighs its allocation in KB, rounded up`() {
        // 100 x 100 ARGB: 40,000 bytes.
        assertEquals(40, IconCache.sizeKb(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)))
        // 168 x 168 (48 dp at 3.5x): 112,896 bytes.
        assertEquals(111, IconCache.sizeKb(Bitmap.createBitmap(168, 168, Bitmap.Config.ARGB_8888)))
        assertEquals(1, IconCache.sizeKb(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)))
    }

    @Test
    fun `an app's badge is rendered once for all its shortcuts`() {
        val first = icons.appBadge(mail, 40, style, load)
        val second = icons.appBadge(mail, 40, style, load)
        assertEquals(1, loads)
        assertSame(first, second)
        assertEquals(40, second!!.width)
    }

    @Test
    fun `badges are per app, user, size and style`() {
        icons.appBadge(mail, 40, style, load)
        icons.appBadge(mail.copy(packageName = "com.example.maps"), 40, style, load)
        icons.appBadge(mail.copy(user = UserHandle.getUserHandleForUid(10 * 100_000)), 40, style, load)
        icons.appBadge(mail, 48, style, load)
        icons.appBadge(mail, 40, style.copy(shape = IconShape.Circle), load)
        assertEquals(5, loads)
        assertNotSame(icons.appBadge(mail, 40, style, load), icons.appBadge(mail, 48, style, load))
        assertEquals(5, loads)
    }

    @Test
    fun `a badge that can't be loaded isn't cached`() {
        assertNull(icons.appBadge(mail, 40, style) { loads++; null })
        assertNull(icons.appBadge(mail, 40, style) { loads++; null })
        assertEquals(2, loads)
    }

    @Test
    fun `a cached badge survives drawing shortcuts with it`() {
        val renderer = IconRenderer(RuntimeEnvironment.getApplication())
        val badge = icons.appBadge(mail, IconRenderer.shortcutBadgeSize(100), style, load)!!
        renderer.badgeShortcut(ColorDrawable(Color.RED), badge, 100, style, rtl = false)
        val icon = renderer.badgeShortcut(ColorDrawable(Color.RED), badge, 100, style, rtl = false)
        assertEquals(false, badge.isRecycled)
        assertEquals(Color.BLUE, icon.getPixel(100 - 20, 100 - 20))
    }
}
