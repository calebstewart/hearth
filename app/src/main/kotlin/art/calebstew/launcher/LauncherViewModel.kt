package art.calebstew.launcher

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.IconCache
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

/** How many icons fit in the dock / the drawer's suggestion row. */
const val ROW_SIZE = 5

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

    /** Dock: pinned apps first, remaining slots filled with suggestions (like Pixel). */
    val dock: StateFlow<List<DockItem>> =
        combine(repo.apps, prefs.dock, suggestions) { apps, pinnedKeys, suggested ->
            val byKey = apps.associateBy { it.key }
            val pinned = pinnedKeys.mapNotNull(byKey::get).take(ROW_SIZE)
            val pinnedPackages = pinned.mapTo(HashSet()) { it.packageName }
            val fill = suggested.filterNot { it.packageName in pinnedPackages }.take(ROW_SIZE - pinned.size)
            pinned.map { DockItem(it, pinned = true) } + fill.map { DockItem(it, pinned = false) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var lastRefresh = 0L

    init {
        repo.start()
        viewModelScope.launch { repo.apps.collect { refreshSuggestions(force = true) } }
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

    fun pin(key: AppKey) = prefs.pin(key, ROW_SIZE)
    fun unpin(key: AppKey) = prefs.unpin(key)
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

data class DockItem(val app: AppEntry, val pinned: Boolean)
