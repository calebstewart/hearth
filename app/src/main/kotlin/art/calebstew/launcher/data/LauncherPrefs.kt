package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The persisted home grid and dock layout. (User preferences live in [LauncherSettings].)
 */
class LauncherPrefs(context: Context, private val repo: AppRepository) {
    private val prefs = context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private val _workspace = MutableStateFlow(loadWorkspace())
    val workspace: StateFlow<Workspace<AppKey>> = _workspace.asStateFlow()

    /**
     * Apply [change] to the layout; a null result (rejected drop) leaves it untouched.
     * Empty home pages (other than page 0) are removed from the result.
     */
    @Synchronized
    fun updateWorkspace(change: (Workspace<AppKey>) -> Workspace<AppKey>?): Boolean {
        val next = change(_workspace.value)?.removeEmptyPages() ?: return false
        if (next != _workspace.value) saveWorkspace(next)
        return true
    }

    /** Forget placements of apps that are no longer installed. */
    fun pruneUninstalled(isInstalled: (AppKey) -> Boolean) {
        updateWorkspace { ws -> ws.removeAll { !isInstalled(it) } }
    }

    private fun saveWorkspace(ws: Workspace<AppKey>) {
        _workspace.value = ws
        persist(ws)
    }

    // Must not touch _workspace: also called from its initializer (migration).
    private fun persist(ws: Workspace<AppKey>) {
        prefs.edit { putString(workspaceKey(WorkspaceFormat.CURRENT), WorkspaceFormat.encode(ws, ::encodeKey)) }
    }

    /**
     * Load the newest stored layout. An older format is migrated: re-saved in the current
     * format, then the old entry is removed.
     */
    private fun loadWorkspace(): Workspace<AppKey> {
        for (version in WorkspaceFormat.CURRENT downTo 1) {
            val saved = prefs.getString(workspaceKey(version), null) ?: continue
            val ws = WorkspaceFormat.decode(saved, version, ::decodeKey).removeEmptyPages()
            if (version != WorkspaceFormat.CURRENT) {
                persist(ws)
                prefs.edit { remove(workspaceKey(version)) }
            }
            return ws
        }
        return migrateLegacyDock()
    }

    /** v0.0.1 stored the dock as an ordered list under "dock"; map it onto slots 0..n. */
    private fun migrateLegacyDock(): Workspace<AppKey> {
        val legacy = prefs.getString(KEY_LEGACY_DOCK, null) ?: return Workspace()
        val items = legacy.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull(::decodeKey)
            .mapIndexed { i, key -> PlacedItem(key, ItemPos(Container.Dock, i)) }
            .toList()
        val ws = Workspace(items)
        persist(ws)
        prefs.edit { remove(KEY_LEGACY_DOCK) }
        return ws
    }

    private fun encodeKey(key: AppKey) = "${key.component.flattenToString()}#${repo.userSerial(key.user)}"

    private fun decodeKey(s: String): AppKey? {
        val component = ComponentName.unflattenFromString(s.substringBeforeLast('#')) ?: return null
        val user = s.substringAfterLast('#').toLongOrNull()?.let(repo::userForSerial) ?: return null
        return AppKey(component, user)
    }

    private companion object {
        /** Each format version has its own key: "workspace_v1", "workspace_v2", ... */
        fun workspaceKey(version: Int) = "workspace_v$version"
        const val KEY_LEGACY_DOCK = "dock"
    }
}
