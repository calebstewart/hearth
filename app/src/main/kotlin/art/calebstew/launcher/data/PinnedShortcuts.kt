package art.calebstew.launcher.data

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import art.calebstew.launcher.notifications.PackageUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A pinned shortcut on the workspace, as last queried from its app. */
data class PinnedShortcut(
    val key: ShortcutKey,
    val label: String,
    val enabled: Boolean,
    /** Why it is disabled, from the app (or null). Only meaningful when not [enabled]. */
    val disabledMessage: String?,
    val info: ShortcutInfo,
)

/**
 * Live state of the pinned shortcuts placed on the workspace.
 *
 * Shortcuts are requeried (`FLAG_MATCH_PINNED`) whenever the placed set changes, when an app
 * reports changed shortcuts, and when packages change. A shortcut its app no longer has
 * pinned is reported through [onGone] so it can be dropped from the workspace. Disabled
 * shortcuts stay, with [PinnedShortcut.enabled] false.
 *
 * Shortcut APIs only work for the default home app, and not for a locked or paused
 * profile; then nothing is changed (see [PinnedLookup.Unknown]).
 */
class PinnedShortcuts(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val userManager = appContext.getSystemService(UserManager::class.java)

    private val _shortcuts = MutableStateFlow<Map<ShortcutKey, PinnedShortcut>>(emptyMap())
    val shortcuts: StateFlow<Map<ShortcutKey, PinnedShortcut>> = _shortcuts.asStateFlow()

    /** Called (off the main thread) with shortcuts that are no longer pinned. */
    var onGone: (Set<ShortcutKey>) -> Unit = {}

    @Volatile private var placed: Set<ShortcutKey> = emptySet()

    /** One query at a time, in order, so a stale result never overwrites a newer one. */
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    /** Held while an app's pins are read and set ([pin], [keepPinned]), so neither undoes the other. */
    private val pinLock = Any()

    private val callback = object : LauncherApps.Callback() {
        override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) =
            refresh(packageName, user)
        // Uninstalls are handled by the workspace's uninstall check (see canQuery).
        override fun onPackageRemoved(packageName: String, user: UserHandle) = Unit
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = Unit
        override fun onPackageAdded(packageName: String, user: UserHandle) = refresh(packageName, user)
        override fun onPackageChanged(packageName: String, user: UserHandle) = refresh(packageName, user)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            packageNames.forEach { refresh(it, user) }
    }

    fun start() = launcherApps.registerCallback(callback)

    fun stop() = launcherApps.unregisterCallback(callback)

    /** The shortcuts now on the workspace; queries any that are new. */
    fun setPlaced(keys: Set<ShortcutKey>) {
        val added = keys - placed
        placed = keys
        refresh(added, forgetUnplaced = true)
    }

    /** Requery every placed shortcut (e.g. after a profile is unpaused). */
    fun refreshAll() = refresh(placed)

    private fun refresh(packageName: String, user: UserHandle) =
        refresh(placed.filter { it.packageName == packageName && it.user == user })

    private fun refresh(keys: Collection<ShortcutKey>, forgetUnplaced: Boolean = false) {
        if (keys.isEmpty() && !forgetUnplaced) return
        scope.launch(dispatcher) {
            val lookups = lookupPinned(keys, { PackageUser(it.packageName, it.user) }, { it.id }, ::query)
            val state = mergePinned(_shortcuts.value, placed, lookups)
            _shortcuts.value = state.known
            if (state.gone.isNotEmpty()) onGone(state.gone)
        }
    }

    /** Pinned shortcuts of [owner] among [ids], by id; null if that can't be known right now. */
    private fun query(owner: PackageUser, ids: Set<String>): Map<String, PinnedShortcut>? {
        if (!canQuery(owner)) return null
        return try {
            val query = LauncherApps.ShortcutQuery()
                .setPackage(owner.packageName)
                .setShortcutIds(ids.toList())
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            launcherApps.getShortcuts(query, owner.user).orEmpty()
                .filter { it.isPinned }
                .associate { it.id to it.toPinned(owner.user) }
        } catch (e: RuntimeException) {
            // SecurityException (not the default home app any more), IllegalStateException
            // (user locked or stopped), ...
            Log.i(TAG, "can't query shortcuts of ${owner.packageName}: ${e.message}")
            null
        }
    }

    /**
     * Whether a query for [owner] can be trusted to list every shortcut still pinned. A
     * missing or disabled package (uninstalled, mid-update) is left to the uninstall check,
     * which can tell the two apart; an empty answer here mustn't drop shortcuts.
     */
    private fun canQuery(owner: PackageUser): Boolean = runCatching {
        launcherApps.hasShortcutHostPermission() &&
            userManager.isUserUnlocked(owner.user) &&
            !userManager.isQuietModeEnabled(owner.user) &&
            launcherApps.isPackageEnabled(owner.packageName, owner.user)
    }.getOrDefault(false)

    /**
     * Unpin [owner]'s shortcuts that are no longer on the workspace. The ids kept are read
     * when this runs, so a shortcut pinned ([pin]) since it was asked for stays pinned.
     * Failures are logged and ignored: the shortcut then simply stays pinned in the system.
     */
    fun keepPinned(owner: PackageUser) {
        scope.launch(dispatcher) {
            // Read and set under the lock [pin] holds, so a pin can't land in between (and
            // then be undone by these stale ids).
            synchronized(pinLock) {
                val remaining = idsOf(owner)
                runCatching { launcherApps.pinShortcuts(owner.packageName, remaining.toList(), owner.user) }
                    .onFailure { Log.i(TAG, "can't update pinned shortcuts of ${owner.packageName}: ${it.message}") }
            }
        }
    }

    /**
     * Pin [key], one of its app's shortcuts (dynamic or from its manifest), keeping the app's
     * other pins. Called, on the main thread, just before it is placed on the workspace,
     * which only happens if this returns true. False if it couldn't be pinned: Hearth isn't
     * the default home app, the profile is locked or paused, or the app no longer has it.
     */
    fun pin(key: ShortcutKey): Boolean = synchronized(pinLock) {
        val owner = PackageUser(key.packageName, key.user)
        val pinnedNow = runCatching {
            val query = LauncherApps.ShortcutQuery()
                .setPackage(key.packageName)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            launcherApps.getShortcuts(query, key.user).orEmpty().filter { it.isPinned }.mapTo(HashSet()) { it.id }
        }.getOrNull()
        val ids = idsToPin(pinnedNow, idsOf(owner), key.id)
        runCatching {
            check(launcherApps.hasShortcutHostPermission()) { "not the default home app" }
            launcherApps.pinShortcuts(key.packageName, ids.toList(), key.user)
        }.onFailure {
            Log.i(TAG, "can't pin shortcut ${key.id} of ${key.packageName}: ${it.message}")
        }.isSuccess.also { ok ->
            // Placed from now on: an unpin queued before this sees it, and it's queried
            // straight away rather than when the workspace next changes.
            if (ok) {
                placed = placed + key
                refresh(listOf(key))
            }
        }
    }

    /** [owner]'s shortcut ids on the workspace. */
    private fun idsOf(owner: PackageUser): Set<String> =
        placed.filter { it.packageName == owner.packageName && it.user == owner.user }.mapTo(HashSet()) { it.id }

    private fun ShortcutInfo.toPinned(user: UserHandle) = PinnedShortcut(
        key = ShortcutKey(`package`, id, user),
        label = (shortLabel ?: longLabel)?.toString()?.trim().orEmpty().ifEmpty { id },
        enabled = isEnabled,
        disabledMessage = disabledMessage?.toString()?.takeIf { it.isNotBlank() },
        info = this,
    )

    private companion object {
        const val TAG = "PinnedShortcuts"
    }
}
