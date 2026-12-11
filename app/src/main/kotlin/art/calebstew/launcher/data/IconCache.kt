package art.calebstew.launcher.data

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.os.UserHandle
import android.view.View
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Rendered app and pinned-shortcut icons, keyed by item, size and [IconStyle]. A theme or
 * setting change yields a new style, so stale renders simply stop being hit and age out of
 * the LRU.
 *
 * Bounded by bytes, not entries (#152): bigger icon sizes and denser screens take more room
 * per icon, so the budget ([budgetKb], from the app's memory class) holds fewer of them.
 */
class IconCache(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val density = context.resources.displayMetrics.densityDpi
    private val renderer = IconRenderer(context.applicationContext)
    private val cache = object : LruCache<Key, ImageBitmap>(budgetKb(memoryClassMb(context))) {
        override fun sizeOf(key: Key, value: ImageBitmap): Int = sizeKb(value.asAndroidBitmap())
    }

    /** [item] is an [AppKey], [Archived], [BadgedShortcut] or [AppBadge]. */
    private data class Key(val item: Any, val sizePx: Int, val style: IconStyle)

    /** A shortcut's icon can change while its key stays the same. */
    private data class ShortcutVersion(val key: ShortcutKey, val changed: Long)

    /**
     * A shortcut's icon with its app's badge, in the bottom-end corner: on the left in
     * right-to-left layouts.
     */
    private data class BadgedShortcut(val version: ShortcutVersion, val rtl: Boolean)

    /**
     * The app badge on shortcut icons: the icon of [activity] (else the app's first activity)
     * in [user]'s profile, work badge and all. One render serves all the app's shortcuts.
     */
    internal data class AppBadge(val packageName: String, val activity: ComponentName?, val user: UserHandle)

    /** An archived app's icon (with the system's restore overlay) is another icon than once it's restored. */
    private data class Archived(val key: AppKey)

    private fun AppEntry.iconId(): Any = if (isArchived) Archived(key) else key

    fun peek(app: AppEntry, sizePx: Int, style: IconStyle): ImageBitmap? = cache.get(Key(app.iconId(), sizePx, style))

    suspend fun icon(app: AppEntry, sizePx: Int, style: IconStyle): ImageBitmap {
        val key = Key(app.iconId(), sizePx, style)
        return cache.get(key) ?: withContext(Dispatchers.IO) {
            renderer.render(app.info.getIcon(density), app.key.user, sizePx, style).asImageBitmap()
                .also { cache.put(key, it) }
        }
    }

    fun peekPinned(shortcut: ShortcutInfo, sizePx: Int, style: IconStyle): ImageBitmap? =
        cache.get(Key(shortcut.badgedId(), sizePx, style))

    /**
     * A pinned or deep shortcut's icon, rendered like app icons (shape, theming) with its
     * app's icon as a badge in the bottom-end corner (a work shortcut's work badge on that),
     * as on Pixel. Falls back to its app's icon alone if the shortcut has none; null if
     * neither can be loaded. Loaded and rendered off the main thread; the badge is cached
     * for the app's other shortcuts ([appBadge]).
     */
    suspend fun pinned(shortcut: ShortcutInfo, sizePx: Int, style: IconStyle): ImageBitmap? {
        val id = shortcut.badgedId()
        val key = Key(id, sizePx, style)
        return cache.get(key) ?: withContext(Dispatchers.IO) {
            val own = shortcutDrawable(shortcut)
            val badge = own?.let {
                val app = AppBadge(shortcut.`package`, shortcut.activity, shortcut.userHandle)
                appBadge(app, IconRenderer.shortcutBadgeSize(sizePx), style) { appDrawable(shortcut) }
            }
            val bitmap = when {
                own != null && badge != null -> renderer.badgeShortcut(own, badge, sizePx, style, id.rtl)
                own != null -> renderer.render(own, shortcut.userHandle, sizePx, style)
                else -> appDrawable(shortcut)?.let { renderer.render(it, shortcut.userHandle, sizePx, style) }
                    ?: return@withContext null
            }
            bitmap.asImageBitmap().also { cache.put(key, it) }
        }
    }

    /**
     * [app]'s badge, [sizePx] square: cached, else rendered from [load] (its icon; null if it
     * can't be loaded, which isn't cached). Call off the main thread, and only read the
     * result: it stays in the cache for the app's other shortcuts.
     */
    internal fun appBadge(app: AppBadge, sizePx: Int, style: IconStyle, load: () -> Drawable?): Bitmap? {
        val key = Key(app, sizePx, style)
        cache.get(key)?.let { return it.asAndroidBitmap() }
        val icon = load() ?: return null
        return renderer.render(icon, app.user, sizePx, style).also { cache.put(key, it.asImageBitmap()) }
    }

    /** Small, unstyled shortcut icon for the long-press menu. */
    suspend fun shortcutIcon(shortcut: ShortcutInfo, sizePx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            shortcutDrawable(shortcut)?.toBitmap(sizePx, sizePx)?.asImageBitmap()
        }

    private fun ShortcutInfo.version() = ShortcutVersion(ShortcutKey(`package`, id, userHandle), lastChangedTimestamp)

    private fun ShortcutInfo.badgedId() =
        BadgedShortcut(version(), context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)

    private fun shortcutDrawable(shortcut: ShortcutInfo): Drawable? =
        runCatching { launcherApps.getShortcutIconDrawable(shortcut, density) }.getOrNull()

    /** The icon of the shortcut's app: of the activity it belongs to if known, else the app's first. */
    private fun appDrawable(shortcut: ShortcutInfo): Drawable? = runCatching {
        val activities = launcherApps.getActivityList(shortcut.`package`, shortcut.userHandle)
        (activities.firstOrNull { it.componentName == shortcut.activity } ?: activities.firstOrNull())?.getIcon(density)
    }.getOrNull()

    internal companion object {
        /** The cache may use 1/[BUDGET_SHARE] of the app's memory class... */
        const val BUDGET_SHARE = 4

        /** ...but at least this many KB (24 MB)... */
        const val MIN_BUDGET_KB = 24 * 1024

        /** ...and at most this many (96 MB, about the old 400-icon cap's worst case). */
        const val MAX_BUDGET_KB = 96 * 1024

        /** Assumed if the memory class can't be read. */
        const val DEFAULT_MEMORY_CLASS_MB = 256

        /**
         * The cache's budget in KB, from [memoryClassMb] (the app's heap limit, in MB). At
         * 256 MB, 64 MB: about 1,000 icons at the default size on a 2.625x screen and about
         * 250 at Extra large on a 3.5x one, so scrolling a big drawer doesn't evict what's on
         * screen.
         */
        fun budgetKb(memoryClassMb: Int): Int =
            (memoryClassMb.toLong() * 1024 / BUDGET_SHARE)
                .coerceIn(MIN_BUDGET_KB.toLong(), MAX_BUDGET_KB.toLong())
                .toInt()

        /** A bitmap's weight in the cache: its allocation in KB, rounded up, and never 0. */
        fun sizeKb(bitmap: Bitmap): Int = ((bitmap.allocationByteCount + 1023) / 1024).coerceAtLeast(1)

        private fun memoryClassMb(context: Context): Int =
            runCatching { context.getSystemService(ActivityManager::class.java)?.memoryClass }.getOrNull()
                ?.takeIf { it > 0 } ?: DEFAULT_MEMORY_CLASS_MB
    }
}
