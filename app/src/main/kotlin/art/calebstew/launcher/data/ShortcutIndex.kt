package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import art.calebstew.launcher.notifications.PackageUser
import art.calebstew.launcher.search.normalizeForSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A static or dynamic app shortcut that drawer search can match. */
data class IndexedShortcut(
    val key: ShortcutKey,
    val label: String,
    /** The activity it belongs to, if the app said (to pair it with the right drawer entry). */
    val activity: ComponentName?,
    /** Short and long label in [normalizeForSearch] form, for matching. */
    val searchLabels: List<String>,
    val info: ShortcutInfo,
)

/**
 * Cache of every app's static (manifest) and dynamic shortcuts, for drawer search, so typing
 * never queries the system.
 *
 * Only [setUsers]' profiles are indexed: the caller passes the ones whose apps are listed (a
 * paused work profile or a locked private space never is). Changing that set drops the
 * profiles that left at once. Each profile is queried once when it is added, and each package
 * again when it reports changed shortcuts or is updated; everything runs on one background
 * thread, in order.
 *
 * Shortcut APIs only work for the default home app ([LauncherApps.hasShortcutHostPermission]).
 * Without that the index is empty; [refreshPermission] notices when Hearth becomes (or stops
 * being) the default home app.
 */
class ShortcutIndex(context: Context, private val scope: CoroutineScope) {
    private val launcherApps = context.applicationContext.getSystemService(LauncherApps::class.java)
    private val userManager = context.applicationContext.getSystemService(UserManager::class.java)

    private val _shortcuts = MutableStateFlow<Map<PackageUser, List<IndexedShortcut>>>(emptyMap())
    val shortcuts: StateFlow<Map<PackageUser, List<IndexedShortcut>>> = _shortcuts.asStateFlow()

    /** One update at a time, in order. [users] and [hostPermission] are only touched on it. */
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private var users: Set<UserHandle> = emptySet()
    private var hostPermission = false

    private val callback = object : LauncherApps.Callback() {
        // The list passed here has key fields only (no labels: ShortcutInfo.hasKeyFieldsOnly),
        // so indexing it would drop every shortcut of the package. Query them in full instead.
        override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) =
            update { requery(packageName, user) }
        override fun onPackageRemoved(packageName: String, user: UserHandle) = update { remove(packageName, user) }
        override fun onPackageAdded(packageName: String, user: UserHandle) = update { requery(packageName, user) }
        override fun onPackageChanged(packageName: String, user: UserHandle) = update { requery(packageName, user) }
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            update { packageNames.forEach { requery(it, user) } }
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            update { packageNames.forEach { remove(it, user) } }
        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) =
            update { packageNames.forEach { remove(it, user) } }
        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) =
            update { packageNames.forEach { requery(it, user) } }
    }

    fun start() = launcherApps.registerCallback(callback)

    fun stop() = launcherApps.unregisterCallback(callback)

    /** Index exactly these profiles: drop the others' shortcuts, query any new ones. */
    fun setUsers(users: Set<UserHandle>) = update {
        val permission = hasPermission()
        val added = if (permission != hostPermission) users else users - this.users
        hostPermission = permission
        this.users = users
        _shortcuts.value = if (permission) _shortcuts.value.filterKeys { it.user in users } else emptyMap()
        if (permission) added.forEach(::queryUser)
    }

    /** Re-index everything if Hearth became, or stopped being, the default home app. */
    fun refreshPermission() = update {
        val permission = hasPermission()
        if (permission == hostPermission) return@update
        hostPermission = permission
        _shortcuts.value = emptyMap()
        if (permission) users.forEach(::queryUser)
    }

    private fun update(block: () -> Unit) {
        scope.launch(dispatcher) { block() }
    }

    private fun hasPermission(): Boolean = runCatching { launcherApps.hasShortcutHostPermission() }.getOrDefault(false)

    private fun queryUser(user: UserHandle) {
        val found = query(user, packageName = null) ?: return
        val byPackage = found.groupBy { PackageUser(it.key.packageName, user) }
        _shortcuts.value = _shortcuts.value.filterKeys { it.user != user } + byPackage
    }

    private fun requery(packageName: String, user: UserHandle) {
        if (user !in users || !hostPermission) return
        val found = query(user, packageName) ?: return remove(packageName, user)
        put(PackageUser(packageName, user), found)
    }

    private fun put(owner: PackageUser, list: List<IndexedShortcut>) {
        _shortcuts.value = if (list.isEmpty()) _shortcuts.value - owner else _shortcuts.value + (owner to list)
    }

    private fun remove(packageName: String, user: UserHandle) {
        _shortcuts.value -= PackageUser(packageName, user)
    }

    /** [user]'s shortcuts (only [packageName]'s if given); null if they can't be read now. */
    private fun query(user: UserHandle, packageName: String?): List<IndexedShortcut>? = try {
        if (!userManager.isUserUnlocked(user) || userManager.isQuietModeEnabled(user)) {
            null
        } else {
            val query = LauncherApps.ShortcutQuery()
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
            if (packageName != null) query.setPackage(packageName)
            launcherApps.getShortcuts(query, user).orEmpty().toIndexed()
        }
    } catch (e: RuntimeException) {
        // SecurityException (not the default home app any more), IllegalStateException
        // (user locked or stopped), ...
        Log.i(TAG, "can't query shortcuts for $user: ${e.message}")
        null
    }

    private fun List<ShortcutInfo>.toIndexed(): List<IndexedShortcut> =
        filter { it.isEnabled && (it.isDynamic || it.isDeclaredInManifest) && !it.isExcludedFromLauncher() }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
            .mapNotNull { info ->
                val short = info.shortLabel?.toString()?.trim().orEmpty()
                val long = info.longLabel?.toString()?.trim().orEmpty()
                val label = short.ifEmpty { long }
                if (label.isEmpty()) return@mapNotNull null
                IndexedShortcut(
                    key = ShortcutKey(info.`package`, info.id, info.userHandle),
                    label = label,
                    activity = info.activity,
                    searchLabels = listOf(short, long).filter { it.isNotEmpty() }.distinct().map(::normalizeForSearch),
                    info = info,
                )
            }

    /** Shortcuts an app keeps out of launchers (Android 13+), e.g. for assistant use only. */
    private fun ShortcutInfo.isExcludedFromLauncher(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isExcludedFromSurfaces(ShortcutInfo.SURFACE_LAUNCHER)

    private companion object {
        const val TAG = "ShortcutIndex"
    }
}

/** An app shortcut drawer search may show, with the drawer entry ([app]) it belongs to. */
data class SearchShortcut(val shortcut: IndexedShortcut, val app: AppEntry)

/**
 * The [index]ed shortcuts of apps that search may show right now, in the drawer's app order.
 * Only apps listed in [state] and [searchable] count, so a paused work profile's or a locked
 * private space's shortcuts never show even if the index still had them for a moment. Apps
 * hidden from the drawer ([isHidden]) bring theirs only if [showHidden], as with the apps.
 */
fun shortcutsForSearch(
    state: AppsState,
    index: Map<PackageUser, List<IndexedShortcut>>,
    isHidden: (AppEntry) -> Boolean = { false },
    showHidden: Boolean = true,
): List<SearchShortcut> {
    if (index.isEmpty()) return emptyList()
    val apps = searchable(state.apps, AppEntry::profile, state.privateSpace, isHidden, showHidden)
    val byKey = apps.associateBy { it.key }
    val byPackage = LinkedHashMap<PackageUser, AppEntry>()
    apps.forEach { byPackage.putIfAbsent(PackageUser(it.packageName, it.key.user), it) }
    return byPackage.flatMap { (owner, app) ->
        index[owner].orEmpty().map { s -> SearchShortcut(s, s.activity?.let { byKey[AppKey(it, owner.user)] } ?: app) }
    }
}
