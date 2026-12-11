package art.calebstew.launcher.data

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.view.View
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Rendered app and pinned-shortcut icons, keyed by item, size and [IconStyle]. A theme or
 * setting change yields a new style, so stale renders simply stop being hit and age out of
 * the LRU.
 */
class IconCache(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val density = context.resources.displayMetrics.densityDpi
    private val renderer = IconRenderer(context.applicationContext)
    private val cache = LruCache<Key, ImageBitmap>(400)

    /** [item] is an [AppKey], [Archived] or [BadgedShortcut]. */
    private data class Key(val item: Any, val sizePx: Int, val style: IconStyle)

    /** A shortcut's icon can change while its key stays the same. */
    private data class ShortcutVersion(val key: ShortcutKey, val changed: Long)

    /**
     * A shortcut's icon with its app's badge, in the bottom-end corner: on the left in
     * right-to-left layouts.
     */
    private data class BadgedShortcut(val version: ShortcutVersion, val rtl: Boolean)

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
     * neither can be loaded. Loaded and rendered off the main thread.
     */
    suspend fun pinned(shortcut: ShortcutInfo, sizePx: Int, style: IconStyle): ImageBitmap? {
        val id = shortcut.badgedId()
        val key = Key(id, sizePx, style)
        return cache.get(key) ?: withContext(Dispatchers.IO) {
            val own = shortcutDrawable(shortcut)
            val app = appDrawable(shortcut)
            val bitmap = when {
                own != null -> renderer.renderShortcut(own, app, shortcut.userHandle, sizePx, style, id.rtl)
                app != null -> renderer.render(app, shortcut.userHandle, sizePx, style)
                else -> return@withContext null
            }
            bitmap.asImageBitmap().also { cache.put(key, it) }
        }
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
}
