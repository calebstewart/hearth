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
import java.util.concurrent.atomic.AtomicInteger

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

    /**
     * Whether a layout taken in from another install (restored or imported) is settling
     * (`LauncherPrefs.isSettlingAfterTakeIn`). Meanwhile a shortcut found gone isn't reported
     * to [onGone]: it may be one of that layout's, which this install never pinned, so it is
     * pinned again and kept as a placeholder if that doesn't bring it back ([goneShortcuts]).
     * Called off the main thread.
     */
    var isSettling: () -> Boolean = { false }

    @Volatile private var placed: Set<ShortcutKey> = emptySet()

    /** Shortcuts found gone but kept while settling ([isSettling]); looked at again by [refreshHeld]. */
    @Volatile private var held: Set<ShortcutKey> = emptySet()

    /**
     * Gone shortcuts already pinned again ([repin]), so a shortcut its app doesn't have isn't
     * pinned over and over. Forgotten for an app when it is installed (again). Only used on
     * [dispatcher].
     */
    private val repinTried = HashSet<ShortcutKey>()

    /**
     * Held shortcuts their app has since listed ([LauncherApps.Callback.onShortcutsChanged]),
     * so they were pinned again once more then: an app's manifest shortcuts may be published
     * only after the install callback, and its dynamic ones only once it has run. Once per
     * shortcut (until its app is installed again), so the change pinning itself reports can't
     * loop. Only used on [dispatcher].
     */
    private val repinListed = HashSet<ShortcutKey>()

    /** One query at a time, in order, so a stale result never overwrites a newer one. */
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    /** Work queued on [dispatcher] and not yet finished (or cancelled). */
    private val pending = AtomicInteger()

    /**
     * Whether everything queued so far (queries, pins and unpins) has finished. For tests,
     * which wait for it rather than for a while (#171).
     */
    val isIdle: Boolean get() = pending.get() == 0

    /** Run [block] on [dispatcher], counted in [pending] until it completes or is cancelled. */
    private fun work(block: suspend CoroutineScope.() -> Unit) {
        pending.incrementAndGet()
        scope.launch(dispatcher, block = block).invokeOnCompletion { pending.decrementAndGet() }
    }

    /** Held while an app's pins are read and set ([pin], [keepPinned]), so neither undoes the other. */
    private val pinLock = Any()

    private val callback = object : LauncherApps.Callback() {
        override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) =
            refresh(packageName, user, listed = runCatching { shortcuts.mapTo(HashSet()) { it.id } }.getOrNull())
        // Uninstalls are handled by the workspace's uninstall check (see canQuery).
        override fun onPackageRemoved(packageName: String, user: UserHandle) = Unit
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = Unit
        // A newly installed app (a restored one, say) may have the shortcuts that weren't
        // there to pin before: worth pinning again. onShortcutsChanged, which pinning itself
        // causes, only does that once per shortcut ([repinListed]).
        override fun onPackageAdded(packageName: String, user: UserHandle) = refresh(packageName, user, installed = true)
        override fun onPackageChanged(packageName: String, user: UserHandle) = refresh(packageName, user)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            packageNames.forEach { refresh(it, user, installed = true) }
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

    /**
     * Look again at shortcuts kept as placeholders while a taken-in layout settled, once it
     * no longer is: those still gone then go as usual. Cheap when there are none.
     */
    fun refreshHeld() {
        val keys = held
        if (keys.isEmpty() || runCatching(isSettling).getOrDefault(true)) return
        refresh(keys)
    }

    /**
     * Requery [packageName]'s placed shortcuts. [installed]: the app was (re)installed, so
     * pinning its held shortcuts is tried again. [listed]: the ids the app has now; a held
     * shortcut among them is pinned again the first time it is seen there ([repinListed]).
     */
    private fun refresh(packageName: String, user: UserHandle, installed: Boolean = false, listed: Set<String>? = null) {
        val keys = placed.filter { it.packageName == packageName && it.user == user }
        if (keys.isNotEmpty() && (installed || listed != null)) {
            work {
                if (installed) {
                    repinTried.removeAll(keys.toSet())
                    repinListed.removeAll(keys.toSet())
                } else if (listed != null) {
                    val nowHeld = held
                    val newlyListed = keys.filter { it in nowHeld && it in repinTried && it.id in listed && repinListed.add(it) }
                    repinTried.removeAll(newlyListed.toSet())
                }
            }
        }
        refresh(keys)
    }

    private fun refresh(keys: Collection<ShortcutKey>, forgetUnplaced: Boolean = false) {
        if (keys.isEmpty() && !forgetUnplaced) return
        work {
            val lookups = lookupPinned(keys, { PackageUser(it.packageName, it.user) }, { it.id }, ::query)
            val state = mergePinned(_shortcuts.value, placed, lookups)
            _shortcuts.value = state.known
            val found = lookups.filterValues { it is PinnedLookup.Found }.keys
            val settling = state.gone.isNotEmpty() && runCatching(isSettling).getOrDefault(false)
            val gone = goneShortcuts(state.gone, settling, repinTried)
            val stillPlaced = placed
            held = (held - found - gone.remove + gone.hold).filterTo(HashSet()) { it in stillPlaced }
            repinTried.retainAll(stillPlaced)
            repinListed.retainAll(stillPlaced)
            if (gone.repin.isNotEmpty()) repin(gone.repin)
            if (gone.remove.isNotEmpty()) onGone(gone.remove)
        }
    }

    /**
     * Pin [keys] again: shortcuts of a taken-in layout found gone, which this install never
     * pinned ([goneShortcuts]). Each app's pins are set as a whole, so its pins and placed
     * shortcuts are kept ([repinIds]); ids the app doesn't have are skipped by the system.
     * Only as the default home app; failures are logged and ignored (they stay placeholders).
     * Then they are looked up again. On [dispatcher].
     */
    private fun repin(keys: Set<ShortcutKey>) {
        repinTried += keys
        val mayPin = runCatching { launcherApps.hasShortcutHostPermission() }.getOrDefault(false)
        if (!mayPin) return
        synchronized(pinLock) {
            val plan = runCatching {
                repinIds(keys, { PackageUser(it.packageName, it.user) }, { it.id }, ::pinnedIds, ::idsOf)
            }.getOrElse { emptyMap() }
            plan.forEach { (owner, ids) ->
                runCatching { launcherApps.pinShortcuts(owner.packageName, ids.toList(), owner.user) }
                    .onFailure { Log.i(TAG, "can't pin restored shortcuts of ${owner.packageName}: ${it.message}") }
            }
        }
        refresh(keys)
    }

    /** The ids of [owner]'s shortcuts the system reports pinned by Hearth; null if they can't be read. */
    private fun pinnedIds(owner: PackageUser): Set<String>? = runCatching {
        val query = LauncherApps.ShortcutQuery()
            .setPackage(owner.packageName)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        launcherApps.getShortcuts(query, owner.user).orEmpty().filter { it.isPinned }.mapTo(HashSet()) { it.id }
    }.getOrNull()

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
     * Undo [pin] for [keys], pinned for something that then wasn't placed after all (an undo
     * that was refused, #164). Those not on the workspace ([stillPlaced]) stop counting as
     * placed, and their apps' pins are set again without them ([idsAfterUnpin]), under the
     * lock [pin] holds, as [keepPinned] does. Called on the main thread, as [pin] is.
     * Failures are logged and ignored: the shortcut then stays pinned in the system.
     */
    fun unpin(keys: Collection<ShortcutKey>, stillPlaced: Set<ShortcutKey>) {
        val dropped = keys.filterTo(HashSet()) { it !in stillPlaced }
        if (dropped.isEmpty()) return
        placed = placed - dropped
        work {
            synchronized(pinLock) {
                dropped.groupBy { PackageUser(it.packageName, it.user) }.forEach { (owner, ownerKeys) ->
                    val ids = idsAfterUnpin(pinnedIds(owner), idsOf(owner), ownerKeys.mapTo(HashSet()) { it.id })
                    runCatching { launcherApps.pinShortcuts(owner.packageName, ids.toList(), owner.user) }
                        .onFailure { Log.i(TAG, "can't unpin shortcuts of ${owner.packageName}: ${it.message}") }
                }
            }
        }
    }

    /**
     * Unpin [owner]'s shortcuts that are no longer on the workspace. The ids kept are read
     * when this runs, so a shortcut pinned ([pin]) since it was asked for stays pinned.
     * Failures are logged and ignored: the shortcut then simply stays pinned in the system.
     */
    fun keepPinned(owner: PackageUser) {
        work {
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
        val ids = idsToPin(pinnedIds(owner), idsOf(owner), key.id)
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
