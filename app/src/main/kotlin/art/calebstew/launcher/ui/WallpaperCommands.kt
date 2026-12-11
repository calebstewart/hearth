package art.calebstew.launcher.ui

import android.app.WallpaperManager
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.platform.LocalView
import kotlin.math.roundToInt

/**
 * Forwards taps on empty home space and drops on home to the wallpaper, as Launcher3 does
 * ([WallpaperManager.COMMAND_TAP], [WallpaperManager.COMMAND_DROP]), so interactive live
 * wallpapers can react. Points are in root (Compose) coordinates and sent in window
 * coordinates.
 *
 * Best effort: without a window token (not attached yet) nothing is sent, and a failure is
 * ignored. The call is a one-way binder call, so it's cheap on the main thread.
 */
class WallpaperCommands(private val view: View) {
    private val manager: WallpaperManager? by lazy { runCatching { WallpaperManager.getInstance(view.context) }.getOrNull() }

    fun tap(root: Offset) = send(WallpaperManager.COMMAND_TAP, root)

    fun drop(root: Offset) = send(WallpaperManager.COMMAND_DROP, root)

    private fun send(action: String, root: Offset) {
        if (!root.isSpecified) return
        runCatching {
            val token = view.windowToken ?: return
            val origin = IntArray(2).also(view::getLocationInWindow)
            manager?.sendWallpaperCommand(token, action, origin[0] + root.x.roundToInt(), origin[1] + root.y.roundToInt(), 0, null)
        }
    }
}

@Composable
fun rememberWallpaperCommands(): WallpaperCommands {
    val view = LocalView.current
    return remember(view) { WallpaperCommands(view) }
}

/**
 * Whether a tap that reached the home background (nothing on top of it took it: icons, the
 * dock, At a Glance and the pill all do) goes to the wallpaper. Not when it landed on a
 * widget (its views take touches without Compose seeing), when it only deselected a
 * selected widget, or while something covers home (the drawer, a folder, the widget picker,
 * the home menu) or an item is being dragged.
 */
internal fun isWallpaperTap(onWidget: Boolean, deselectedWidget: Boolean, homeCovered: Boolean): Boolean =
    !onWidget && !deselectedWidget && !homeCovered
