package art.calebstew.launcher.safemode

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.WorkspaceFormat
import org.json.JSONObject

/**
 * Safe mode's layout resets. They work on the stored layout text (`LauncherPrefs`' prefs
 * file and key) without loading it: decoding the layout is part of what may be crashing.
 *
 * Before changing it, the current text is copied to [KEY_BACKUP], so "Restore previous
 * layout" can put it back. Restoring swaps the two, so a restore can be undone too.
 * `LauncherPrefs.referencedWidgetIds` counts the widgets in the backup as in use, so the
 * start-up orphan sweep doesn't free their ids while they could still be restored.
 *
 * Only used from safe mode, where the home view model never starts, and "Try again" starts a
 * new process after it. Another screen of the process may have loaded the layout before
 * (the pin sheet, Settings): after each change it is told to load it again
 * ([LauncherPrefs.storedLayoutChanged]), so it can't write the old layout back.
 */
object SafeModeLayout {
    /** `LauncherPrefs`' prefs file and current layout key. */
    const val PREFS = "launcher"
    const val KEY_LAYOUT = "workspace_v${WorkspaceFormat.CURRENT}"

    /** The layout as it was before the last reset (or restore), in the same format. */
    const val KEY_BACKUP = "workspace_v${WorkspaceFormat.CURRENT}_backup"

    /** Remove every home page, keeping the dock. */
    fun resetHomePages(context: Context): Boolean = replace(context) { dockOnly(it) }

    /** Remove everything: home pages and dock. */
    fun resetAll(context: Context): Boolean = replace(context) { "" }

    fun hasBackup(context: Context): Boolean =
        runCatching { prefs(context).contains(KEY_BACKUP) }.getOrDefault(false)

    /** Put the backed-up layout back, keeping the current one as the new backup. */
    fun restore(context: Context): Boolean = runCatching {
        val prefs = prefs(context)
        val backup = prefs.getString(KEY_BACKUP, null) ?: return false
        val current = prefs.getString(KEY_LAYOUT, null).orEmpty()
        prefs.edit(commit = true) { putString(KEY_LAYOUT, backup).putString(KEY_BACKUP, current) }
        changed()
    }.isSuccess

    /**
     * The lines of stored layout [text] that are in the dock. A line that can't be read is
     * dropped: it could be what crashes.
     */
    fun dockOnly(text: String): String = text.lineSequence()
        .filter { line -> runCatching { JSONObject(line).optString("container") == Container.Dock.name }.getOrDefault(false) }
        .joinToString("\n")

    // The layout is written as an empty string, not removed: LauncherPrefs falls back to
    // older format keys when the current one is missing.
    private fun replace(context: Context, change: (String) -> String): Boolean = runCatching {
        val prefs = prefs(context)
        val current = prefs.getString(KEY_LAYOUT, null).orEmpty()
        val backup = prefs.getString(KEY_BACKUP, null)
        prefs.edit(commit = true) {
            if (!keepsBackup(current, backup)) putString(KEY_BACKUP, current)
            putString(KEY_LAYOUT, change(current))
        }
        changed()
    }.isSuccess

    /**
     * A layout this process loaded before is loaded again. The change is written already:
     * failing to load it (it shouldn't) doesn't make the reset fail; the next change through
     * [LauncherPrefs] checks again.
     */
    private fun changed() {
        runCatching { LauncherPrefs.storedLayoutChanged() }.onFailure { Log.w(TAG, "Can't load the changed layout", it) }
    }

    private const val TAG = "SafeModeLayout"

    /**
     * Whether a reset of [current] keeps the existing [backup] rather than replacing it:
     * when the backup already has every line of the current layout. That is the case for a
     * second reset in a row ("Reset home pages", then "Reset home layout"), which must not
     * replace the full layout in the backup with the dock-only one.
     */
    fun keepsBackup(current: String, backup: String?): Boolean {
        if (backup == null) return false
        val saved = backup.lineSequence().filter { it.isNotBlank() }.toHashSet()
        return current.lineSequence().filter { it.isNotBlank() }.all { it in saved }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
