package art.calebstew.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit
import art.calebstew.launcher.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.reflect.KClass

/** Home grid presets offered in settings (columns x rows); the dock has one slot per column. */
enum class GridPreset(val columns: Int, val rows: Int) {
    G4x4(4, 4),
    G4x5(4, 5),
    G5x5(5, 5),
    G5x6(5, 6),
    ;

    val size: GridSize get() = GridSize(homeColumns = columns, homeRows = rows, dockSlots = columns)
}

/**
 * Icon sizes offered in settings (#125), in dp: what icons on home, in the dock, the drawer
 * and folders are drawn at where they fit. Smaller cells still shrink them (`fitIcon`).
 */
enum class IconSizePreset(val dp: Int, @StringRes val label: Int) {
    Small(48, R.string.icon_size_small),
    Medium(56, R.string.icon_size_medium),
    Large(64, R.string.icon_size_large),
    ExtraLarge(72, R.string.icon_size_extra_large),
}

/**
 * User preferences, backed by SharedPreferences.
 *
 * Every instance listens for changes, so the home screen picks up edits made in the
 * settings activity straight away (same process, separate instances).
 */
class LauncherSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _grid = MutableStateFlow(readGrid())
    val grid: StateFlow<GridPreset> = _grid.asStateFlow()

    private val _dockSuggestions = MutableStateFlow(prefs.getBoolean(KEY_DOCK_SUGGESTIONS, true))
    val dockSuggestions: StateFlow<Boolean> = _dockSuggestions.asStateFlow()

    private val _drawerSuggestions = MutableStateFlow(prefs.getBoolean(KEY_DRAWER_SUGGESTIONS, true))
    val drawerSuggestions: StateFlow<Boolean> = _drawerSuggestions.asStateFlow()

    private val _swipeDownForNotifications = MutableStateFlow(prefs.getBoolean(KEY_SWIPE_DOWN, true))
    val swipeDownForNotifications: StateFlow<Boolean> = _swipeDownForNotifications.asStateFlow()

    private val _themedIcons = MutableStateFlow(prefs.getBoolean(KEY_THEMED_ICONS, false))
    val themedIcons: StateFlow<Boolean> = _themedIcons.asStateFlow()

    private val _homeLabels = MutableStateFlow(prefs.getBoolean(KEY_HOME_LABELS, true))

    /** Home grid icons show their app names ("App names on home screen"). The drawer and folders always do. */
    val homeLabels: StateFlow<Boolean> = _homeLabels.asStateFlow()

    private val _iconShape = MutableStateFlow(readIconShape())
    val iconShape: StateFlow<IconShape> = _iconShape.asStateFlow()

    private val _iconSize = MutableStateFlow(readIconSize())

    /** How big icons are drawn, where they fit. */
    val iconSize: StateFlow<IconSizePreset> = _iconSize.asStateFlow()

    private val _addNewApps = MutableStateFlow(prefs.getBoolean(KEY_ADD_NEW_APPS, true))

    /**
     * Newly installed apps (personal and work, never private space) get an icon on home.
     * On by default, as on Pixel.
     */
    val addNewApps: StateFlow<Boolean> = _addNewApps.asStateFlow()

    private val _allowRotation = MutableStateFlow(prefs.getBoolean(KEY_ALLOW_ROTATION, false))

    /** Home follows the device's rotation. Off, it stays in portrait, as Pixel on phones. */
    val allowRotation: StateFlow<Boolean> = _allowRotation.asStateFlow()

    private val _webSuggestions = MutableStateFlow(prefs.getBoolean(KEY_WEB_SUGGESTIONS, false))

    /** Drawer search shows Google's query suggestions. Off by default: queries are sent to Google. */
    val webSuggestions: StateFlow<Boolean> = _webSuggestions.asStateFlow()

    private val _contactsSearch = MutableStateFlow(prefs.getBoolean(KEY_CONTACTS_SEARCH, false))

    /**
     * Drawer search shows matching contacts. Off by default; it is only turned on once
     * READ_CONTACTS is granted, and contacts are only read while that is still granted.
     */
    val contactsSearch: StateFlow<Boolean> = _contactsSearch.asStateFlow()

    /**
     * Whether contacts access was ever requested. shouldShowRequestPermissionRationale is false
     * both before the first request and after a permanent denial; this tells the two apart.
     */
    var contactsPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_CONTACTS_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_CONTACTS_ASKED, value) }

    private val _blockedSuggestions = MutableStateFlow(readBlocked())

    /** Packages the user asked never to be suggested. */
    val blockedSuggestions: StateFlow<Set<String>> = _blockedSuggestions.asStateFlow()

    private val _hiddenApps = MutableStateFlow(readHidden())

    /**
     * Apps hidden from the drawer (#120), as [HiddenApp.key]s: package and profile serial.
     * Entries of profiles that don't resolve right now are kept.
     */
    val hiddenApps: StateFlow<Set<String>> = _hiddenApps.asStateFlow()

    private val _showHiddenInSearch = MutableStateFlow(prefs.getBoolean(KEY_HIDDEN_IN_SEARCH, true))

    /**
     * Drawer search still finds apps hidden from the drawer. On by default: hiding declutters
     * the list rather than keeping an app secret (private space does that), and an app that
     * vanished from search too would look uninstalled.
     */
    val showHiddenInSearch: StateFlow<Boolean> = _showHiddenInSearch.asStateFlow()

    private val _pillButton = MutableStateFlow(PillButton.of(prefs.getString(KEY_PILL_BUTTON, null)))

    /** What the search pill's end button does (#126). */
    val pillButton: StateFlow<PillButton> = _pillButton.asStateFlow()

    private val _pillApp = MutableStateFlow(prefs.getString(KEY_PILL_APP, null))

    /**
     * The app [PillButton.App] opens, as a [PillApp.key] (null: none picked yet). Kept when it
     * isn't installed or its profile is off: the button then just doesn't show.
     */
    val pillApp: StateFlow<String?> = _pillApp.asStateFlow()
    private val _keyboardOnSwipe = MutableStateFlow(prefs.getBoolean(KEY_KEYBOARD_ON_SWIPE, true))

    /**
     * Swiping the drawer open also focuses search and shows the keyboard, once it has settled
     * open (#123). On by default, as Hearth always did; tapping the search pill always does.
     */
    val keyboardOnSwipe: StateFlow<Boolean> = _keyboardOnSwipe.asStateFlow()

    // Held in a field: SharedPreferences only keeps weak references to listeners.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            KEY_GRID -> _grid.value = readGrid()
            KEY_DOCK_SUGGESTIONS -> _dockSuggestions.value = prefs.getBoolean(key, true)
            KEY_DRAWER_SUGGESTIONS -> _drawerSuggestions.value = prefs.getBoolean(key, true)
            KEY_SWIPE_DOWN -> _swipeDownForNotifications.value = prefs.getBoolean(key, true)
            KEY_BLOCKED -> _blockedSuggestions.value = readBlocked()
            KEY_THEMED_ICONS -> _themedIcons.value = prefs.getBoolean(key, false)
            KEY_ICON_SHAPE -> _iconShape.value = readIconShape()
            KEY_HOME_LABELS -> _homeLabels.value = prefs.getBoolean(key, true)
            KEY_ICON_SIZE -> _iconSize.value = readIconSize()
            KEY_ALLOW_ROTATION -> _allowRotation.value = prefs.getBoolean(key, false)
            KEY_ADD_NEW_APPS -> _addNewApps.value = prefs.getBoolean(key, true)
            KEY_WEB_SUGGESTIONS -> _webSuggestions.value = prefs.getBoolean(key, false)
            KEY_CONTACTS_SEARCH -> _contactsSearch.value = prefs.getBoolean(key, false)
            KEY_HIDDEN_APPS -> _hiddenApps.value = readHidden()
            KEY_HIDDEN_IN_SEARCH -> _showHiddenInSearch.value = prefs.getBoolean(key, true)
            KEY_PILL_BUTTON -> _pillButton.value = PillButton.of(prefs.getString(key, null))
            KEY_PILL_APP -> _pillApp.value = prefs.getString(key, null)
            KEY_KEYBOARD_ON_SWIPE -> _keyboardOnSwipe.value = prefs.getBoolean(key, true)
        }
    }

    init {
        migrateBlockedSuggestions(context)
        _blockedSuggestions.value = readBlocked()
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun setGrid(preset: GridPreset) = prefs.edit { putString(KEY_GRID, preset.name) }
    fun setDockSuggestions(on: Boolean) = prefs.edit { putBoolean(KEY_DOCK_SUGGESTIONS, on) }
    fun setDrawerSuggestions(on: Boolean) = prefs.edit { putBoolean(KEY_DRAWER_SUGGESTIONS, on) }
    fun setSwipeDownForNotifications(on: Boolean) = prefs.edit { putBoolean(KEY_SWIPE_DOWN, on) }
    fun setThemedIcons(on: Boolean) = prefs.edit { putBoolean(KEY_THEMED_ICONS, on) }
    fun setIconShape(shape: IconShape) = prefs.edit { putString(KEY_ICON_SHAPE, shape.name) }
    fun setIconSize(size: IconSizePreset) = prefs.edit { putString(KEY_ICON_SIZE, size.name) }
    fun setHomeLabels(on: Boolean) = prefs.edit { putBoolean(KEY_HOME_LABELS, on) }
    fun setAllowRotation(on: Boolean) = prefs.edit { putBoolean(KEY_ALLOW_ROTATION, on) }
    fun setAddNewApps(on: Boolean) = prefs.edit { putBoolean(KEY_ADD_NEW_APPS, on) }
    fun setWebSuggestions(on: Boolean) = prefs.edit { putBoolean(KEY_WEB_SUGGESTIONS, on) }
    fun setContactsSearch(on: Boolean) = prefs.edit { putBoolean(KEY_CONTACTS_SEARCH, on) }

    fun setShowHiddenInSearch(on: Boolean) = prefs.edit { putBoolean(KEY_HIDDEN_IN_SEARCH, on) }
    fun setKeyboardOnSwipe(on: Boolean) = prefs.edit { putBoolean(KEY_KEYBOARD_ON_SWIPE, on) }

    /** What the pill's button does. The picked app stays stored, for choosing *App* again. */
    fun setPillButton(choice: PillButton) = prefs.edit { putString(KEY_PILL_BUTTON, choice.key) }

    /** The pill's button opens [app]. */
    fun setPillApp(app: PillApp) = prefs.edit {
        putString(KEY_PILL_APP, app.key)
        putString(KEY_PILL_BUTTON, PillButton.App.key)
    }

    fun hideApp(app: HiddenApp) = setHidden(readHidden() + app.key)
    fun unhideApp(app: HiddenApp) = setHidden(readHidden() - app.key)
    fun unhideAllApps() = setHidden(emptySet())

    // As setBlocked: this instance first, so the app leaves the drawer on the same frame.
    private fun setHidden(keys: Set<String>) {
        _hiddenApps.value = keys
        prefs.edit { putStringSet(KEY_HIDDEN_APPS, keys) }
    }

    // Copy: the returned set must not be modified or kept across edits.
    private fun readHidden(): Set<String> = prefs.getStringSet(KEY_HIDDEN_APPS, emptySet())!!.toSet()

    fun blockSuggestion(packageName: String) = setBlocked(readBlocked() + packageName)
    fun unblockSuggestion(packageName: String) = setBlocked(readBlocked() - packageName)
    fun clearBlockedSuggestions() = setBlocked(emptySet())

    // Update this instance immediately rather than waiting on the change listener, so the
    // hidden app drops out of the dock and drawer on the same frame. Other instances (the
    // settings screen) still hear about it through the listener.
    private fun setBlocked(packages: Set<String>) {
        _blockedSuggestions.value = packages
        prefs.edit { putStringSet(KEY_BLOCKED, packages) }
    }

    // Copy: the returned set must not be modified or kept across edits.
    private fun readBlocked(): Set<String> = prefs.getStringSet(KEY_BLOCKED, emptySet())!!.toSet()

    /** v0.0.2 and earlier kept the blocklist in the layout prefs file. */
    private fun migrateBlockedSuggestions(context: Context) {
        val old = context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        val legacy = old.getStringSet(KEY_BLOCKED, null) ?: return
        if (!prefs.contains(KEY_BLOCKED)) prefs.edit { putStringSet(KEY_BLOCKED, legacy.toSet()) }
        old.edit { remove(KEY_BLOCKED) }
    }

    private fun readIconShape(): IconShape =
        prefs.getString(KEY_ICON_SHAPE, null)?.let { name -> IconShape.entries.firstOrNull { it.name == name } }
            ?: IconShape.System

    private fun readIconSize(): IconSizePreset =
        prefs.getString(KEY_ICON_SIZE, null)?.let { name -> IconSizePreset.entries.firstOrNull { it.name == name } }
            ?: IconSizePreset.Medium

    private fun readGrid(): GridPreset =
        prefs.getString(KEY_GRID, null)?.let { name -> GridPreset.entries.firstOrNull { it.name == name } }
            ?: GridPreset.G5x5

    companion object {
        /**
         * Forget what was true of the device these settings came from (a restore) rather
         * than a choice of the user's: whether contacts access was asked for.
         */
        fun forgetDeviceState(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) { DEVICE_KEYS.forEach(::remove) }

        /**
         * Map the stored hidden apps' profile serials ([HiddenApp.adopt]): they were written by
         * an install whose main profile had serial [from] (null: unknown), and this one's is [to].
         */
        fun adoptHiddenApps(context: Context, from: Long?, to: Long) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val stored = prefs.getStringSet(KEY_HIDDEN_APPS, null) ?: return
            prefs.edit(commit = true) { putStringSet(KEY_HIDDEN_APPS, HiddenApp.adopt(stored.toSet(), from, to)) }
        }

        /**
         * Map the stored pill app's profile serial ([PillApp.adopt]), as [adoptHiddenApps];
         * forgotten if it can't be any profile here.
         */
        fun adoptPillApp(context: Context, from: Long?, to: Long) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val stored = prefs.getString(KEY_PILL_APP, null) ?: return
            val adopted = PillApp.adopt(stored, from, to)
            prefs.edit(commit = true) { if (adopted != null) putString(KEY_PILL_APP, adopted) else remove(KEY_PILL_APP) }
        }

        /** The prefs file: backed up (`Backup`). */
        const val PREFS = "settings"

        /** Keys that describe this device rather than the user's settings: not exported or imported. */
        val DEVICE_KEYS: Set<String> get() = setOf(KEY_CONTACTS_ASKED)

        /**
         * The user's settings, with the type each is stored as: what an exported file holds,
         * and all an import may write (a value of another type would throw when read).
         */
        val USER_KEYS: Map<String, KClass<*>>
            get() = mapOf(
                KEY_GRID to String::class,
                KEY_DOCK_SUGGESTIONS to Boolean::class,
                KEY_DRAWER_SUGGESTIONS to Boolean::class,
                KEY_SWIPE_DOWN to Boolean::class,
                KEY_BLOCKED to Set::class,
                KEY_THEMED_ICONS to Boolean::class,
                KEY_ICON_SHAPE to String::class,
                KEY_HOME_LABELS to Boolean::class,
                KEY_ICON_SIZE to String::class,
                KEY_ALLOW_ROTATION to Boolean::class,
                KEY_ADD_NEW_APPS to Boolean::class,
                KEY_WEB_SUGGESTIONS to Boolean::class,
                KEY_CONTACTS_SEARCH to Boolean::class,
                KEY_HIDDEN_APPS to Set::class,
                KEY_HIDDEN_IN_SEARCH to Boolean::class,
                KEY_PILL_BUTTON to String::class,
                KEY_PILL_APP to String::class,
                KEY_KEYBOARD_ON_SWIPE to Boolean::class,
            )

        /**
         * Apps hidden from the drawer ([hiddenApps]). Stored by profile serial, so an import
         * or a restore maps them for this device ([HiddenApp.adopt]).
         */
        const val KEY_HIDDEN_APPS = "hidden_apps"
        private const val KEY_HIDDEN_IN_SEARCH = "hidden_apps_in_search"
        private const val KEY_PILL_BUTTON = "pill_button"

        /**
         * The search pill's app ([pillApp]). Stored by profile serial, so an import or a
         * restore maps it for this device ([PillApp.adopt]).
         */
        const val KEY_PILL_APP = "pill_app"
        private const val KEY_KEYBOARD_ON_SWIPE = "drawer_keyboard_on_swipe"
        private const val KEY_GRID = "grid"
        private const val KEY_DOCK_SUGGESTIONS = "dock_suggestions"
        private const val KEY_DRAWER_SUGGESTIONS = "drawer_suggestions"
        private const val KEY_SWIPE_DOWN = "swipe_down_notifications"
        private const val KEY_BLOCKED = "blocked_suggestions"
        private const val KEY_THEMED_ICONS = "themed_icons"
        private const val KEY_ICON_SHAPE = "icon_shape"
        private const val KEY_HOME_LABELS = "home_labels"
        private const val KEY_ICON_SIZE = "icon_size"
        private const val KEY_ALLOW_ROTATION = "allow_rotation"
        private const val KEY_ADD_NEW_APPS = "add_new_apps"
        private const val KEY_WEB_SUGGESTIONS = "web_suggestions"
        private const val KEY_CONTACTS_SEARCH = "contacts_search"
        private const val KEY_CONTACTS_ASKED = "contacts_permission_asked"
    }
}
