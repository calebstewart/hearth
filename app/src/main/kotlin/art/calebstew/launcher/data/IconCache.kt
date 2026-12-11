package art.calebstew.launcher.data

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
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
class IconCache(context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val density = context.resources.displayMetrics.densityDpi
    private val renderer = IconRenderer(context.applicationContext)
    private val cache = LruCache<Key, ImageBitmap>(400)

    /** [item] is an [AppKey] or a [ShortcutVersion]. */
    private data class Key(val item: Any, val sizePx: Int, val style: IconStyle)

    /** A shortcut's icon can change while its key stays the same. */
    private data class ShortcutVersion(val key: ShortcutKey, val changed: Long)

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
        cache.get(Key(shortcut.version(), sizePx, style))

    /**
     * A pinned shortcut's icon, rendered like app icons (shape, theming, work badge). Falls
     * back to its app's icon if the shortcut has none; null if neither can be loaded.
     */
    suspend fun pinned(shortcut: ShortcutInfo, sizePx: Int, style: IconStyle): ImageBitmap? {
        val key = Key(shortcut.version(), sizePx, style)
        return cache.get(key) ?: withContext(Dispatchers.IO) {
            val drawable = shortcutDrawable(shortcut) ?: appDrawable(shortcut) ?: return@withContext null
            renderer.render(drawable, shortcut.userHandle, sizePx, style).asImageBitmap()
                .also { cache.put(key, it) }
        }
    }

    /** Small, unstyled shortcut icon for the long-press menu. */
    suspend fun shortcutIcon(shortcut: ShortcutInfo, sizePx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            shortcutDrawable(shortcut)?.toBitmap(sizePx, sizePx)?.asImageBitmap()
        }

    private fun ShortcutInfo.version() = ShortcutVersion(ShortcutKey(`package`, id, userHandle), lastChangedTimestamp)

    private fun shortcutDrawable(shortcut: ShortcutInfo): Drawable? =
        runCatching { launcherApps.getShortcutIconDrawable(shortcut, density) }.getOrNull()

    private fun appDrawable(shortcut: ShortcutInfo): Drawable? = runCatching {
        launcherApps.getActivityList(shortcut.`package`, shortcut.userHandle).firstOrNull()?.getIcon(density)
    }.getOrNull()
}
