package art.calebstew.launcher.data

import android.content.ComponentCallbacks2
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

/**
 * The icon cache is bounded by bytes, and shortcut icons share their app's badge (#152); old
 * styles are dropped and memory pressure trims it (#155).
 */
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

    @Test
    fun `a style change drops renders in other styles and keeps the new style's`() {
        val circle = style.copy(shape = IconShape.Circle)
        icons.useStyle(style)
        icons.appBadge(mail, 40, style, load)
        icons.appBadge(mail, 48, style, load)
        icons.appBadge(mail, 40, circle, load)
        assertEquals(3, loads)

        icons.useStyle(circle)
        icons.appBadge(mail, 40, circle, load)
        assertEquals(3, loads)
        // Both sizes in the old style are gone.
        icons.appBadge(mail, 40, style, load)
        icons.appBadge(mail, 48, style, load)
        assertEquals(5, loads)
    }

    @Test
    fun `the same style again drops nothing`() {
        icons.useStyle(style)
        icons.appBadge(mail, 40, style, load)
        icons.appBadge(mail, 48, style, load)
        icons.useStyle(style.copy())
        icons.appBadge(mail, 40, style, load)
        icons.appBadge(mail, 48, style, load)
        assertEquals(2, loads)
    }

    @Test
    fun `new wallpaper colours are a new style`() {
        val themed = style.copy(themed = true)
        icons.useStyle(themed)
        icons.appBadge(mail, 40, themed, load)
        icons.useStyle(themed.copy(themedBackground = Color.DKGRAY))
        icons.appBadge(mail, 40, themed, load)
        assertEquals(2, loads)
    }

    @Test
    fun `sizes in use at once are all kept`() {
        // Home, dock, drawer and folders can each draw at their own size.
        icons.useStyle(style)
        listOf(40, 48, 56, 64).forEach { icons.appBadge(mail, it, style, load) }
        icons.useStyle(style)
        listOf(40, 48, 56, 64).forEach { icons.appBadge(mail, it, style, load) }
        assertEquals(4, loads)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `background halves the cache, complete empties it, and the rest keep it`() {
        val max = 64 * 1024
        assertNull(IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, max))
        assertNull(IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, max))
        assertNull(IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, max))
        assertNull(IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, max))
        assertEquals(max / 2, IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, max))
        assertEquals(max / 2, IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_MODERATE, max))
        assertEquals(0, IconCache.trimTargetKb(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, max))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `trimming drops the least recently used first`() {
        // Ten 100 x 100 badges (40 KB each) fill a 400 KB cache.
        val small = IconCache(RuntimeEnvironment.getApplication(), 400)
        val apps = (0 until 10).map { mail.copy(packageName = "com.example.app$it") }
        apps.forEach { small.appBadge(it, 100, style, load) }
        // Touch the first: now the most recently used.
        small.appBadge(apps.first(), 100, style, load)
        assertEquals(400, small.heldKb())

        small.trimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(400, small.heldKb())

        small.trimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(200, small.heldKb())
        loads = 0
        small.appBadge(apps.first(), 100, style, load)
        small.appBadge(apps.last(), 100, style, load)
        assertEquals(0, loads)
        small.appBadge(apps[1], 100, style, load)
        assertEquals(1, loads)

        // What the application passes on reaches every live cache.
        IconCache.trimAll(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(0, small.heldKb())
    }
}
