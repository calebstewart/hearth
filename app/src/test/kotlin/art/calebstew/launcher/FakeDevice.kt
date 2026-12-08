package art.calebstew.launcher

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.app.Notification
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherUserInfo
import android.content.pm.PackageInfo
import android.content.pm.ShortcutInfo
import android.database.ContentObserver
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.CalendarContract
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.PlacedItem
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.Workspace
import art.calebstew.launcher.data.WorkspaceFormat
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.widgets.Widgets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AppWidgetProviderInfoBuilder
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowUserManager
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder

/**
 * A phone for the home screen to run on, under Robolectric: installed apps in each profile,
 * pinned shortcuts, bound widgets, the stored layout, and the user's grants. Everything goes
 * through the system services Hearth itself uses (LauncherApps, UserManager,
 * AppWidgetManager, ...), set up through Robolectric's shadows; the shadows below fill
 * in what Robolectric doesn't model.
 */
class FakeDevice(private val app: Application) {
    val me: UserHandle = Process.myUserHandle()
    private val launcherApps = shadowOf(app.getSystemService(LauncherApps::class.java))
    private val userManager = app.getSystemService(UserManager::class.java)
    private val widgetManager = shadowOf(AppWidgetManager.getInstance(app))

    init {
        launcherApps.setHasShortcutHostPermission(true)
        // Unlocked since boot, as when home starts after the user unlocks the phone.
        shadowOf(userManager).setUserState(me, ShadowUserManager.UserState.STATE_RUNNING_UNLOCKED)
    }

    fun serial(user: UserHandle): Long = userManager.getSerialNumberForUser(user)

    /** Adds a profile of [type] (a `UserManager.USER_TYPE_PROFILE_*`), paused (quiet mode) or not. */
    fun addProfile(id: Int, type: String, paused: Boolean): UserHandle {
        val flags = ShadowUserManager.FLAG_PROFILE or
            (if (type == UserManager.USER_TYPE_PROFILE_MANAGED) ShadowUserManager.FLAG_MANAGED_PROFILE else 0)
        shadowOf(userManager).addProfile(0, id, type, flags)
        val user = UserHandle.getUserHandleForUid(id * PER_USER_RANGE)
        shadowOf(userManager).setSerialNumberForUser(user, 100L + id)
        FakeSystem.profileTypes[user] = type
        if (paused) FakeSystem.quiet += user
        else shadowOf(userManager).setUserState(user, ShadowUserManager.UserState.STATE_RUNNING_UNLOCKED)
        return user
    }

    /**
     * Installs [pkg] in [user] with one launcher activity, `<pkg>/<pkg>.Main`. [listed] false
     * leaves it installed but without a launcher entry (disabled, or mid-update).
     */
    fun install(pkg: String, user: UserHandle = me, listed: Boolean = true): ComponentName {
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            uid = userId(user) * PER_USER_RANGE + 10_000 + pkg.hashCode().mod(10_000)
            enabled = true
        }
        val activity = ActivityInfo().apply {
            packageName = pkg
            name = "$pkg.Main"
            applicationInfo = appInfo
            exported = true
            enabled = true
        }
        launcherApps.addApplicationInfo(user, pkg, appInfo)
        launcherApps.addEnabledPackage(user, pkg)
        if (user == me) shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = appInfo; activities = arrayOf(activity) })
        if (listed) launcherApps.addActivity(user, launcherActivityInfo(activity, user))
        return ComponentName(pkg, activity.name)
    }

    /** A shortcut [id] that [pkg] has pinned (as after its *Add to home screen*). */
    fun pinShortcut(pkg: String, id: String, label: String, enabled: Boolean = true) {
        val context = object : ContextWrapper(app) {
            override fun getPackageName() = pkg
        }
        val info = ShortcutInfo.Builder(context, id)
            .setShortLabel(label)
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/$id")))
            .setActivity(ComponentName(pkg, "$pkg.Main"))
            .build()
        // The pinned and disabled flags are only set by the system.
        val addFlags = ShortcutInfo::class.java.getMethod("addFlags", Int::class.javaPrimitiveType)
        addFlags.invoke(info, SHORTCUT_FLAG_PINNED)
        if (!enabled) addFlags.invoke(info, SHORTCUT_FLAG_DISABLED)
        FakeSystem.pinned += info
    }

    /** Binds widget [id] to a resizable provider of [pkg], with a settings screen if [reconfigurable]. */
    fun bindWidget(id: Int, pkg: String, label: String, reconfigurable: Boolean): ComponentName {
        val provider = ComponentName(pkg, "$pkg.Widget")
        val info = AppWidgetProviderInfoBuilder.newBuilder()
            .setProviderInfo(
                ActivityInfo().apply {
                    packageName = pkg
                    name = provider.className
                    nonLocalizedLabel = label
                    applicationInfo = ApplicationInfo().apply { packageName = pkg; uid = 10_000 + pkg.hashCode().mod(10_000) }
                },
            )
            .build()
            .apply {
                this.provider = provider
                minWidth = 100
                minHeight = 100
                minResizeWidth = 50
                minResizeHeight = 50
                resizeMode = AppWidgetProviderInfo.RESIZE_BOTH
                targetCellWidth = 2
                targetCellHeight = 2
                if (reconfigurable) {
                    configure = ComponentName(pkg, "$pkg.Configure")
                    widgetFeatures = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
                }
            }
        widgetManager.addBoundWidget(id, info)
        return provider
    }

    /** Stores [items] as the home layout, as Hearth itself would have saved it. */
    fun storeLayout(items: List<PlacedItem<StoredItem>>, unreadable: List<Pair<ItemPos, String>> = emptyList()) {
        val text = WorkspaceFormat.encode(Workspace(items))
        // Lines a newer Hearth wrote (a kind this one can't read): kept as placeholders.
        val newer = unreadable.map { (pos, kind) ->
            """{"container":"${pos.container}","page":${pos.page},"x":${pos.x},"y":${pos.y},"item":{"kind":"$kind","user":0}}"""
        }
        app.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit()
            .putString("workspace_v${WorkspaceFormat.CURRENT}", (listOf(text) + newer).filter { it.isNotEmpty() }.joinToString("\n"))
            .commit()
    }

    fun grantCalendar() = shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

    /**
     * Usage access, granted or not (Robolectric allows every app op unless told otherwise),
     * with some history so suggestions have something to rank.
     */
    fun setUsageAccess(granted: Boolean, recentlyUsed: List<String>) {
        val mode = if (granted) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_DEFAULT
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
        val usage = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        val now = System.currentTimeMillis()
        recentlyUsed.forEachIndexed { i, pkg ->
            usage.addEvent(EventBuilder.buildEvent().setPackage(pkg).setTimeStamp(now - (i + 1) * 60_000L).setEventType(UsageEvents.Event.ACTIVITY_RESUMED).build())
        }
    }

    /**
     * Notification access: the system binds [NotificationDotsService], which reads the
     * notifications posted by [posters]. Disconnect it when done: its dots are static.
     */
    fun grantNotificationAccess(posters: List<String>): ServiceController<NotificationDotsService> {
        val controller = Robolectric.buildService(NotificationDotsService::class.java).create()
        val service = controller.get()
        posters.forEachIndexed { i, pkg ->
            val n = Notification.Builder(app, "default").setContentTitle("Message $i").setContentText("Hello").build()
            shadowOf(service).addActiveNotification(pkg, i, n)
        }
        service.onListenerConnected()
        return controller
    }

    /** Calendar events for At a Glance: one titled [title], starting in half an hour. */
    fun addCalendarEvent(title: String) {
        FakeCalendarProvider.title = title
        Robolectric.setupContentProvider(FakeCalendarProvider::class.java, CalendarContract.AUTHORITY)
    }

    // UserHandle.getIdentifier() is hidden; its hash code is the same number.
    private fun userId(user: UserHandle): Int = user.hashCode()

    private fun launcherActivityInfo(activity: ActivityInfo, user: UserHandle): LauncherActivityInfo {
        // Hidden constructors: LauncherActivityInfo(Context, LauncherActivityInfoInternal).
        val internalClass = Class.forName("android.content.pm.LauncherActivityInfoInternal")
        val statesClass = Class.forName("android.content.pm.IncrementalStatesInfo")
        val states = statesClass.getConstructor(Boolean::class.javaPrimitiveType, Float::class.javaPrimitiveType, Long::class.javaPrimitiveType)
            .newInstance(false, 1f, 0L)
        val internal = internalClass.getConstructor(ActivityInfo::class.java, statesClass, UserHandle::class.java)
            .newInstance(activity, states, user)
        return LauncherActivityInfo::class.java.getDeclaredConstructor(Context::class.java, internalClass)
            .apply { isAccessible = true }
            .newInstance(app, internal)
    }

    companion object {
        private const val PER_USER_RANGE = 100_000
        private const val SHORTCUT_FLAG_PINNED = 1 shl 1 // ShortcutInfo.FLAG_PINNED
        private const val SHORTCUT_FLAG_DISABLED = 1 shl 6 // ShortcutInfo.FLAG_DISABLED

        /**
         * Forget the process-wide singletons: Robolectric gives each test a new Application,
         * but keeps static state, so they would still hold the previous test's.
         */
        fun resetSingletons() {
            listOf(LauncherPrefs::class.java, Widgets::class.java).forEach { cls ->
                cls.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
            }
            // Also cached with the first test's Application, which view models would get.
            androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
                .apply { isAccessible = true }.set(null, null)
            FakeSystem.clear()
            FakeCalendarProvider.title = null
        }

        fun placed(item: StoredItem, container: Container, x: Int, y: Int = 0, page: Int = 0, span: Span = Span.ONE) =
            PlacedItem(item, ItemPos(container, x, y, page), span)
    }
}

/**
 * What the system knows that Robolectric doesn't model, for the shadows below: profile
 * types (Android 15+ tells the default home app which profile is work, private space, ...),
 * quiet mode of profiles other than work profiles, and pinned shortcuts.
 */
object FakeSystem {
    val profileTypes = ConcurrentHashMap<UserHandle, String>()
    val quiet: MutableSet<UserHandle> = ConcurrentHashMap.newKeySet()
    val pinned = CopyOnWriteArrayList<ShortcutInfo>()

    fun clear() {
        profileTypes.clear()
        quiet.clear()
        pinned.clear()
    }
}

@Implements(LauncherApps::class)
class LauncherAppsShadow : ShadowLauncherApps() {
    @Implementation
    protected fun getLauncherUserInfo(user: UserHandle): LauncherUserInfo? {
        val type = FakeSystem.profileTypes[user] ?: return null
        return LauncherUserInfo::class.java.getDeclaredConstructor(String::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .newInstance(type, user.hashCode())
    }

    /** Robolectric only answers queries for dynamic shortcuts. */
    @Implementation
    override fun getShortcuts(query: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo> {
        fun <T> field(name: String): T? {
            @Suppress("UNCHECKED_CAST")
            return LauncherApps.ShortcutQuery::class.java.getDeclaredField(name).apply { isAccessible = true }.get(query) as T?
        }
        val pkg = field<String>("mPackage")
        val ids = field<List<String>>("mShortcutIds")
        return FakeSystem.pinned.filter { it.userHandle == user && (pkg == null || it.`package` == pkg) && (ids == null || it.id in ids) }
    }
}

@Implements(UserManager::class)
class UserManagerShadow : ShadowUserManager() {
    @Implementation
    override fun isQuietModeEnabled(user: UserHandle): Boolean = user in FakeSystem.quiet || super.isQuietModeEnabled(user)
}

/**
 * The platform's rule that observing the calendar provider needs READ_CALENDAR (it throws
 * a SecurityException otherwise, #47). Robolectric lets anyone observe anything.
 */
@Implements(ContentResolver::class)
class CalendarPermissionShadow : ShadowContentResolver() {
    @Implementation
    override fun registerContentObserver(uri: Uri, notifyForDescendents: Boolean, observer: ContentObserver) {
        checkCalendar(uri)
        super.registerContentObserver(uri, notifyForDescendents, observer)
    }

    @Implementation
    override fun registerContentObserver(uri: Uri, notifyForDescendents: Boolean, observer: ContentObserver, userHandle: Int) {
        checkCalendar(uri)
        super.registerContentObserver(uri, notifyForDescendents, observer, userHandle)
    }

    private fun checkCalendar(uri: Uri) {
        if (uri.authority != CalendarContract.AUTHORITY) return
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Permission Denial: opening provider com.android.providers.calendar.CalendarProvider2 requires android.permission.READ_CALENDAR")
        }
    }
}

/** The calendar provider, with one upcoming event. */
class FakeCalendarProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: emptyArray())
        val begin = System.currentTimeMillis() + 30 * 60_000L
        val values = mapOf<String, Any?>(
            CalendarContract.Instances.EVENT_ID to 1L,
            CalendarContract.Instances.TITLE to title,
            CalendarContract.Instances.BEGIN to begin,
            CalendarContract.Instances.END to begin + 60 * 60_000L,
            CalendarContract.Instances.ALL_DAY to 0,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS to CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
            CalendarContract.Instances.STATUS to CalendarContract.Events.STATUS_CONFIRMED,
        )
        if (title != null) cursor.addRow(projection.orEmpty().map { values[it] })
        return cursor
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        @Volatile var title: String? = null
    }
}
