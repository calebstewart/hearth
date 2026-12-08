package art.calebstew.launcher

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.IconCache
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.WorkProfileState
import art.calebstew.launcher.data.workProfileState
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
    val prefs = LauncherPrefs(app, repo)
    val settings = LauncherSettings(app)
    val icons = IconCache(app)
    val actions = SystemActions(app)
    private val history = UsageHistory(app)
    private val predictor = Predictor()

    val apps: StateFlow<List<AppEntry>> = repo.apps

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

    /** Whether there is a work profile, and whether it is paused. Drives the drawer's tabs. */
    val workProfile: StateFlow<WorkProfileState> = repo.profiles
        .map { profiles -> workProfileState(profiles.filter { it.kind == ProfileKind.Work }.map { it.paused }) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, WorkProfileState.Absent)

    /**
     * Ranked suggestions as app entries. Main profile only: usage history can't see what
     * happens inside the work profile, so work apps would be ranked on launcher taps alone.
     */
    val suggestions: StateFlow<List<AppEntry>> =
        combine(repo.apps, ranking, settings.blockedSuggestions) { apps, ranked, blocked ->
            val byPackage = apps.filter { it.isMainProfile }.associateBy { it.packageName }
            ranked.asSequence().filterNot { it in blocked }.mapNotNull(byPackage::get).toList()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Apps placed on the home grid, resolved against what is currently installed. */
    val homeItems: StateFlow<List<PlacedApp>> =
        combine(repo.apps, prefs.workspace) { apps, ws ->
            val byKey = apps.associateBy { it.key }
            ws.inContainer(Container.Home).mapNotNull { item -> byKey[item.key]?.let { PlacedApp(it, item.pos) } }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Number of home pages (at least one). */
    val homePageCount: StateFlow<Int> = prefs.workspace
        .map { it.pageCount }
        .stateIn(viewModelScope, SharingStarted.Eagerly, prefs.workspace.value.pageCount)

    /**
     * One entry per dock slot. Pinned apps keep their slot; empty slots are filled, left to
     * right, with suggestions not already pinned in the dock (like Pixel).
     */
    val dock: StateFlow<List<DockSlot>> =
        combine(repo.apps, prefs.workspace, suggestions, grid, settings.dockSuggestions) { apps, ws, suggested, size, suggest ->
            val byKey = apps.associateBy { it.key }
            val pinned = ws.inContainer(Container.Dock).associateBy { it.pos }
            val pinnedPackages = pinned.values.mapTo(HashSet()) { it.key.packageName }
            val fill = (if (suggest) suggested else emptyList())
                .filterNot { it.packageName in pinnedPackages }
                .iterator()
            size.positions(Container.Dock).map { pos ->
                val placed = pinned[pos]
                when {
                    // A pinned app that isn't currently available (e.g. paused work profile)
                    // keeps its slot reserved instead of being replaced by a suggestion.
                    placed != null -> DockSlot(pos, byKey[placed.key], pinned = true)
                    fill.hasNext() -> DockSlot(pos, fill.next(), pinned = false)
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
            }
        }
        // Fit the layout whenever the grid size changes (including at start-up).
        viewModelScope.launch { grid.collect { size -> prefs.updateWorkspace { it.fitTo(size) } } }
    }

    /** Called whenever home becomes visible. Cheap enough to run each time, but throttled. */
    fun onHomeVisible() {
        _hasUsageAccess.value = history.hasUsageAccess()
        refreshSuggestions(force = false)
    }

    fun launch(app: AppEntry, view: android.view.View, bounds: android.graphics.Rect?) {
        history.recordLaunch(app.packageName)
        actions.launch(app, view, bounds)
    }

    /**
     * Drop [key] (dragged from [from], or new if null) at [to].
     *
     * @return [to] with its page renumbered for any empty page the move removed (the page
     *   to show afterwards), or null if the drop was rejected.
     */
    fun drop(key: AppKey, from: ItemPos?, to: ItemPos): ItemPos? {
        var landed = to
        val ok = prefs.updateWorkspace { ws ->
            ws.drop(key, from, to, grid.value)?.also { landed = to.copy(page = it.pageAfterRemovingEmpty(to.page)) }
        }
        return if (ok) landed else null
    }

    fun remove(pos: ItemPos) = prefs.updateWorkspace { it.remove(pos) }
    fun addToHome(key: AppKey) = prefs.updateWorkspace { it.add(key, Container.Home, grid.value) }
    fun pinToDock(key: AppKey) = prefs.updateWorkspace { it.add(key, Container.Dock, grid.value) }
    fun isInDock(key: AppKey): Boolean = prefs.workspace.value.inContainer(Container.Dock).any { it.key == key }

    /** The drawer is starting to open: make sure its suggestion row is current. */
    fun onDrawerOpening() = refreshSuggestions(force = false)

    /**
     * Pause or unpause every work profile. Returns false if the system refused, which
     * happens when Hearth isn't the default home app.
     */
    fun setWorkPaused(paused: Boolean): Boolean =
        repo.profiles.value
            .filter { it.kind == ProfileKind.Work }
            .map { repo.setPaused(it.user, paused) }
            .all { it }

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
            val candidates = repo.apps.value.filter { it.isMainProfile }.mapTo(HashSet()) { it.packageName }
            if (candidates.isEmpty()) return@launch
            val nowMillis = System.currentTimeMillis()
            val events = history.events(nowMillis - HISTORY_WINDOW_MS, nowMillis)
            val previousApp = events.lastOrNull { it.packageName in candidates }?.packageName
            ranking.value = predictor.rank(events, candidates, ZonedDateTime.now(), previousApp)
        }
    }

    override fun onCleared() {
        repo.stop()
    }

    private companion object {
        const val REFRESH_THROTTLE_MS = 20_000L
        // Two weeks: long enough for weekly patterns, short enough that habits can change.
        const val HISTORY_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
    }
}

/** An app on the home grid at [pos]. */
data class PlacedApp(val app: AppEntry, val pos: ItemPos)

/** A dock slot: a pinned app, a suggestion filling an empty slot, or nothing. */
data class DockSlot(val pos: ItemPos, val app: AppEntry?, val pinned: Boolean)
