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

/** Renders app icons (badged for work profile apps) to bitmaps once and keeps them around. */
class IconCache(context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val density = context.resources.displayMetrics.densityDpi
    private val cache = LruCache<Any, ImageBitmap>(400)

    fun peek(app: AppEntry): ImageBitmap? = cache.get(app.key)

    suspend fun icon(app: AppEntry, sizePx: Int): ImageBitmap =
        cache.get(app.key) ?: withContext(Dispatchers.IO) {
            app.info.getBadgedIcon(density).toBitmap(sizePx, sizePx).asImageBitmap()
                .also { cache.put(app.key, it) }
        }

    suspend fun shortcutIcon(shortcut: ShortcutInfo, sizePx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                launcherApps.getShortcutIconDrawable(shortcut, density)?.toBitmap(sizePx, sizePx)?.asImageBitmap()
            }.getOrNull()
        }

    fun clear() = cache.evictAll()
}
