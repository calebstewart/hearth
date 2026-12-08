package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The persisted home pages and dock layout. (User preferences live in [LauncherSettings].)
 *
 * One instance per process ([get]): the home screen and the pin-shortcut confirmation
 * activity both change the layout, and must see each other's changes.
 */
class LauncherPrefs private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val userManager = context.getSystemService(UserManager::class.java)

    private val _workspace = MutableStateFlow(loadWorkspace())
    val workspace: StateFlow<Workspace<WorkspaceItem>> = _workspace.asStateFlow()

    /**
     * Apply [change] to the layout; a null result (rejected drop) leaves it untouched.
     * Empty home pages (other than page 0) are removed from the result.
     */
    @Synchronized
    fun updateWorkspace(change: (Workspace<WorkspaceItem>) -> Workspace<WorkspaceItem>?): Boolean {
        val next = change(_workspace.value)?.removeEmptyPages() ?: return false
        if (next != _workspace.value) saveWorkspace(next)
        return true
    }

    /** Forget items (apps and shortcuts) whose package is no longer installed. */
    fun pruneUninstalled(isInstalled: (packageName: String, user: UserHandle) -> Boolean) {
        updateWorkspace { ws -> ws.removeAll { !isInstalled(it.packageName, it.user) } }
    }

    private fun saveWorkspace(ws: Workspace<WorkspaceItem>) {
        _workspace.value = ws
        persist(ws)
    }

    // Must not touch _workspace: also called from its initializer (migration).
    private fun persist(ws: Workspace<WorkspaceItem>) {
        val text = WorkspaceFormat.encode(ws.mapKeysNotNull(::toStored))
        prefs.edit { putString(workspaceKey(WorkspaceFormat.CURRENT), text) }
    }

    /**
     * Load the newest stored layout. An older format is migrated: re-saved in the current
     * format, then the old entry is removed.
     */
    private fun loadWorkspace(): Workspace<WorkspaceItem> {
        for (version in WorkspaceFormat.CURRENT downTo 1) {
            val saved = prefs.getString(workspaceKey(version), null) ?: continue
            val ws = WorkspaceFormat.decode(saved, version).mapKeysNotNull(::fromStored).removeEmptyPages()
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

    private fun toStored(item: WorkspaceItem): StoredItem {
        val serial = userManager.getSerialNumberForUser(item.user)
        return when (item) {
            is WorkspaceItem.App -> StoredItem.App(item.key.component.flattenToString(), serial)
            is WorkspaceItem.Shortcut -> StoredItem.Shortcut(item.key.packageName, item.key.id, serial)
        }
    }

    /** Null if the item's profile no longer exists (or the stored component is malformed). */
    private fun fromStored(item: StoredItem): WorkspaceItem? = when (item) {
        is StoredItem.App -> {
            val component = ComponentName.unflattenFromString(item.component)
            val user = userManager.getUserForSerialNumber(item.userSerial)
            if (component != null && user != null) WorkspaceItem.App(AppKey(component, user)) else null
        }
        is StoredItem.Shortcut -> userManager.getUserForSerialNumber(item.userSerial)?.let { user ->
            WorkspaceItem.Shortcut(ShortcutKey(item.packageName, item.id, user))
        }
    }

    companion object {
        /** Each format version has its own key: "workspace_v1", "workspace_v2", ... */
        private fun workspaceKey(version: Int) = "workspace_v$version"
        private const val KEY_LEGACY_DOCK = "dock"

        @Volatile private var instance: LauncherPrefs? = null

        fun get(context: Context): LauncherPrefs =
            instance ?: synchronized(this) {
                instance ?: LauncherPrefs(context.applicationContext).also { instance = it }
            }
    }
}
