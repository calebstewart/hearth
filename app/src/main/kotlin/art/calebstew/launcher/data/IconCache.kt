package art.calebstew.launcher.data

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Rendered app icons, keyed by app, size and [IconStyle]. A theme or setting change yields
 * a new style, so stale renders simply stop being hit and age out of the LRU.
 */
class IconCache(context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val density = context.resources.displayMetrics.densityDpi
    private val renderer = IconRenderer(context.applicationContext)
    private val cache = LruCache<Key, ImageBitmap>(400)

    private data class Key(val app: AppKey, val sizePx: Int, val style: IconStyle)

    fun peek(app: AppEntry, sizePx: Int, style: IconStyle): ImageBitmap? = cache.get(Key(app.key, sizePx, style))

    suspend fun icon(app: AppEntry, sizePx: Int, style: IconStyle): ImageBitmap {
        val key = Key(app.key, sizePx, style)
        return cache.get(key) ?: withContext(Dispatchers.IO) {
            renderer.render(app.info.getIcon(density), app.key.user, sizePx, style).asImageBitmap()
                .also { cache.put(key, it) }
        }
    }

    suspend fun shortcutIcon(shortcut: ShortcutInfo, sizePx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                launcherApps.getShortcutIconDrawable(shortcut, density)?.toBitmap(sizePx, sizePx)?.asImageBitmap()
            }.getOrNull()
        }
}
