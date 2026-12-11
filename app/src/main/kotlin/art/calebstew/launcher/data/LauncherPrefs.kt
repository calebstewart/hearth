package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.edit
import art.calebstew.launcher.backup.Backup
import art.calebstew.launcher.backup.InstallId
import art.calebstew.launcher.safemode.SafeModeLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The persisted home pages and dock layout. (User preferences live in [LauncherSettings].)
 *
 * One instance per process ([get]): the home screen and the pin-shortcut confirmation
 * activity both change the layout, and must see each other's changes.
 *
 * Nothing stored is lost just because it can't be read right now: entries of a profile that
 * doesn't resolve, or of a kind this build doesn't know, stay in the layout as
 * [WorkspaceItem.Unresolved] (and lines without a usable position are carried along
 * unchanged). They are only dropped once their profile is known to be gone
 * ([reconcileProfiles]), or by the user.
 */
class LauncherPrefs private constructor(context: Context) {
    private val appContext = context
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * When the layout was last taken in, and which of its apps were installed since
     * ([LayoutRestore.Settling]). Kept on this device (a prefs file that isn't backed up):
     * it is about this install's take-in, not part of the layout. Before [_workspace]:
     * loading writes it.
     */
    private val settlingPrefs = context.getSharedPreferences(SETTLING_PREFS, Context.MODE_PRIVATE)
    private val userManager = context.getSystemService(UserManager::class.java)

    /** Stored lines that have no usable position; written back after the layout on save. */
    @Volatile private var unplaced: List<String> = emptyList()

    /**
     * The text under the current layout key as this instance last read or wrote it (null:
     * there was none). When the stored text is something else, another writer changed it
     * (safe mode's reset or restore, [SafeModeLayout]): see [reloadIfChangedElsewhere].
     * Before [_workspace]: loading sets it.
     */
    @Volatile private var storedText: String? = null

    /** How the folder rules see the layout's items ([FolderRules]). Before [_workspace]: loading uses it. */
    val folders: FolderRules<WorkspaceItem> = object : FolderRules<WorkspaceItem> {
        override fun childrenOf(key: WorkspaceItem) = (key as? WorkspaceItem.Folder)?.children
        override fun withChildren(folder: WorkspaceItem, children: List<WorkspaceItem>) =
            (folder as WorkspaceItem.Folder).copy(children = children)
        override fun newFolder(id: Long, children: List<WorkspaceItem>) = WorkspaceItem.Folder(id, "", children)
        override fun folderId(key: WorkspaceItem) = (key as? WorkspaceItem.Folder)?.id
        override fun mayGoInFolder(key: WorkspaceItem) = key is WorkspaceItem.App || key is WorkspaceItem.Shortcut
        override fun isSame(a: WorkspaceItem, b: WorkspaceItem): Boolean = when {
            a == b -> true
            a is WorkspaceItem.Folder || b is WorkspaceItem.Folder -> false
            // Resolved items are equal when they're the same; only an unresolved entry needs
            // its stored form compared (which needs the profile's serial number).
            a is WorkspaceItem.Unresolved || b is WorkspaceItem.Unresolved -> toStored(a).isSameItem(toStored(b))
            else -> false
        }
    }

    private val _workspace = MutableStateFlow(loadWorkspace())
    val workspace: StateFlow<Workspace<WorkspaceItem>> = _workspace.asStateFlow()

    /**
     * Apply [change] to the layout; a null result (rejected drop) leaves it untouched.
     * Folders left with one item become that item ([collapseFolders]), and empty home pages
     * (other than page 0) are removed from the result.
     */
    @Synchronized
    fun updateWorkspace(change: (Workspace<WorkspaceItem>) -> Workspace<WorkspaceItem>?): Boolean {
        // Never on top of a layout that was replaced under it: that would undo the reset.
        reloadIfChangedElsewhere()
        val next = change(_workspace.value)?.collapseFolders(folders)?.removeEmptyPages() ?: return false
        if (next != _workspace.value) saveWorkspace(next)
        return true
    }

    /**
     * Load the stored layout again if something other than this instance has written it
     * since: safe mode's reset or restore ([SafeModeLayout]) writes the stored text directly.
     * A screen that had loaded the layout before (the pin sheet, Settings' export) would
     * otherwise write the old layout back with its next change, undoing the reset.
     */
    @Synchronized
    fun reloadIfChangedElsewhere() {
        if (prefs.getString(workspaceKey(WorkspaceFormat.CURRENT), null) == storedText) return
        Log.i(TAG, "the stored layout was changed elsewhere; loading it again")
        // As at start-up: a layout another install wrote is taken in, never used as it is.
        _workspace.value = loadWorkspace()
    }

    /**
     * Forget items (apps, shortcuts and widgets, in folders too) whose package is no longer
     * installed. Not those with an install in progress ([installing]), nor, for a while after
     * a layout was taken in, those whose app hasn't been installed yet: on a new phone the
     * restored apps are still arriving ([LayoutRestore.mayPrune]). They show as missing
     * meanwhile, and become normal icons once their app is installed.
     */
    fun pruneUninstalled(isInstalled: (packageName: String, user: UserHandle) -> Boolean, installing: Set<Pair<String, UserHandle>> = emptySet()) {
        val now = System.currentTimeMillis()
        val settling = settling()?.takeIf { it.isActive(now) }
        updateWorkspace { ws ->
            val packages = ws.entries(folders).mapNotNullTo(HashSet()) { entry ->
                (entry.key as? WorkspaceItem.Resolved)?.let { it.packageName to it.user }
            }
            val installed = packages.filterTo(HashSet()) { (pkg, user) -> isInstalled(pkg, user) }
            val seen = settling?.let { s -> s.seen + installed.map { (pkg, user) -> packageKey(pkg, user) } }
            if (settling != null && seen != settling.seen) settlingPrefs.edit { putStringSet(KEY_SEEN, seen) }
            val current = settling?.copy(seen = seen.orEmpty())
            ws.removeDeep(folders) { item ->
                item is WorkspaceItem.Resolved && LayoutRestore.mayPrune(
                    key = packageKey(item.packageName, item.user),
                    installed = (item.packageName to item.user) in installed,
                    installing = (item.packageName to item.user) in installing,
                    settling = current,
                    now = now,
                )
            }
        }
    }

    /**
     * Point app entries (home, dock and folders; resolved or not) whose activity is gone,
     * though their package still lists launcher activities in [apps], at one of those
     * instead ([AppIdentity]): an update renamed the activity, or the app switched its icon
     * to another activity-alias. Never adds a copy: an entry whose new activity is already
     * there is removed instead, unless it is a guess ([replaceStale]). [apps] is a complete
     * listing (the app list).
     */
    fun replaceChangedActivities(apps: List<AppEntry>) {
        if (apps.isEmpty()) return
        // A serial number is a binder call: once per profile, not once per entry under the lock.
        val serials = HashMap<UserHandle, Long>()
        fun serial(user: UserHandle) = serials.getOrPut(user) { serialOf(user) }
        val listed = runCatching { launcherActivities(apps, ::serial) }
            .onFailure { Log.w(TAG, "Can't read the launcher activities", it) }
            .getOrNull() ?: return
        updateWorkspace { ws ->
            ws.replaceStale(folders) { item ->
                val stored = when (item) {
                    is WorkspaceItem.App -> StoredItem.App(item.key.component.flattenToString(), serial(item.user))
                    is WorkspaceItem.Unresolved -> item.stored as? StoredItem.App
                    else -> null
                } ?: return@replaceStale null
                AppIdentity.pick(stored, listed)
                    ?.also { Log.i(TAG, "${stored.component} is gone; using ${it.key.component}${if (it.sure) "" else " (a guess)"}") }
                    ?.let { AppIdentity.Pick(fromStored(it.key), it.sure) }
            }
        }
    }

    /** [apps]' launcher activities by package and profile serial ([serialOf]), in [apps]' order. */
    private fun launcherActivities(apps: List<AppEntry>, serialOf: (UserHandle) -> Long): Map<Pair<String, Long>, List<AppIdentity.LauncherActivity>> {
        return apps.groupBy(
            keySelector = { it.packageName to serialOf(it.key.user) },
            valueTransform = { app ->
                // An alias names the activity it stands for; null for an ordinary activity.
                val target = runCatching { app.info.activityInfo.targetActivity }.getOrNull()
                AppIdentity.LauncherActivity(app.key.component.className, target)
            },
        ).filterKeys { (_, serial) -> serial >= 0 }
    }

    private fun packageKey(packageName: String, user: UserHandle) =
        LayoutRestore.packageKey(packageName, userManager.getSerialNumberForUser(user))

    private fun settling(): LayoutRestore.Settling? {
        if (!settlingPrefs.contains(KEY_TAKEN_IN_AT)) return null
        return LayoutRestore.Settling(
            since = settlingPrefs.getLong(KEY_TAKEN_IN_AT, 0L),
            seen = settlingPrefs.getStringSet(KEY_SEEN, emptySet())!!.toSet(),
        )
    }

    /** A layout is being taken in now: its apps may still be on their way. Written before the layout. */
    private fun markTakenIn() =
        settlingPrefs.edit(commit = true) { putLong(KEY_TAKEN_IN_AT, System.currentTimeMillis()).remove(KEY_SEEN) }

    /**
     * When the layout was last taken in from another install (restored from a backup, or
     * imported from a file), in ms since the epoch; null if it never was. Persisted, and
     * kept on this device only.
     */
    fun layoutTakenInAt(): Long? = settling()?.since

    /**
     * Whether a layout was taken in less than [LayoutRestore.SETTLE_MS] ago: apps of a
     * restore may still be installing. Things that react to new installs (adding new apps
     * to home, say) should hold back meanwhile, or every restored app looks new.
     */
    fun isSettlingAfterTakeIn(now: Long = System.currentTimeMillis()): Boolean = settling()?.isActive(now) == true

    /** The profile with stored serial number [serial], or null if there is none. */
    fun userFor(serial: Long): UserHandle? = runCatching { userManager.getUserForSerialNumber(serial) }.getOrNull()

    /**
     * Resolve entries whose profile is available again, and drop those of profiles that were
     * removed. Call once the profiles are known (the app list has loaded) and whenever they
     * change. [visible] are the profiles the launcher lists; with the profiles [UserManager]
     * reports they make up the profiles that exist. A profile missing from both is gone.
     */
    fun reconcileProfiles(visible: Collection<UserHandle>) {
        val live = (runCatching { userManager.userProfiles }.getOrDefault(emptyList()) + visible).toSet()
        val serials = live.mapTo(HashSet(), userManager::getSerialNumberForUser).apply { remove(-1L) }
        updateWorkspace { ws ->
            ws.reconcileProfiles(
                liveSerials = serials,
                unresolved = { (it as? WorkspaceItem.Unresolved)?.stored },
                resolve = ::resolve,
                // A removed user no longer has a serial number.
                isRemoved = { it is WorkspaceItem.Resolved && it.user !in live && userManager.getSerialNumberForUser(it.user) == -1L },
                folders = folders,
            )
        }
    }

    /**
     * Ids of every widget [ws] refers to, including entries that can't be resolved or read
     * right now, stored lines without a position, and safe mode's layout backup: none of
     * those may be freed as orphans, or the widget would be gone when the entry comes back.
     */
    fun referencedWidgetIds(ws: Workspace<WorkspaceItem> = _workspace.value): Set<Int> {
        val ids = HashSet<Int>()
        // In folders too: this build never puts a widget there, but a newer one might.
        ws.entries(folders).forEach { entry ->
            when (val key = entry.key) {
                is WorkspaceItem.Widget -> ids += key.appWidgetId
                is WorkspaceItem.Unresolved -> when (val stored = key.stored) {
                    is StoredItem.Widget -> ids += stored.appWidgetId
                    is StoredItem.Opaque -> WorkspaceFormat.widgetIdIn(stored.line)?.let(ids::add)
                    else -> Unit
                }
                else -> Unit
            }
        }
        unplaced.forEach { line -> WorkspaceFormat.widgetIdIn(line)?.let(ids::add) }
        // Safe mode's copy of the layout from before a reset: its widgets can be restored.
        prefs.getString(SafeModeLayout.KEY_BACKUP, null)?.lineSequence()?.forEach { line ->
            WorkspaceFormat.widgetIdIn(line)?.let(ids::add)
        }
        ids += newerLayoutWidgetIds
        return ids
    }

    /**
     * Widget ids in layouts stored by a newer version of Hearth (`workspace_v<N>` with N above
     * [WorkspaceFormat.CURRENT], and any key derived from one, such as its safe-mode backup),
     * left behind by a downgrade: an upgrade will read them again, so their widgets must stay
     * bound. Anything in them that looks like a widget with an id counts. Read once: this build
     * never writes those keys.
     */
    private val newerLayoutWidgetIds: Set<Int> by lazy {
        runCatching {
            prefs.all.entries
                .filter { (key, _) -> LAYOUT_KEY.matchEntire(key)?.groupValues?.get(1)?.toIntOrNull()?.let { it > WorkspaceFormat.CURRENT } == true }
                .flatMap { (_, value) -> (value as? String)?.lineSequence()?.flatMap(WorkspaceFormat::widgetIdsIn)?.toList().orEmpty() }
                .toSet()
        }.onFailure { Log.w(TAG, "Can't read newer layouts", it) }.getOrDefault(emptySet())
    }

    /**
     * Every pinned shortcut [ws] places, in folders too, including those inside entries this
     * build can't read (and stored lines without a position) whose profile resolves: a newer
     * version's entry may hold shortcuts, which must stay pinned so they're still there when
     * that version reads the line again.
     */
    fun placedShortcuts(ws: Workspace<WorkspaceItem>): List<ShortcutKey> {
        val out = ArrayList<ShortcutKey>()
        fun addStored(line: String) = WorkspaceFormat.shortcutsIn(line).forEach { stored ->
            (resolve(stored) as? WorkspaceItem.Shortcut)?.let { out += it.key }
        }
        ws.entries(folders).forEach { entry ->
            when (val key = entry.key) {
                is WorkspaceItem.Shortcut -> out += key.key
                is WorkspaceItem.Unresolved -> (key.stored as? StoredItem.Opaque)?.let { addStored(it.line) }
                else -> Unit
            }
        }
        unplaced.forEach(::addStored)
        // Safe mode's copy of the layout from before a reset: its shortcuts can be restored,
        // so they stay pinned (as its widgets' ids stay bound, [referencedWidgetIds]).
        prefs.getString(SafeModeLayout.KEY_BACKUP, null)?.lineSequence()?.forEach(::addStored)
        return out
    }

    /**
     * Whether [item] is already in [ws] (in [container], or anywhere if null), in a folder
     * or not, including as an unresolved entry that will become it once its profile
     * resolves ([holds]).
     */
    fun isPlaced(item: WorkspaceItem.Resolved, ws: Workspace<WorkspaceItem> = _workspace.value, container: Container? = null): Boolean =
        ws.holds(item, toStored(item), container, folders) { (it as? WorkspaceItem.Unresolved)?.stored }

    private fun saveWorkspace(ws: Workspace<WorkspaceItem>) {
        _workspace.value = ws
        persist(ws)
    }

    // Must not touch _workspace: also called from its initializer (migration).
    // [also] goes in the same edit: a migration's or a take-in's other changes, so a process
    // killed in between never leaves the new layout with the old bookkeeping.
    private fun persist(ws: Workspace<WorkspaceItem>, also: SharedPreferences.Editor.() -> Unit = {}) {
        val text = WorkspaceFormat.encode(ws.mapKeysNotNull(::toStored), unplaced)
        storedText = text
        prefs.edit {
            putString(workspaceKey(WorkspaceFormat.CURRENT), text)
            also()
        }
    }

    /**
     * Load the newest stored layout. An older format is migrated: re-saved in the current
     * format, then the old entry is removed. A layout written by another install (restored
     * from a backup, see [isForeign]) is first taken in ([LayoutRestore]) and re-saved.
     * Either way the stored layout is this install's from then on ([claim]).
     */
    private fun loadWorkspace(): Workspace<WorkspaceItem> {
        val foreign = isForeign()
        if (foreign) {
            Log.i(TAG, "taking in a layout from another install")
            // Before the layout: killed in between, the next start takes it in again anyway.
            markTakenIn()
        }
        val ws = loadStored(foreign)
        // Usually done already, with the re-saved layout; not when there was none to load.
        prefs.edit { claim(foreign) }
        return ws
    }

    private fun loadStored(foreign: Boolean): Workspace<WorkspaceItem> {
        // What is read now; persist() below replaces it if the layout is re-saved.
        storedText = prefs.getString(workspaceKey(WorkspaceFormat.CURRENT), null)
        unplaced = emptyList()
        for (version in WorkspaceFormat.CURRENT downTo 1) {
            val saved = prefs.getString(workspaceKey(version), null) ?: continue
            val layout = WorkspaceFormat.decode(saved, version).let { if (foreign) adopt(it) else it }
            unplaced = layout.unplaced
            val ws = layout.workspace.mapKeysNotNull(::fromStored).collapseFolders(folders).removeEmptyPages()
            // The taken-in layout and the claim go in one edit: taking in a layout that was
            // already taken in would map its serials a second time.
            if (version != WorkspaceFormat.CURRENT || foreign) {
                persist(ws) {
                    if (version != WorkspaceFormat.CURRENT) remove(workspaceKey(version))
                    claim(foreign)
                }
            }
            return ws
        }
        return migrateLegacyDock(foreign)
    }

    /** v0.0.1 stored the dock as an ordered list under "dock"; map it onto slots 0..n. */
    private fun migrateLegacyDock(foreign: Boolean): Workspace<WorkspaceItem> {
        val legacy = prefs.getString(KEY_LEGACY_DOCK, null) ?: return Workspace()
        val from = storedMainSerial()
        val items = legacy.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line -> WorkspaceFormat.decodeLegacyKey(line) }
            .map { if (foreign) LayoutRestore.adoptItem(it, from, mainSerial) else it }
            .map(::fromStored)
            .mapIndexed { i, item -> PlacedItem(item, ItemPos(Container.Dock, i)) }
            .toList()
        val ws = Workspace(items)
        persist(ws) {
            remove(KEY_LEGACY_DOCK)
            claim(foreign)
        }
        return ws
    }

    // Layouts from other installs (Android Backup, or a file).

    /** This install's main profile (the one Hearth runs in), as a serial number. */
    private val mainSerial: Long get() = userManager.getSerialNumberForUser(Process.myUserHandle())

    /** The main profile's serial recorded with the stored layout, or null if none is. */
    private fun storedMainSerial(): Long? = if (prefs.contains(KEY_MAIN_SERIAL)) prefs.getLong(KEY_MAIN_SERIAL, 0L) else null

    /**
     * Whether the stored layout was written by another install: it says whose it is, and
     * that isn't this install. A layout written before installs were recorded is taken to
     * be this install's, unless a restore marked it ([Backup.onRestoreFinished]).
     */
    private fun isForeign(): Boolean {
        val origin = prefs.getString(KEY_ORIGIN, null) ?: return false
        return origin != InstallId.get(appContext)
    }

    /**
     * Record the stored layout as this install's, with this install's main profile serial.
     * If it was [foreign], safe mode's copy of an earlier layout goes too: it is the other
     * install's, and its widget ids would be another widget's here, so it can't be put back.
     */
    private fun SharedPreferences.Editor.claim(foreign: Boolean) {
        if (foreign) remove(SafeModeLayout.KEY_BACKUP)
        val install = InstallId.get(appContext)
        val serial = mainSerial
        if (prefs.getString(KEY_ORIGIN, null) == install && storedMainSerial() == serial) return
        putString(KEY_ORIGIN, install).putLong(KEY_MAIN_SERIAL, serial)
    }

    /**
     * [layout] from another install, for this one ([LayoutRestore.adopt]); [from] is that
     * install's main profile serial, if known. If taking it in fails, which it shouldn't, its
     * widgets are left out rather than ever used with ids that belong to another device.
     */
    private fun adopt(
        layout: StoredLayout,
        from: Long? = storedMainSerial(),
        keepWidget: (StoredItem.Widget) -> Boolean = { false },
    ): StoredLayout =
        runCatching { LayoutRestore.adopt(layout, from, mainSerial, keepWidget) }.getOrElse { e ->
            Log.w(TAG, "taking in the layout failed; leaving its widgets out", e)
            StoredLayout(
                Workspace(layout.workspace.items.filterNot { hasWidgetId(it.key) }),
                layout.unplaced.filter { WorkspaceFormat.widgetIdIn(it) == null },
            )
        }

    /** Whether [item] (or an item in it) claims a widget id: a widget, or an unreadable widget line. */
    private fun hasWidgetId(item: StoredItem): Boolean = when (item) {
        is StoredItem.Widget -> true
        is StoredItem.Opaque -> WorkspaceFormat.widgetIdIn(item.line) != null
        is StoredItem.Folder -> item.children.any(::hasWidgetId)
        else -> false
    }

    /**
     * Replace the layout with [layout], written by another install (or an earlier one)
     * whose main profile had serial [mainSerial] (null if unknown): an imported file. Its
     * widgets become *Re-add widget* placeholders, except those [keepWidget] accepts (a file
     * this install exported: widgets whose id is still bound, see [LayoutRestore.adopt]).
     * Widgets of the current layout are freed as they leave it, as with any removal.
     */
    @Synchronized
    fun replaceWithForeign(layout: StoredLayout, mainSerial: Long?, keepWidget: (StoredItem.Widget) -> Boolean = { false }) {
        val adopted = adopt(layout, mainSerial, keepWidget)
        // Its apps may not all be installed here yet.
        markTakenIn()
        unplaced = adopted.unplaced
        saveWorkspace(adopted.workspace.mapKeysNotNull(::fromStored).collapseFolders(folders).removeEmptyPages())
    }

    /** The layout in the current stored format, with this install's main profile serial: for export. */
    @Synchronized
    fun exportLayout(): Pair<String, Long> {
        reloadIfChangedElsewhere()
        return WorkspaceFormat.encode(_workspace.value.mapKeysNotNull(::toStored), unplaced) to mainSerial
    }

    private fun toStored(item: WorkspaceItem): StoredItem = when (item) {
        is WorkspaceItem.App -> StoredItem.App(item.key.component.flattenToString(), serialOf(item.user))
        is WorkspaceItem.Shortcut -> StoredItem.Shortcut(item.key.packageName, item.key.id, serialOf(item.user))
        is WorkspaceItem.Widget -> StoredItem.Widget(item.appWidgetId, item.provider.flattenToString(), serialOf(item.user))
        is WorkspaceItem.Folder -> StoredItem.Folder(item.id, item.name, item.children.map(::toStored))
        is WorkspaceItem.Unresolved -> item.stored
    }

    private fun serialOf(user: UserHandle): Long = userManager.getSerialNumberForUser(user)

    /**
     * Unresolved (kept as stored) if its profile doesn't resolve now, or it can't be read. A
     * folder always reads; each of its items resolves or not on its own.
     */
    private fun fromStored(item: StoredItem): WorkspaceItem = when (item) {
        is StoredItem.Folder -> WorkspaceItem.Folder(item.id, item.name, item.children.map(::fromStored))
        else -> resolve(item) ?: WorkspaceItem.Unresolved(item)
    }

    private fun resolve(item: StoredItem): WorkspaceItem.Resolved? = when (item) {
        is StoredItem.App -> {
            val component = ComponentName.unflattenFromString(item.component)
            val user = userManager.getUserForSerialNumber(item.userSerial)
            if (component != null && user != null) WorkspaceItem.App(AppKey(component, user)) else null
        }
        is StoredItem.Shortcut -> userManager.getUserForSerialNumber(item.userSerial)?.let { user ->
            WorkspaceItem.Shortcut(ShortcutKey(item.packageName, item.id, user))
        }
        is StoredItem.Widget -> {
            val provider = ComponentName.unflattenFromString(item.provider)
            val user = userManager.getUserForSerialNumber(item.userSerial)
            if (provider != null && user != null) WorkspaceItem.Widget(item.appWidgetId, provider, user) else null
        }
        // Folders are never unresolved (fromStored); unreadable entries never resolve.
        // A widget to add again only becomes a widget once re-added (with a new id).
        is StoredItem.Folder, is StoredItem.Opaque, is StoredItem.PendingWidget -> null
    }

    companion object {
        /**
         * Each format version has its own key: "workspace_v1", "workspace_v2", ...
         * (SafeModeLayout writes the current one directly.)
         */
        private fun workspaceKey(version: Int) = "workspace_v$version"
        private const val KEY_LEGACY_DOCK = "dock"

        /** A layout key of any version, or a key derived from one ([newerLayoutWidgetIds]). */
        private val LAYOUT_KEY = Regex("""workspace_v(\d+)(_.*)?""")
        private const val TAG = "LauncherPrefs"

        /** The layout's prefs file: backed up ([Backup]). */
        const val PREFS = "launcher"

        /**
         * The install that wrote the stored layout ([InstallId]), or [Backup.RESTORED] once a
         * restore put it there. Absent before installs were recorded.
         */
        const val KEY_ORIGIN = "layout_origin"

        /** The serial number of the main profile of the install that wrote the stored layout. */
        private const val KEY_MAIN_SERIAL = "layout_main_user"

        /** [settlingPrefs]' file: not backed up (not in data_extraction_rules.xml). */
        private const val SETTLING_PREFS = "layout_settling"
        private const val KEY_TAKEN_IN_AT = "taken_in_at"
        private const val KEY_SEEN = "seen_installed"

        @Volatile private var instance: LauncherPrefs? = null

        /**
         * The stored layout was written directly ([SafeModeLayout]): if this process has
         * loaded it, load it again ([reloadIfChangedElsewhere]). Loads nothing otherwise.
         */
        fun storedLayoutChanged() {
            instance?.reloadIfChangedElsewhere()
        }

        fun get(context: Context): LauncherPrefs =
            instance ?: synchronized(this) {
                instance ?: LauncherPrefs(context.applicationContext).also { instance = it }
            }
    }
}
