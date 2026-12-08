package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.edit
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
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val userManager = context.getSystemService(UserManager::class.java)

    /** Stored lines that have no usable position; written back after the layout on save. */
    @Volatile private var unplaced: List<String> = emptyList()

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
        val next = change(_workspace.value)?.collapseFolders(folders)?.removeEmptyPages() ?: return false
        if (next != _workspace.value) saveWorkspace(next)
        return true
    }

    /** Forget items (apps, shortcuts and widgets, in folders too) whose package is no longer installed. */
    fun pruneUninstalled(isInstalled: (packageName: String, user: UserHandle) -> Boolean) {
        updateWorkspace { ws -> ws.removeDeep(folders) { it is WorkspaceItem.Resolved && !isInstalled(it.packageName, it.user) } }
    }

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
        return ids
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
    private fun persist(ws: Workspace<WorkspaceItem>) {
        val text = WorkspaceFormat.encode(ws.mapKeysNotNull(::toStored), unplaced)
        prefs.edit { putString(workspaceKey(WorkspaceFormat.CURRENT), text) }
    }

    /**
     * Load the newest stored layout. An older format is migrated: re-saved in the current
     * format, then the old entry is removed.
     */
    private fun loadWorkspace(): Workspace<WorkspaceItem> {
        for (version in WorkspaceFormat.CURRENT downTo 1) {
            val saved = prefs.getString(workspaceKey(version), null) ?: continue
            val layout = WorkspaceFormat.decode(saved, version)
            unplaced = layout.unplaced
            val ws = layout.workspace.mapKeysNotNull(::fromStored).collapseFolders(folders).removeEmptyPages()
            if (version != WorkspaceFormat.CURRENT) {
                persist(ws)
                prefs.edit { remove(workspaceKey(version)) }
            }
            return ws
        }
        return migrateLegacyDock()
    }

    /** v0.0.1 stored the dock as an ordered list under "dock"; map it onto slots 0..n. */
    private fun migrateLegacyDock(): Workspace<WorkspaceItem> {
        val legacy = prefs.getString(KEY_LEGACY_DOCK, null) ?: return Workspace()
        val items = legacy.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line -> WorkspaceFormat.decodeLegacyKey(line)?.let(::fromStored) }
            .mapIndexed { i, item -> PlacedItem(item, ItemPos(Container.Dock, i)) }
            .toList()
        val ws = Workspace(items)
        persist(ws)
        prefs.edit { remove(KEY_LEGACY_DOCK) }
        return ws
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
        is StoredItem.Folder, is StoredItem.Opaque -> null
    }

    companion object {
        /**
         * Each format version has its own key: "workspace_v1", "workspace_v2", ...
         * (SafeModeLayout writes the current one directly.)
         */
        private fun workspaceKey(version: Int) = "workspace_v$version"
        private const val KEY_LEGACY_DOCK = "dock"

        @Volatile private var instance: LauncherPrefs? = null

        fun get(context: Context): LauncherPrefs =
            instance ?: synchronized(this) {
                instance ?: LauncherPrefs(context.applicationContext).also { instance = it }
            }
    }
}
