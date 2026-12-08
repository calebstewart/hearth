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
import art.calebstew.launcher.predict.Predictor
import art.calebstew.launcher.predict.UsageHistory
import art.calebstew.launcher.system.SystemActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/** Icons per row: dock, drawer suggestion row, drawer grid and home grid. */
const val ROW_SIZE = 5

/** Home grid and dock dimensions (fixed for now; see the settings issue). */
val GRID = GridSize(homeColumns = ROW_SIZE, homeRows = 5, dockSlots = ROW_SIZE)

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    val repo = AppRepository(app, viewModelScope)
    val prefs = LauncherPrefs(app, repo)
    val icons = IconCache(app)
    val actions = SystemActions(app)
    private val history = UsageHistory(app)
    private val predictor = Predictor()

    val apps: StateFlow<List<AppEntry>> = repo.apps

    /** Package names ranked best-first by the predictor. */
    private val ranking = MutableStateFlow<List<String>>(emptyList())

    private val _hasUsageAccess = MutableStateFlow(history.hasUsageAccess())
    val hasUsageAccess: StateFlow<Boolean> = _hasUsageAccess.asStateFlow()

    /** Ranked suggestions as app entries (main-profile entry preferred per package). */
    val suggestions: StateFlow<List<AppEntry>> =
        combine(repo.apps, ranking, prefs.blockedSuggestions) { apps, ranked, blocked ->
            val byPackage = apps.groupBy { it.packageName }
                .mapValues { (_, entries) -> entries.firstOrNull { it.isMainProfile } ?: entries.first() }
            ranked.asSequence().filterNot { it in blocked }.mapNotNull(byPackage::get).toList()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Apps placed on the home grid, resolved against what is currently installed. */
    val homeItems: StateFlow<List<PlacedApp>> =
        combine(repo.apps, prefs.workspace) { apps, ws ->
            val byKey = apps.associateBy { it.key }
            ws.inContainer(Container.Home).mapNotNull { item -> byKey[item.key]?.let { PlacedApp(it, item.pos) } }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * One entry per dock slot. Pinned apps keep their slot; empty slots are filled, left to
     * right, with suggestions not already pinned in the dock (like Pixel).
     */
    val dock: StateFlow<List<DockSlot>> =
        combine(repo.apps, prefs.workspace, suggestions) { apps, ws, suggested ->
            val byKey = apps.associateBy { it.key }
            val pinned = ws.inContainer(Container.Dock).associateBy { it.pos }
            val pinnedPackages = pinned.values.mapTo(HashSet()) { it.key.packageName }
            val fill = suggested.filterNot { it.packageName in pinnedPackages }.iterator()
            GRID.positions(Container.Dock).map { pos ->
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

    /** Drop [key] (dragged from [from], or new if null) at [to]. False if rejected. */
    fun drop(key: AppKey, from: ItemPos?, to: ItemPos): Boolean =
        prefs.updateWorkspace { it.drop(key, from, to, GRID) }

    fun remove(pos: ItemPos) = prefs.updateWorkspace { it.remove(pos) }
    fun addToHome(key: AppKey) = prefs.updateWorkspace { it.add(key, Container.Home, GRID) }
    fun pinToDock(key: AppKey) = prefs.updateWorkspace { it.add(key, Container.Dock, GRID) }
    fun isInDock(key: AppKey): Boolean = prefs.workspace.value.inContainer(Container.Dock).any { it.key == key }

    fun dontSuggest(app: AppEntry) = prefs.blockSuggestion(app.packageName)

    private fun refreshSuggestions(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRefresh < REFRESH_THROTTLE_MS) return
        lastRefresh = now
        viewModelScope.launch(Dispatchers.Default) {
            val candidates = repo.apps.value.mapTo(HashSet()) { it.packageName }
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
        const val HISTORY_WINDOW_MS = 28L * 24 * 60 * 60 * 1000
    }
}

/** An app on the home grid at [pos]. */
data class PlacedApp(val app: AppEntry, val pos: ItemPos)

/** A dock slot: a pinned app, a suggestion filling an empty slot, or nothing. */
data class DockSlot(val pos: ItemPos, val app: AppEntry?, val pinned: Boolean)
