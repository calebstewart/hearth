package art.calebstew.launcher.system

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.View
import art.calebstew.launcher.SettingsActivity
import art.calebstew.launcher.data.AppEntry

private const val TAG = "SystemActions"

/** Thin wrappers around platform calls the UI needs. */
class SystemActions(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    fun launch(app: AppEntry, view: View, bounds: Rect?) {
        val opts = bounds?.let {
            ActivityOptions.makeScaleUpAnimation(view, it.left, it.top, it.width(), it.height()).toBundle()
        }
        runCatching { launcherApps.startMainActivity(app.key.component, app.key.user, bounds, opts) }
            .onFailure { Log.w(TAG, "launch ${app.key} failed", it) }
    }

    /** Deep shortcuts (long-press menu). Only works while we are the default home app. */
    fun shortcuts(app: AppEntry): List<ShortcutInfo> = runCatching {
        val query = LauncherApps.ShortcutQuery()
            .setPackage(app.packageName)
            .setActivity(app.key.component)
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
            )
        launcherApps.getShortcuts(query, app.key.user).orEmpty()
            .filter { it.isEnabled && (it.isDynamic || it.isDeclaredInManifest) }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
            .take(MAX_SHORTCUTS)
    }.getOrElse {
        Log.i(TAG, "shortcuts unavailable for ${app.packageName}: ${it.message}")
        emptyList()
    }

    fun launchShortcut(shortcut: ShortcutInfo, bounds: Rect?) {
        runCatching { launcherApps.startShortcut(shortcut, bounds, null) }
            .onFailure { Log.w(TAG, "shortcut ${shortcut.id} failed", it) }
    }

    fun appInfo(app: AppEntry, bounds: Rect?) {
        launcherApps.startAppDetailsActivity(app.key.component, app.key.user, bounds, null)
    }

    fun uninstall(app: AppEntry) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null))
            .putExtra(Intent.EXTRA_USER, app.key.user)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openUsageAccessSettings() {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            context.startActivity(intent.setData(null))
        }
    }

    fun openWallpaperPicker() {
        val intent = Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openLauncherSettings() {
        context.startActivity(
            Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun openHomeSettings() {
        context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Pull down the notification shade. `StatusBarManager.expandNotificationsPanel()` is a
     * hidden (non-SDK, unsupported-list) API guarded by the normal EXPAND_STATUS_BAR
     * permission; most launchers call it reflectively. If a future release blocks it, this
     * silently does nothing.
     */
    @SuppressLint("WrongConstant")
    fun expandNotifications() {
        runCatching {
            val sbm = context.getSystemService("statusbar")
            sbm.javaClass.getMethod("expandNotificationsPanel").invoke(sbm)
        }.onFailure { Log.w(TAG, "expandNotificationsPanel unavailable", it) }
    }

    private companion object {
        const val MAX_SHORTCUTS = 4
    }
}
