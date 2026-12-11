package art.calebstew.launcher.data

import android.app.ActivityManager
import android.content.ComponentCallbacks2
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
import java.util.Collections
import java.util.WeakHashMap

/**
 * Rendered app and pinned-shortcut icons, keyed by item, size and [IconStyle].
 *
 * Bounded by bytes, not entries (#152): bigger icon sizes and denser screens take more room
 * per icon, so the budget ([budgetKb], from the app's memory class) holds fewer of them.
 *
 * Stale renders (#155):
 *  - Styles: the home screen draws everything in one style at a time, so when it changes
 *    (shape, themed icons, wallpaper colours, dark mode) [useStyle] drops every render in
 *    another style at once. They'd never be hit again.
 *  - Sizes are left to the LRU. Several are in use at once (home cells, dock slots, drawer
 *    columns, folders, the drag image, shortcut badges) and they come from the layout as well
 *    as the icon-size setting, so a size missing from the screen right now (the drawer's while
 *    it's closed, portrait's in landscape, unfolded's while folded) may well be wanted again;
 *    dropping it would show blank icons popping in when it is. Sizes no longer used are never
 *    hit, so they are the LRU's tail: the first to go when the cache fills, or on [trimMemory].
 *  - Memory pressure: [trimMemory], from [android.app.Application.onTrimMemory] via [trimAll].
 */
class IconCache internal constructor(private val context: Context, maxKb: Int) {
    constructor(context: Context) : this(context, budgetKb(memoryClassMb(context)))

    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val density = context.resources.displayMetrics.densityDpi
    private val renderer = IconRenderer(context.applicationContext)
    private val cache = object : LruCache<Key, ImageBitmap>(maxKb) {
        override fun sizeOf(key: Key, value: ImageBitmap): Int = sizeKb(value.asAndroidBitmap())
    }

    /** The style last passed to [useStyle]. */
    @Volatile private var currentStyle: IconStyle? = null

    init {
        synchronized(live) { live.add(this) }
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

    /**
     * Note that icons are now drawn in [style]: if that's a change, renders in any other style
     * are dropped. Cheap when it isn't a change, so it can run on every composition. Renders
     * in the new style are kept, and icons already on screen stay drawn (their composables hold
     * the bitmaps), so nothing visible is re-rendered by this.
     */
    fun useStyle(style: IconStyle) {
        if (currentStyle == style) return
        currentStyle = style
        for (key in cache.snapshot().keys) {
            if (key.style != style) cache.remove(key)
        }
    }

    /**
     * Give memory back for an [android.app.Application.onTrimMemory] [level] (see
     * [trimTargetKb]). Evicted icons that are on screen stay drawn: their composables hold
     * the bitmaps.
     */
    fun trimMemory(level: Int) {
        when (val target = trimTargetKb(level, cache.maxSize())) {
            null -> Unit
            0 -> cache.evictAll()
            else -> cache.trimToSize(target)
        }
    }

    /** What the cache holds, in KB. */
    internal fun heldKb(): Int = cache.size()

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

        /** Every [IconCache] alive (the launcher's, an add-shortcut dialog's), for [trimAll]. */
        private val live: MutableSet<IconCache> = Collections.newSetFromMap(WeakHashMap())

        /** [trimMemory] every live cache: from [android.app.Application.onTrimMemory]. */
        fun trimAll(level: Int) {
            val caches = synchronized(live) { live.toList() }
            caches.forEach { it.trimMemory(level) }
        }

        /**
         * How far to trim a cache of [maxKb] for an onTrimMemory [level]: null to keep it, 0
         * to empty it, else the KB to trim it to (from the least recently used end).
         *  - TRIM_MEMORY_COMPLETE (next to be killed; sent before Android 14): empty it.
         *    Staying alive matters more to a launcher than a warm cache.
         *  - [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND] (in the background list; also
         *    MODERATE, between the two, before Android 14): half. The LRU end goes first, which
         *    is old sizes and whatever was scrolled past long ago; the half kept still covers
         *    the home screen and dock, so the next Home press doesn't show icons popping in.
         *  - [ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN] (another app just opened) and the
         *    RUNNING levels (still in the foreground): keep it. The user comes back to the
         *    launcher often and soon, and these aren't pressure on the launcher itself.
         */
        fun trimTargetKb(level: Int, maxKb: Int): Int? = when {
            level >= TRIM_MEMORY_COMPLETE -> 0
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> maxKb / 2
            else -> null
        }

        /** ComponentCallbacks2.TRIM_MEMORY_COMPLETE, deprecated since Android 14 (no longer sent). */
        private const val TRIM_MEMORY_COMPLETE = 80

        private fun memoryClassMb(context: Context): Int =
            runCatching { context.getSystemService(ActivityManager::class.java)?.memoryClass }.getOrNull()
                ?.takeIf { it > 0 } ?: DEFAULT_MEMORY_CLASS_MB
    }
}
