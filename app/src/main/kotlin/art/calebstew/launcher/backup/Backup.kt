package art.calebstew.launcher.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.content.Context
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserManager
import android.util.Log
import androidx.core.content.edit
import art.calebstew.launcher.data.HiddenApp
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.PillApp
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.WorkspaceFormat
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.widgets.Widgets
import java.util.UUID
import kotlin.reflect.KClass

/**
 * Android Backup (Auto Backup, and device-to-device transfer): what is backed up is set in
 * `res/xml/data_extraction_rules.xml`, and only those prefs files are:
 *  - `launcher`: the home layout ([LauncherPrefs]);
 *  - `settings`: Home settings ([LauncherSettings]);
 *  - `glance`: At a Glance settings ([GlanceSettings]), including the weather location.
 *
 * Nothing else is: the widget host's state (in-flight adds, measured cells), safe mode's
 * crash record, the launch history suggestions learn from (it stays on the device), this
 * install's id ([InstallId]) and caches.
 *
 * A restored layout is from another install, so [LauncherPrefs] takes it in when it next
 * loads ([art.calebstew.launcher.data.LayoutRestore]): it maps the main profile's serial
 * number and turns widgets into *Re-add widget* placeholders. A layout records the install
 * that wrote it; one from a build that didn't is marked by [onRestoreFinished].
 */
object Backup {
    /** [LauncherPrefs.KEY_ORIGIN] of a layout put there by a restore: no install's id. */
    const val RESTORED = "restored"

    /**
     * A restore has just written the backed-up files. Runs in the backup agent, without the
     * rest of the app started. Marks the layout as another install's, and forgets what
     * belonged to the old device rather than to the user's settings (cached weather, which
     * permissions were asked for).
     */
    fun onRestoreFinished(context: Context) {
        val launcher = context.getSharedPreferences(LauncherPrefs.PREFS, Context.MODE_PRIVATE)
        launcher.edit(commit = true) { putString(LauncherPrefs.KEY_ORIGIN, RESTORED) }
        // Apps hidden from the drawer are stored by profile serial, as the layout is: mapped
        // from the old device's main profile (recorded with the layout) to this one's.
        runCatching {
            val from = if (launcher.contains(LauncherPrefs.KEY_MAIN_SERIAL)) launcher.getLong(LauncherPrefs.KEY_MAIN_SERIAL, 0L) else null
            LauncherSettings.adoptHiddenApps(context, from, mainSerial(context))
        }.onFailure { Log.w(TAG, "Can't map hidden apps after a restore", it) }
        // So is the search pill's app.
        runCatching {
            val from = if (launcher.contains(LauncherPrefs.KEY_MAIN_SERIAL)) launcher.getLong(LauncherPrefs.KEY_MAIN_SERIAL, 0L) else null
            LauncherSettings.adoptPillApp(context, from, mainSerial(context))
        }.onFailure { Log.w(TAG, "Can't map the search pill's app after a restore", it) }
        LauncherSettings.forgetDeviceState(context)
        GlanceSettings.forgetDeviceState(context)
    }

    /**
     * Settings files that go in an exported file, with the keys that do and the type each is
     * stored as ([LauncherSettings.USER_KEYS], ...). Nothing else is read from a file.
     */
    private val exportedPrefs: Map<String, Map<String, KClass<*>>>
        get() = mapOf(LauncherSettings.PREFS to LauncherSettings.USER_KEYS, GlanceSettings.PREFS to GlanceSettings.USER_KEYS)

    /** The home layout and settings, as a file for Settings > *Export* ([LayoutFile]). */
    fun export(context: Context): String {
        val (layout, mainUser) = LauncherPrefs.get(context).exportLayout()
        val prefs = exportedPrefs.mapValues { (file, keys) ->
            context.getSharedPreferences(file, Context.MODE_PRIVATE).all
                .mapNotNull { (key, value) -> value?.takeIf { keys[key]?.isInstance(it) == true }?.let { key to it } }
                .toMap()
        }
        return LayoutFile.encode(LayoutFile.Contents(layout, mainUser, prefs, install = InstallId.get(context)))
    }

    /**
     * Whether [widget], in a file this install exported, is still the widget whose id it
     * has: bound here, to the same provider in the same profile. Widget ids are never
     * reused for another widget, but one removed since the export isn't bound any more.
     */
    private fun isStillBound(context: Context, widget: StoredItem.Widget): Boolean = runCatching {
        val info = Widgets.get(context).info(widget.appWidgetId) ?: return false
        val serial = context.getSystemService(UserManager::class.java).getSerialNumberForUser(info.profile)
        info.provider?.flattenToString() == widget.provider && serial == widget.userSerial
    }.getOrDefault(false)

    /**
     * Replace the home layout and settings with those of an exported file. False if [text]
     * isn't one (nothing changes then). The layout is taken in as one from another install
     * (`LauncherPrefs.replaceWithForeign`): widgets come back as *Re-add widget* placeholders,
     * unless this install exported the file and the widget is still bound here: then it
     * stays as it is (importing your own export doesn't take every widget off home).
     * Settings take effect straight away (every settings instance listens for changes).
     */
    fun import(context: Context, text: String): Boolean {
        val contents = LayoutFile.decode(text) ?: return false
        val layout = runCatching { WorkspaceFormat.decode(contents.layout, WorkspaceFormat.CURRENT) }.getOrNull() ?: return false
        val ownExport = contents.install != null && contents.install == InstallId.get(context)
        LauncherPrefs.get(context).replaceWithForeign(layout, contents.mainUser) { widget -> ownExport && isStillBound(context, widget) }
        exportedPrefs.forEach { (file, keys) ->
            val values = contents.prefs[file] ?: return@forEach
            val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
            prefs.edit {
                // Key by key rather than clear(), so listeners hear about each change. Only
                // known keys, each only with a value of its type: settings read with another
                // type would throw, on every start of home.
                keys.forEach { (key, type) ->
                    val value = values[key]
                    when {
                        value == null -> remove(key)
                        // Stored by profile serial: mapped as the layout's are.
                        file == LauncherSettings.PREFS && key == LauncherSettings.KEY_HIDDEN_APPS && value is Set<*> ->
                            put(key, HiddenApp.adopt(value.filterIsInstance<String>().toSet(), contents.mainUser, mainSerial(context)))
                        // So is the pill's app: forgotten if it can't be any profile here.
                        file == LauncherSettings.PREFS && key == LauncherSettings.KEY_PILL_APP -> {
                            val adopted = (value as? String)?.let { PillApp.adopt(it, contents.mainUser, mainSerial(context)) }
                            if (adopted != null) put(key, adopted) else remove(key)
                        }
                        type.isInstance(value) -> put(key, value)
                    }
                }
                // A weather reading is for the old location.
                if (file == GlanceSettings.PREFS) GlanceSettings.CACHE_KEYS.forEach(::remove)
            }
        }
        return true
    }

    /** This install's main profile (the one Hearth runs in), as a serial number. */
    private fun mainSerial(context: Context): Long =
        context.getSystemService(UserManager::class.java).getSerialNumberForUser(Process.myUserHandle())

    private const val TAG = "Backup"

    private fun SharedPreferences.Editor.put(key: String, value: Any) {
        when (value) {
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is String -> putString(key, value)
            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }
}

/**
 * Identifies this install of Hearth: a random id made on first use, kept in a prefs file
 * that isn't backed up, so a restored copy of the layout (another phone, or this one after
 * a reinstall) can be told from the layout this install wrote.
 */
object InstallId {
    private const val PREFS = "install"
    private const val KEY_ID = "id"

    @Volatile private var cached: String? = null

    fun get(context: Context): String = cached ?: synchronized(this) {
        cached ?: run {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString(KEY_ID, null) ?: UUID.randomUUID().toString().also { id ->
                prefs.edit(commit = true) { putString(KEY_ID, id) }
            }
        }.also { cached = it }
    }
}

/**
 * Hearth's backup agent. Backup and restore are Android's Auto Backup (`fullBackupOnly`, with
 * `data_extraction_rules.xml`); the agent is only here for [onRestoreFinished].
 */
class HearthBackupAgent : BackupAgent() {
    // Key/value backup isn't used: fullBackupOnly.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit

    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit

    override fun onRestoreFinished() {
        super.onRestoreFinished()
        // Never fail the restore over this: an unmarked layout from a build that records its
        // install is still told apart by that; only widgets of an older build's would stay.
        runCatching { Backup.onRestoreFinished(this) }.onFailure { Log.w(TAG, "after restore", it) }
    }

    private companion object {
        const val TAG = "HearthBackupAgent"
    }
}
