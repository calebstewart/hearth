package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Small persisted settings: which apps are pinned to the dock (in order) and which packages
 * the user has asked never to be suggested.
 */
class LauncherPrefs(context: Context, private val repo: AppRepository) {
    private val prefs = context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private val _dock = MutableStateFlow(loadDock())
    val dock: StateFlow<List<AppKey>> = _dock.asStateFlow()

    private val _blocked = MutableStateFlow(prefs.getStringSet(KEY_BLOCKED, emptySet())!!.toSet())
    val blockedSuggestions: StateFlow<Set<String>> = _blocked.asStateFlow()

    fun pin(key: AppKey, maxSize: Int) {
        val current = _dock.value
        if (key in current || current.size >= maxSize) return
        saveDock(current + key)
    }

    fun unpin(key: AppKey) = saveDock(_dock.value - key)

    fun blockSuggestion(packageName: String) {
        _blocked.value = _blocked.value + packageName
        prefs.edit { putStringSet(KEY_BLOCKED, _blocked.value) }
    }

    fun clearBlockedSuggestions() {
        _blocked.value = emptySet()
        prefs.edit { remove(KEY_BLOCKED) }
    }

    private fun saveDock(keys: List<AppKey>) {
        _dock.value = keys
        val encoded = keys.joinToString("\n") { "${it.component.flattenToString()}#${repo.userSerial(it.user)}" }
        prefs.edit { putString(KEY_DOCK, encoded) }
    }

    private fun loadDock(): List<AppKey> =
        prefs.getString(KEY_DOCK, null).orEmpty()
            .lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val component = ComponentName.unflattenFromString(line.substringBeforeLast('#'))
                val user = line.substringAfterLast('#').toLongOrNull()?.let(repo::userForSerial)
                if (component != null && user != null) AppKey(component, user) else null
            }
            .toList()

    private companion object {
        const val KEY_DOCK = "dock"
        const val KEY_BLOCKED = "blocked_suggestions"
    }
}
