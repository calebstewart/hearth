package art.calebstew.launcher.system

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.View
import art.calebstew.launcher.SettingsActivity
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.notifications.NotificationPreview
import art.calebstew.launcher.search.WebSearch
import androidx.core.net.toUri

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

    /** Launch a pinned shortcut from home, scaling up from its icon. False if it failed. */
    fun launchPinned(shortcut: ShortcutInfo, view: View, bounds: Rect?): Boolean {
        val opts = bounds?.let {
            ActivityOptions.makeScaleUpAnimation(view, it.left, it.top, it.width(), it.height()).toBundle()
        }
        return runCatching { launcherApps.startShortcut(shortcut, bounds, opts) }
            .onFailure { Log.w(TAG, "pinned shortcut ${shortcut.id} failed", it) }
            .isSuccess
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

    /** Notification access for [NotificationDotsService], straight to Hearth's own page. */
    fun openNotificationAccessSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                NotificationDotsService.component(context).flattenToString(),
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Open a notification from the long-press menu, as tapping it in the shade would. The
     * launcher is visible, so it lends the PendingIntent its permission to start activities.
     */
    fun openNotification(preview: NotificationPreview, view: View, bounds: Rect?) {
        val intent = preview.contentIntent ?: return
        val options = bounds
            ?.let { ActivityOptions.makeScaleUpAnimation(view, it.left, it.top, it.width(), it.height()) }
            ?: ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        runCatching { intent.send(context, 0, null, null, null, null, options.toBundle()) }
            .onFailure { Log.w(TAG, "notification ${preview.key} failed", it) }
        if (preview.autoCancel) NotificationDotsService.cancel(preview.key)
    }

    /**
     * Search the web for [query], in the Google app's own search when it's installed (not a
     * browser tab): first its web search, then its other search entry points, then whatever
     * handles web searches, then a Google results page in the browser. False if nothing could.
     */
    fun webSearch(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return false
        val candidates = listOf(
            Intent(Intent.ACTION_WEB_SEARCH).setPackage(GOOGLE_APP),
            Intent(GOOGLE_APP_SEARCH).setPackage(GOOGLE_APP),
            Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH).setPackage(GOOGLE_APP),
            Intent(Intent.ACTION_WEB_SEARCH),
        ).map { it.putExtra(SearchManager.QUERY, q) } +
            Intent(Intent.ACTION_VIEW, WebSearch.searchUrl(q).toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        return candidates.any { intent ->
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: ActivityNotFoundException) {
                Log.i(TAG, "no handler for ${intent.action} ${intent.`package` ?: ""}")
                false
            } catch (e: SecurityException) {
                Log.w(TAG, "web search ${intent.action} refused", e)
                false
            }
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

        /** The Google app, whose search opens in place of a browser tab. */
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"

        /** The Google app's own search action (takes [SearchManager.QUERY] too). */
        const val GOOGLE_APP_SEARCH = "com.google.android.googlequicksearchbox.GOOGLE_SEARCH"
    }
}
