package art.calebstew.launcher.system

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import art.calebstew.launcher.R
import art.calebstew.launcher.GlanceSettingsActivity
import art.calebstew.launcher.SettingsActivity
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.notifications.NotificationPreview
import art.calebstew.launcher.search.WebSearch
import androidx.core.net.toUri

private const val TAG = "SystemActions"

/**
 * Start the first of [intents] that can be started. If none can (no handler, or refused), a
 * toast says so instead of the app crashing. False then.
 */
internal fun Context.startFirstOrToast(intents: List<Intent>, @StringRes failed: Int): Boolean {
    val started = intents.any { intent ->
        try {
            startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.i(TAG, "no handler for ${intent.action}", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "${intent.action} refused", e)
            false
        }
    }
    if (!started) Toast.makeText(this, failed, Toast.LENGTH_SHORT).show()
    return started
}

/**
 * A settings page started from home. The settings pages share a task of their own (see the
 * manifest), and a NEW_TASK start alone can just bring that task forward on whichever page
 * was last open there (#145). CLEAR_TASK starts the task afresh on [page], so Back goes
 * home. At a Glance opened from Home settings starts within that task: Back goes there.
 */
internal fun settingsPageIntent(context: Context, page: Class<*>): Intent =
    Intent(context, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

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

    /** Start a deep shortcut (long-press menu or search). False if it failed. */
    fun launchShortcut(shortcut: ShortcutInfo, bounds: Rect?): Boolean =
        runCatching { launcherApps.startShortcut(shortcut, bounds, null) }
            .onFailure { Log.w(TAG, "shortcut ${shortcut.id} failed", it) }
            .isSuccess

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
        appInfo(app.key, bounds)
    }

    /** The app's details in system settings, in its own profile. False if they didn't open. */
    fun appInfo(key: AppKey, bounds: Rect?): Boolean =
        runCatching { launcherApps.startAppDetailsActivity(key.component, key.user, bounds, null) }
            .onFailure { Log.w(TAG, "app info for $key failed", it) }
            .isSuccess

    fun uninstall(app: AppEntry) {
        uninstall(app.packageName, app.key.user)
    }

    /** The system's uninstall prompt for [packageName] in profile [user]. False if it didn't start. */
    fun uninstall(packageName: String, user: UserHandle): Boolean {
        val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null))
            .putExtra(Intent.EXTRA_USER, user)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "uninstall $packageName failed", it) }
            .isSuccess
    }

    /**
     * Whether the user can uninstall [packageName] from profile [user], as Pixel decides
     * whether to offer *Uninstall*: not a system app (an updated one could only have its
     * updates removed), and not forbidden in that profile by its admin. False if unsure.
     * Asks the system, so call it off the main thread.
     */
    fun canUninstall(packageName: String, user: UserHandle): Boolean {
        val restricted = runCatching {
            val restrictions = context.getSystemService(UserManager::class.java).getUserRestrictions(user)
            restrictions.getBoolean(UserManager.DISALLOW_APPS_CONTROL) || restrictions.getBoolean(UserManager.DISALLOW_UNINSTALL_APPS)
        }.getOrDefault(false)
        if (restricted) return false
        return runCatching {
            val info = launcherApps.getApplicationInfo(packageName, 0, user)
            info != null && info.flags and ApplicationInfo.FLAG_SYSTEM == 0
        }.onFailure {
            Log.i(TAG, "can't tell if $packageName can be uninstalled: ${it.message}")
        }.getOrDefault(false)
    }

    fun openUsageAccessSettings() {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startFirstOrToast(listOf(intent, Intent(intent).setData(null)), R.string.open_settings_failed)
    }

    /** Notification access for [NotificationDotsService], straight to Hearth's own page. */
    fun openNotificationAccessSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                NotificationDotsService.component(context).flattenToString(),
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startFirstOrToast(listOf(intent, fallback), R.string.open_settings_failed)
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

    /**
     * The search pill's buttons: voice search and Google Lens, each only if something on the
     * phone handles it. Resolving asks the package manager, so call this off the main thread.
     */
    fun searchEntryPoints(): SearchEntryPoints = SearchEntryPoints(
        voice = firstResolving(voiceSearchIntents()),
        lens = firstResolving(lensIntents())
            ?: runCatching { context.packageManager.getLaunchIntentForPackage(LENS_APP) }.getOrNull(),
        playStore = firstResolving(playStoreIntents(PLAY_PROBE_QUERY)) != null,
    )

    /**
     * Search Google Play for [query]: in the Play Store app, else Google Play's search page in
     * the browser. Hearth itself sends nothing anywhere; the app or page that opens does the
     * searching. A toast if neither opens.
     */
    fun searchPlayStore(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return false
        return context.startFirstOrToast(playStoreIntents(q), R.string.play_store_search_failed)
    }

    private fun playStoreIntents(query: String): List<Intent> = listOf(
        Intent(Intent.ACTION_VIEW, WebSearch.playStoreUri(query).toUri()).setPackage(PLAY_STORE),
        Intent(Intent.ACTION_VIEW, WebSearch.playStoreWebUrl(query).toUri()).addCategory(Intent.CATEGORY_BROWSABLE),
    ).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /** The Settings screens drawer search may offer (see [resolveSettingsScreens]). Off the main thread. */
    fun settingsScreens(): List<SettingsShortcut> = resolveSettingsScreens(context)

    /** Whether developer options are on, for search's *Developer options* row. */
    fun developerOptionsOn(): Boolean = developerOptionsEnabled(context)

    /** Open a Settings screen from search. A toast if it didn't open. */
    fun openSettingsScreen(shortcut: SettingsShortcut): Boolean =
        context.startFirstOrToast(listOf(Intent(shortcut.intent)), R.string.open_settings_failed)

    /**
     * Voice search, preferring the Google app's (it then shows the results itself): its
     * voice web search, then its voice command entry, then any other app's voice web search.
     */
    private fun voiceSearchIntents(): List<Intent> = listOf(
        Intent(RecognizerIntent.ACTION_WEB_SEARCH).setPackage(GOOGLE_APP),
        Intent(Intent.ACTION_VOICE_COMMAND).setPackage(GOOGLE_APP),
        Intent(RecognizerIntent.ACTION_WEB_SEARCH),
    ).map { it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH) }

    /** Google Lens: in the Google app (its `google://lens` link), or the standalone Lens app. */
    private fun lensIntents(): List<Intent> = listOf(
        Intent(Intent.ACTION_VIEW, LENS_URI.toUri()).setPackage(GOOGLE_APP),
    )

    private fun firstResolving(candidates: List<Intent>): Intent? = candidates.firstOrNull { intent ->
        runCatching { context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null }
            .getOrDefault(false)
    }

    /** Start a search pill button's [intent]. False if it couldn't be started. */
    fun startSearchEntryPoint(intent: Intent): Boolean = try {
        context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.i(TAG, "no handler for ${intent.action} ${intent.`package` ?: ""}", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "${intent.action} refused", e)
        false
    }

    fun openWallpaperPicker() {
        val intent = Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startFirstOrToast(listOf(intent), R.string.wallpaper_picker_failed)
    }

    /** Home settings (*Home settings* in the home menu). */
    fun openLauncherSettings() {
        context.startActivity(settingsPageIntent(context, SettingsActivity::class.java))
    }

    /** At a Glance's own settings page (*Customise At a Glance* in the home menu). */
    fun openGlanceSettings() {
        context.startActivity(settingsPageIntent(context, GlanceSettingsActivity::class.java))
    }

    fun openHomeSettings() {
        val home = Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val defaultApps = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startFirstOrToast(listOf(home, defaultApps), R.string.open_settings_failed)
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

        /** The Google app's Lens entry point (its camera view). */
        const val LENS_URI = "google://lens"

        /** The standalone Google Lens app, on phones that have it. */
        const val LENS_APP = "com.google.ar.lens"

        /** The Play Store app, whose `market://search` the "Search in Play Store" row opens. */
        const val PLAY_STORE = "com.android.vending"

        /** Any query, to check whether a Play Store search would open (never started). */
        const val PLAY_PROBE_QUERY = "apps"
    }
}

/**
 * What the search pill's mic and Lens buttons start (null hides the button), and whether
 * drawer search's "Search in Play Store" row can open anything ([SystemActions.searchPlayStore]).
 */
data class SearchEntryPoints(val voice: Intent? = null, val lens: Intent? = null, val playStore: Boolean = false)
