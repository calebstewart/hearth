package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Small persisted settings: the home grid and dock layout, and the packages the user has
 * asked never to be suggested.
 */
class LauncherPrefs(context: Context, private val repo: AppRepository) {
    private val prefs = context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private val _workspace = MutableStateFlow(loadWorkspace())
    val workspace: StateFlow<Workspace<AppKey>> = _workspace.asStateFlow()

    private val _blocked = MutableStateFlow(prefs.getStringSet(KEY_BLOCKED, emptySet())!!.toSet())
    val blockedSuggestions: StateFlow<Set<String>> = _blocked.asStateFlow()

    /** Apply [change] to the layout; a null result (rejected drop) leaves it untouched. */
    @Synchronized
    fun updateWorkspace(change: (Workspace<AppKey>) -> Workspace<AppKey>?): Boolean {
        val next = change(_workspace.value) ?: return false
        if (next != _workspace.value) saveWorkspace(next)
        return true
    }

    /** Forget placements of apps that are no longer installed. */
    fun pruneUninstalled(isInstalled: (AppKey) -> Boolean) {
        updateWorkspace { ws -> ws.removeAll { !isInstalled(it) } }
    }

    fun blockSuggestion(packageName: String) {
        _blocked.value = _blocked.value + packageName
        prefs.edit { putStringSet(KEY_BLOCKED, _blocked.value) }
    }

    fun clearBlockedSuggestions() {
        _blocked.value = emptySet()
        prefs.edit { remove(KEY_BLOCKED) }
    }

    private fun saveWorkspace(ws: Workspace<AppKey>) {
        _workspace.value = ws
        persist(ws)
    }

    // Must not touch _workspace: also called from its initializer (migration).
    private fun persist(ws: Workspace<AppKey>) {
        val encoded = ws.items.joinToString("\n") { item ->
            listOf(item.pos.container.name, item.pos.x, item.pos.y, encodeKey(item.key)).joinToString("\t")
        }
        prefs.edit { putString(KEY_WORKSPACE, encoded) }
    }

    private fun loadWorkspace(): Workspace<AppKey> {
        val saved = prefs.getString(KEY_WORKSPACE, null)
        if (saved != null) {
            val items = saved.lineSequence().mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size != 4) return@mapNotNull null
                val container = runCatching { Container.valueOf(parts[0]) }.getOrNull() ?: return@mapNotNull null
                val x = parts[1].toIntOrNull() ?: return@mapNotNull null
                val y = parts[2].toIntOrNull() ?: return@mapNotNull null
                val key = decodeKey(parts[3]) ?: return@mapNotNull null
                PlacedItem(key, ItemPos(container, x, y))
            }.toList()
            return Workspace(items)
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
        const val KEY_WORKSPACE = "workspace_v1"
        const val KEY_LEGACY_DOCK = "dock"
        const val KEY_BLOCKED = "blocked_suggestions"
    }
}
