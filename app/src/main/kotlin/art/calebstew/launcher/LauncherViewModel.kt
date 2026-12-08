package art.calebstew.launcher

import android.app.Application
import android.os.SystemClock
import android.os.UserHandle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.AppsState
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.IconCache
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.PinnedShortcut
import art.calebstew.launcher.data.PinnedShortcuts
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.unpinAfterChange
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.mayPlaceOnHome
import art.calebstew.launcher.data.mayRecordLaunch
import art.calebstew.launcher.notifications.NotificationDot
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.notifications.PackageUser
import art.calebstew.launcher.predict.Predictor
import art.calebstew.launcher.predict.UsageHistory
import art.calebstew.launcher.system.SystemActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    val repo = AppRepository(app, viewModelScope)
    val prefs = LauncherPrefs.get(app)
    private val pinned = PinnedShortcuts(app, viewModelScope)
    val settings = LauncherSettings(app)
    val icons = IconCache(app)
    val actions = SystemActions(app)
    private val history = UsageHistory(app)
    private val predictor = Predictor()

    /** Apps with their profiles' states, published together. Drives the drawer. */
    val appsState: StateFlow<AppsState> = repo.state

    /** Notification dots per package and profile (empty without notification access). */
    val notificationDots: StateFlow<Map<PackageUser, NotificationDot>> = NotificationDotsService.dots

    /** Home grid and dock size; the drawer uses the same column count. */
    val grid: StateFlow<GridSize> = settings.grid
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, settings.grid.value.size)

    /** Package names ranked best-first by the predictor. */
    private val ranking = MutableStateFlow<List<String>>(emptyList())

    private val _hasUsageAccess = MutableStateFlow(history.hasUsageAccess())
    val hasUsageAccess: StateFlow<Boolean> = _hasUsageAccess.asStateFlow()

    /**
     * Ranked suggestions as app entries. Main profile only (see [AppEntry.isSuggestible]): never work or
     * private space apps.
     */
    val suggestions: StateFlow<List<AppEntry>> =
        combine(repo.apps, ranking, settings.blockedSuggestions) { apps, ranked, blocked ->
            val byPackage = apps.filter { it.isSuggestible }.associateBy { it.packageName }
            ranked.asSequence().filterNot { it in blocked }.mapNotNull(byPackage::get).toList()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Every placed item (home and dock) that can be shown: apps currently installed and
     * available, and pinned shortcuts whose state is known. A stale entry for a private space
     * app or shortcut never resolves ([placeable], [mayPlace]).
     */
    private val placedTiles: StateFlow<List<PlacedTile>> =
        combine(repo.apps, prefs.workspace, pinned.shortcuts) { apps, ws, shortcuts ->
            val byKey = placeable(apps)
            ws.items.mapNotNull { placed ->
                val tile = when (val item = placed.key) {
                    is WorkspaceItem.App -> byKey[item.key]?.let(Tile::App)
                    is WorkspaceItem.Shortcut ->
                        shortcuts[item.key]?.takeIf { mayPlace(item.user) }?.let(Tile::Shortcut)
                }
                tile?.let { PlacedTile(it, placed.pos) }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Items on the home pages. */
    val homeItems: StateFlow<List<PlacedTile>> = placedTiles
        .map { tiles -> tiles.filter { it.pos.container == Container.Home } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Number of home pages (at least one). */
    val homePageCount: StateFlow<Int> = prefs.workspace
        .map { it.pageCount }
        .stateIn(viewModelScope, SharingStarted.Eagerly, prefs.workspace.value.pageCount)

    /**
     * One entry per dock slot. Pinned items keep their slot; empty slots are filled, left to
     * right, with suggestions not already pinned in the dock (like Pixel).
     */
    val dock: StateFlow<List<DockSlot>> =
        combine(placedTiles, prefs.workspace, suggestions, grid, settings.dockSuggestions) { tiles, ws, suggested, size, suggest ->
            val shown = tiles.filter { it.pos.container == Container.Dock }.associate { it.pos to it.tile }
            val pinned = ws.inContainer(Container.Dock).associateBy { it.pos }
            val pinnedApps = pinned.values.mapNotNullTo(HashSet()) { (it.key as? WorkspaceItem.App)?.packageName }
            val fill = (if (suggest) suggested else emptyList())
                .filterNot { it.packageName in pinnedApps }
                .iterator()
            size.positions(Container.Dock).map { pos ->
                when {
                    // A pinned item that isn't currently available (e.g. paused work profile)
                    // keeps its slot reserved instead of being replaced by a suggestion.
                    pos in pinned -> DockSlot(pos, shown[pos], pinned = true)
                    fill.hasNext() -> DockSlot(pos, Tile.App(fill.next()), pinned = false)
                    else -> DockSlot(pos, null, pinned = false)
                }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var lastRefresh = 0L

    init {
        repo.start()
        viewModelScope.launch {
            repo.apps.collect { apps ->
                refreshSuggestions(force = true)
                // Also covers uninstalls that happened while the launcher wasn't running.
                if (apps.isNotEmpty()) launch(Dispatchers.IO) { prefs.pruneUninstalled(repo::isInstalled) }
                // Profiles unpaused or apps updated: shortcut states may have changed too.
                pinned.refreshAll()
            }
        }
        // Fit the layout whenever the grid size changes (including at start-up).
        viewModelScope.launch { grid.collect { size -> prefs.updateWorkspace { it.fitTo(size) } } }

        pinned.onGone = { gone ->
            prefs.updateWorkspace { ws -> ws.removeAll { it is WorkspaceItem.Shortcut && it.key in gone } }
        }
        pinned.start()
        viewModelScope.launch {
            var before: List<ShortcutKey>? = null
            prefs.workspace.collect { ws ->
                val after = ws.items.mapNotNull { (it.key as? WorkspaceItem.Shortcut)?.key }
                pinned.setPlaced(after.toSet())
                // Shortcuts taken off the workspace (by the user, or a smaller grid) are
                // unpinned, so the app knows they're no longer on the home screen.
                before?.let { old ->
                    unpinAfterChange(old, after, { PackageUser(it.packageName, it.user) }, { it.id })
                        .forEach { (owner, remaining) -> pinned.keepPinned(owner, remaining) }
                }
                before = after
            }
        }
    }

    /** Called whenever home becomes visible. Cheap enough to run each time, but throttled. */
    fun onHomeVisible() {
        _hasUsageAccess.value = history.hasUsageAccess()
        refreshSuggestions(force = false)
        repo.refreshProfiles()
    }

    fun launch(app: AppEntry, view: android.view.View, bounds: android.graphics.Rect?) {
        if (mayRecordLaunch(app.profile)) history.recordLaunch(app.packageName)
        actions.launch(app, view, bounds)
    }

    /**
     * Launch a pinned shortcut. A disabled one doesn't launch.
     *
     * @return null if it launched, otherwise a message to show (the app's reason if it gave one).
     */
    fun launch(shortcut: PinnedShortcut, view: android.view.View, bounds: android.graphics.Rect?): String? {
        if (!shortcut.enabled) return shortcut.disabledMessage ?: SHORTCUT_UNAVAILABLE
        if (!actions.launchPinned(shortcut.info, view, bounds)) return SHORTCUT_UNAVAILABLE
        val kind = repo.state.value.profileOf(shortcut.key.user)?.kind ?: ProfileKind.Personal
        if (mayRecordLaunch(kind)) history.recordLaunch(shortcut.key.packageName)
        return null
    }

    /**
     * Drop [item] (dragged from [from], or new if null) at [to].
     *
     * @return [to] with its page renumbered for any empty page the move removed (the page
     *   to show afterwards), or null if the drop was rejected.
     */
    fun drop(item: WorkspaceItem, from: ItemPos?, to: ItemPos): ItemPos? {
        if (!mayPlace(item.user)) return null
        var landed = to
        val ok = prefs.updateWorkspace { ws ->
            ws.drop(item, from, to, grid.value)?.also { landed = to.copy(page = it.pageAfterRemovingEmpty(to.page)) }
        }
        return if (ok) landed else null
    }

    /** Take the item at [pos] off the workspace (a shortcut is also unpinned). */
    fun remove(pos: ItemPos) = prefs.updateWorkspace { it.remove(pos) }
    fun addToHome(key: AppKey) =
        mayPlace(key.user) && prefs.updateWorkspace { it.add(WorkspaceItem.App(key), Container.Home, grid.value) }
    fun pinToDock(key: AppKey) =
        mayPlace(key.user) && prefs.updateWorkspace { it.add(WorkspaceItem.App(key), Container.Dock, grid.value) }
    fun isInDock(key: AppKey): Boolean =
        prefs.workspace.value.inContainer(Container.Dock).any { it.key == WorkspaceItem.App(key) }

    /** The drawer is starting to open: make sure its suggestion row is current. */
    fun onDrawerOpening() = refreshSuggestions(force = false)

    /**
     * Pause or unpause every work profile. Returns false if the system refused, which
     * happens when Hearth isn't the default home app.
     */
    fun setWorkPaused(paused: Boolean): Boolean =
        repo.state.value.profiles
            .filter { it.kind == ProfileKind.Work }
            .map { repo.setPaused(it.user, paused) }
            .all { it }

    /**
     * Lock ([locked] = true) or unlock private space. Unlocking shows the system's credential
     * prompt. Returns false if the system refused (Hearth isn't the default home app).
     */
    fun setPrivateLocked(locked: Boolean): Boolean =
        repo.state.value.profiles
            .filter { it.kind == ProfileKind.Private }
            .map { repo.setPaused(it.user, locked) }
            .all { it }

    /** [apps] that may be shown on the home grid or dock, by key ([mayPlaceOnHome]). */
    private fun placeable(apps: List<AppEntry>): Map<AppKey, AppEntry> =
        apps.filter { mayPlaceOnHome(it.profile) }.associateBy { it.key }

    /** Whether an item of [user] may go on the home grid or dock: not private space ([mayPlaceOnHome]). */
    private fun mayPlace(user: UserHandle): Boolean =
        mayPlaceOnHome(repo.state.value.profileOf(user)?.kind ?: ProfileKind.Personal)

    /** Hide [app] from suggestions; it disappears from the dock and drawer immediately. */
    fun dontSuggest(app: AppEntry) {
        settings.blockSuggestion(app.packageName)
        refreshSuggestions(force = true)
    }

    private fun refreshSuggestions(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRefresh < REFRESH_THROTTLE_MS) return
        lastRefresh = now
        viewModelScope.launch(Dispatchers.Default) {
            val candidates = repo.apps.value.filter { it.isSuggestible }.mapTo(HashSet()) { it.packageName }
            if (candidates.isEmpty()) return@launch
            val nowMillis = System.currentTimeMillis()
            val events = history.events(nowMillis - HISTORY_WINDOW_MS, nowMillis)
            val previousApp = events.lastOrNull { it.packageName in candidates }?.packageName
            ranking.value = predictor.rank(events, candidates, ZonedDateTime.now(), previousApp)
        }
    }

    override fun onCleared() {
        pinned.stop()
        repo.stop()
    }

    private companion object {
        const val REFRESH_THROTTLE_MS = 20_000L
        // Two weeks: long enough for weekly patterns, short enough that habits can change.
        const val HISTORY_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
        const val SHORTCUT_UNAVAILABLE = "This shortcut isn't available"
    }
}

/** Something shown on the home pages or in the dock. */
sealed interface Tile {
    /** Identifies what is shown (for Compose keys). */
    val itemKey: Any

    data class App(val app: AppEntry) : Tile {
        override val itemKey: Any get() = app.key
    }

    /** A pinned shortcut. No notification dot: those belong to the app's own icon. */
    data class Shortcut(val shortcut: PinnedShortcut) : Tile {
        override val itemKey: Any get() = shortcut.key
    }
}

/** A tile on the home grid or in the dock at [pos]. */
data class PlacedTile(val tile: Tile, val pos: ItemPos)

/** A dock slot: a pinned item, a suggestion filling an empty slot, or nothing. */
data class DockSlot(val pos: ItemPos, val tile: Tile?, val pinned: Boolean)
