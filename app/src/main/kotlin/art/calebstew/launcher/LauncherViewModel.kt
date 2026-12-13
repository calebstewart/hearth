package art.calebstew.launcher

import android.app.Application
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import art.calebstew.launcher.data.isFolderInReach
import art.calebstew.launcher.data.isNeighbour
import art.calebstew.launcher.data.suggestedCategory
import art.calebstew.launcher.data.takeFromFolder
import art.calebstew.launcher.search.Contacts
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.AppsState
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridCells
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.PlacedItem
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WidgetIds
import art.calebstew.launcher.data.WidgetSizeSpec
import art.calebstew.launcher.data.WidgetSizing
import art.calebstew.launcher.data.Workspace
import art.calebstew.launcher.widgets.PendingWidget
import art.calebstew.launcher.widgets.Widgets
import art.calebstew.launcher.widgets.sizeSpec
import art.calebstew.launcher.data.IconCache
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.PinnedShortcut
import art.calebstew.launcher.data.PinnedShortcuts
import art.calebstew.launcher.data.SearchShortcut
import art.calebstew.launcher.data.ShortcutIndex
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.shortcutsForSearch
import art.calebstew.launcher.system.SearchEntryPoints
import art.calebstew.launcher.system.SettingsShortcut
import art.calebstew.launcher.system.shownSettings
import kotlinx.coroutines.flow.flowOn
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.UnavailableReason
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.unpinAfterChange
import art.calebstew.launcher.data.ItemOrigin
import art.calebstew.launcher.data.addsDockDuplicate
import art.calebstew.launcher.data.checkedDrop
import art.calebstew.launcher.data.dropItem
import art.calebstew.launcher.data.mayDock
import art.calebstew.launcher.data.reflowFor
import art.calebstew.launcher.data.entries
import art.calebstew.launcher.data.folderAt
import art.calebstew.launcher.data.moveInFolder
import art.calebstew.launcher.data.removeDeep
import art.calebstew.launcher.data.removeFromFolder
import art.calebstew.launcher.data.Removal
import art.calebstew.launcher.data.removalAt
import art.calebstew.launcher.data.removalFromFolder
import art.calebstew.launcher.data.restoreRemoval
import art.calebstew.launcher.data.restoredKeys
import art.calebstew.launcher.data.without
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.HiddenApp
import art.calebstew.launcher.data.PillApp
import art.calebstew.launcher.data.isHiddenApp
import art.calebstew.launcher.data.mayHide
import art.calebstew.launcher.data.rankedSuggestions
import art.calebstew.launcher.data.suggestionCandidates
import art.calebstew.launcher.data.NewInstallStore
import art.calebstew.launcher.data.SESSION_WAIT_MS
import art.calebstew.launcher.data.appsToAdd
import art.calebstew.launcher.data.findNewInstalls
import art.calebstew.launcher.data.tracksNewInstalls
import art.calebstew.launcher.data.knownKind
import art.calebstew.launcher.data.mayPlaceOnHome
import art.calebstew.launcher.data.mayRecordLaunch
import art.calebstew.launcher.data.mayShowLastKnown
import art.calebstew.launcher.data.unavailableReason
import art.calebstew.launcher.notifications.NotificationDot
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.notifications.PackageUser
import art.calebstew.launcher.predict.Predictor
import art.calebstew.launcher.predict.UsageHistory
import art.calebstew.launcher.predict.splitSuggestions
import art.calebstew.launcher.system.SystemActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    val repo = AppRepository(app, viewModelScope)
    val prefs = LauncherPrefs.get(app)
    private val pinned = PinnedShortcuts(app, viewModelScope)

    /** Layout tidies ([tidyLayout]) started and not yet finished. */
    private val tidying = AtomicInteger()

    /**
     * Whether the layout's background work is done: tidying it after an app list, and the
     * pinned shortcuts' queries, pins and unpins. Tests wait for this rather than for a while (#171).
     */
    internal val backgroundIdle: Boolean get() = tidying.get() == 0 && pinned.isIdle

    val widgets = Widgets.get(app)
    val settings = LauncherSettings(app)
    val icons = IconCache(app)
    val actions = SystemActions(app)
    private val history = UsageHistory(app)
    private val predictor = Predictor()
    private val newInstalls = NewInstallStore.get(app)

    /** Bumped to look again at new apps still waiting for their install reason. */
    private val newInstallRecheck = MutableStateFlow(0)
    private var newInstallRecheckJob: Job? = null

    /**
     * For the view model's own coroutines: background work that fails (a system service
     * throwing, say) is logged rather than crashing home. The long-lived collectors also
     * catch each change's failure ([collectGuarded]) and go on with the next one, so this
     * only stops work outside them. Before the init blocks that use it.
     */
    private val guard = CoroutineExceptionHandler { _, e -> BackgroundFailures.report(TAG, "Background work failed", e) }

    /**
     * [collect], except that a change whose [action] fails is logged and skipped: the
     * collector goes on with the next one, rather than stopping until home restarts.
     */
    private suspend fun <T> Flow<T>.collectGuarded(what: String, action: suspend (T) -> Unit) = collect { value ->
        try {
            action(value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackgroundFailures.report(TAG, "Can't $what", e)
        }
    }

    /** Apps with their profiles' states, published together. Drives the drawer. */
    val appsState: StateFlow<AppsState> = repo.state

    private val shortcutIndex = ShortcutIndex(app, viewModelScope)

    /**
     * Apps hidden from the drawer (#120), by package and profile: the stored entries
     * ([LauncherSettings.hiddenApps]) of the profiles listed now. Entries of other profiles
     * stay stored, and apply again once their profile is listed. Worked out off the main
     * thread (a serial number is a system call), again as entries or profiles change.
     */
    val hiddenApps: StateFlow<Set<PackageUser>> =
        combine(settings.hiddenApps, repo.state.map { state -> state.profiles.map { it.user } }.distinctUntilChanged()) { keys, users ->
            if (keys.isEmpty()) return@combine emptySet()
            val bySerial = users.mapNotNull { user -> runCatching { repo.userSerial(user) }.getOrNull()?.takeIf { it >= 0 }?.let { it to user } }.toMap()
            keys.mapNotNullTo(HashSet()) { key ->
                HiddenApp.parse(key)?.let { hidden -> bySerial[hidden.userSerial]?.let { PackageUser(hidden.packageName, it) } }
            }
        }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Whether [app] is hidden from the drawer, given [hidden] ([hiddenApps]). Never a private space app. */
    fun isHidden(app: AppEntry, hidden: Set<PackageUser> = hiddenApps.value): Boolean =
        isHiddenApp(app.profile, PackageUser(app.packageName, app.key.user) in hidden)

    /**
     * Every app shortcut drawer search may match, with the drawer entry it belongs to. Only
     * apps listed and searchable right now ([searchable]): never a paused work profile's, and
     * private space's only while it is unlocked, like its apps; hidden apps' only if *Show
     * hidden apps in search* is on.
     */
    val searchShortcuts: StateFlow<List<SearchShortcut>> =
        combine(repo.state, shortcutIndex.shortcuts, hiddenApps, settings.showHiddenInSearch) { state, index, hidden, showHidden ->
            shortcutsForSearch(state, index, { isHidden(it, hidden) }, showHidden)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The search pill's mic and Lens buttons (null hides one), re-checked as apps change. */
    val searchEntryPoints: StateFlow<SearchEntryPoints> = repo.apps
        .map { actions.searchEntryPoints() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchEntryPoints())

    /**
     * The app the search pill's button opens (#126, [LauncherSettings.pillApp]), if it is
     * listed now: null while its profile is off, once it's uninstalled, or if the stored
     * profile is (or might be) private space here. Worked out off the main thread (a serial
     * number is a system call), again as apps or the setting change.
     */
    val pillApp: StateFlow<AppEntry?> =
        combine(settings.pillApp, repo.state) { key, state ->
            val stored = PillApp.parse(key) ?: return@combine null
            state.apps.firstOrNull { app ->
                app.key.component == stored.component &&
                    app.profile != ProfileKind.Private &&
                    mayPlaceOnHome(state.profileOf(app.key.user), isMainProfile = app.isMainProfile) &&
                    runCatching { repo.userSerial(app.key.user) }.getOrNull() == stored.userSerial
            }
        }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Whether developer options are on: re-read each time the drawer opens. */
    private val developerOptions = MutableStateFlow(false)

    /**
     * The Settings screens drawer search offers (#119): those something on the phone opens,
     * re-checked off the main thread as apps change; *Developer options* only while they're on.
     */
    val settingsScreens: StateFlow<List<SettingsShortcut>> =
        combine(repo.apps.map { actions.settingsScreens() }.flowOn(Dispatchers.IO), developerOptions, ::shownSettings)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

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
     * private space apps. Nor apps hidden from the drawer.
     */
    val suggestions: StateFlow<List<AppEntry>> =
        combine(repo.apps, ranking, settings.blockedSuggestions, hiddenApps) { apps, ranked, blocked, hidden ->
            rankedSuggestions(ranked, apps, AppEntry::packageName, AppEntry::isSuggestible, blocked) { isHidden(it, hidden) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * The last state seen of every app that may go on home, kept after it stops being listed
     * (e.g. its work profile is paused) so a placeholder can show its icon and label.
     * Never private space apps ([placeable]).
     */
    private val lastKnownApps: StateFlow<Map<AppKey, AppEntry>> = repo.apps
        .runningFold(emptyMap<AppKey, AppEntry>()) { known, apps -> known + placeable(apps) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * Every placed item (home and dock): apps currently installed and available, pinned
     * shortcuts whose state is known, and a greyed placeholder ([Tile.Unavailable]) for
     * anything else, so no cell looks empty while it is taken. A private space app or
     * shortcut never resolves to its real tile ([placeable], [tileFor]).
     *
     * Empty until the apps and profiles have first loaded: until then nothing is known, and
     * every item would flash as a placeholder.
     */
    private val placedTiles: StateFlow<List<PlacedTile>> =
        combine(repo.state, prefs.workspace, pinned.shortcuts, lastKnownApps, widgets.providersChanged) { state, ws, shortcuts, known, _ ->
            if (state.profiles.isEmpty()) return@combine emptyList()
            val byKey = placeable(state.apps)
            ws.items.map { placed -> PlacedTile(tileFor(placed.key, placed.span, state, byKey, shortcuts, known), placed.pos, placed.footprint) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * The apps (package and profile) with widget providers Hearth may place, for the
     * *Widgets* entry in an app's long-press menu (#115). Personal and work profiles only,
     * as in the picker ([widgetProviders]); never private space. Looked up off the main
     * thread, one system call per profile, and again as apps or providers change (installed,
     * updated, removed) or profiles come and go. Empty until then, or if the lookup fails.
     */
    val appsWithWidgets: StateFlow<Set<PackageUser>> =
        combine(
            repo.state.map { state -> state.profiles.filter { mayPlaceOnHome(it.kind) }.map { it.user } }.distinctUntilChanged(),
            repo.apps,
            widgets.providersChanged,
        ) { users, _, _ -> users }
            // A burst of changes (an install's several reloads): only the latest is looked up.
            .conflate()
            .map { users ->
                try {
                    users.flatMapTo(HashSet()) { user ->
                        widgets.providers(user)
                            .filter { mayPlace(it.profile) }
                            .map { PackageUser(it.provider.packageName, user) }
                    }
                } catch (e: Exception) {
                    // Never worth crashing home over: no entries until the next change.
                    Log.w(TAG, "Can't look up apps' widgets", e)
                    emptySet()
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Whether [app] has widgets to offer from its long-press menu ([appsWithWidgets]). Never private space. */
    fun hasWidgets(app: AppEntry, withWidgets: Set<PackageUser> = appsWithWidgets.value): Boolean =
        mayPlaceOnHome(app.profile) && PackageUser(app.packageName, app.key.user) in withWidgets

    /** Items on the home pages. */
    val homeItems: StateFlow<List<PlacedTile>> = placedTiles
        .map { tiles -> tiles.filter { it.pos.container == Container.Home } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every folder (home and dock) by id, with where it is: for the open folder's panel. */
    val folders: StateFlow<Map<Long, PlacedTile>> = placedTiles
        .map { tiles -> tiles.mapNotNull { placed -> (placed.tile as? Tile.Folder)?.let { it.folder.id to placed } }.toMap() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Number of home pages (at least one). */
    val homePageCount: StateFlow<Int> = prefs.workspace
        .map { it.pageCount }
        .stateIn(viewModelScope, SharingStarted.Eagerly, prefs.workspace.value.pageCount)

    /**
     * The dock's slots and the drawer's suggestion row, from one snapshot of [suggestions] so
     * an app can't show in both or move between them on its own ([splitSuggestions], #159).
     */
    private val suggestionLayout: StateFlow<Pair<List<DockSlot>, List<AppEntry>>> =
        combine(placedTiles, prefs.workspace, suggestions, grid, settings.dockSuggestions) { tiles, ws, suggested, size, suggest ->
            val shown = tiles.filter { it.pos.container == Container.Dock }.associate { it.pos to it.tile }
            val pinned = ws.inContainer(Container.Dock).associateBy { it.pos }
            // Counting apps in dock folders (a tap away on home, so neither the dock nor the
            // drawer row suggests them, #161), and apps whose entry is unresolved for now
            // (their slot is still theirs).
            val pinnedApps = ws.entries(prefs.folders)
                .filter { it.container == Container.Dock }
                .mapNotNullTo(HashSet()) { dockedPackage(it.key) }
            val positions = size.positions(Container.Dock)
            val rows = splitSuggestions(
                suggested, AppEntry::packageName, pinnedApps,
                freeDockSlots = positions.count { it !in pinned },
                dockSuggestions = suggest,
                rowLength = size.homeColumns,
            )
            val fill = rows.dock.iterator()
            val dock = positions.map { pos ->
                when {
                    // A pinned item that isn't currently available (e.g. paused work profile)
                    // keeps its slot reserved instead of being replaced by a suggestion.
                    pos in pinned -> DockSlot(pos, shown[pos], pinned = true)
                    fill.hasNext() -> DockSlot(pos, Tile.App(fill.next()), pinned = false)
                    else -> DockSlot(pos, null, pinned = false)
                }
            }
            dock to rows.drawer
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<DockSlot>() to emptyList())

    /**
     * One entry per dock slot. Pinned items keep their slot; empty slots are filled, left to
     * right, with suggestions not already pinned in the dock (like Pixel).
     */
    val dock: StateFlow<List<DockSlot>> = suggestionLayout
        .map { it.first }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * The drawer's suggestion row (one row of the home grid's columns): the next-best apps
     * not pinned in the dock, after those in the dock's suggested slots, or the top-ranked
     * ones if the dock suggests none ([splitSuggestions]). Kept as it is while the drawer is
     * open ([onDrawerOpening]).
     */
    val drawerSuggestions: StateFlow<List<AppEntry>> = suggestionLayout
        .map { it.second }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var lastRefresh = 0L

    /**
     * Whether the drawer is showing, and a ranking waiting for it to close ([onDrawerOpening]).
     * Refreshes are numbered as they start: [openingRefresh] is the one whose result may still
     * apply while the drawer is open (the one opening started, or one already running then),
     * and [appliedRefresh] the newest applied or held, so a slower, older one can't replace it.
     * Main thread only.
     */
    private var drawerOpen = false
    private var heldRanking: List<String>? = null
    private var refreshCount = 0L
    private var openingRefresh = 0L
    private var appliedRefresh = 0L

    /**
     * Bring the layout up to date with the latest app list: entries whose activity changed
     * point at the package's launcher activity now ([LauncherPrefs.replaceChangedActivities]),
     * and items of uninstalled packages go ([LauncherPrefs.pruneUninstalled]). Archived apps
     * count as installed. Off the main thread.
     */
    private fun tidyLayout() {
        // The newest listing, not the one that triggered this: an older one could point an
        // entry away from an activity that has come back meanwhile.
        val apps = repo.apps.value
        try {
            prefs.replaceChangedActivities(apps)
        } catch (e: Exception) {
            Log.w(TAG, "Can't update changed app activities", e)
        }
        // A listed package is installed (archived ones are listed too), without asking.
        val listed = apps.mapTo(HashSet()) { it.packageName to it.key.user }
        try {
            prefs.pruneUninstalled({ pkg, user -> (pkg to user) in listed || repo.isInstalled(pkg, user) }, repo.installingPackages())
        } catch (e: Exception) {
            Log.w(TAG, "Can't prune uninstalled apps", e)
        }
    }

    init {
        repo.start()
        viewModelScope.launch(guard) {
            repo.apps.collectGuarded("follow the app list") { apps ->
                refreshSuggestions(force = true)
                // Also covers uninstalls that happened while the launcher wasn't running.
                if (apps.isNotEmpty()) {
                    tidying.incrementAndGet()
                    launch(Dispatchers.IO) { tidyLayout() }.invokeOnCompletion { tidying.decrementAndGet() }
                }
                // Profiles unpaused or apps updated: shortcut states may have changed too.
                pinned.refreshAll()
            }
        }
        // Once the profiles are known, and whenever they change (one added or removed, ...):
        // resolve items whose profile wasn't available at start-up, and drop those of
        // profiles that have been removed.
        viewModelScope.launch(Dispatchers.IO + guard) {
            repo.state
                .map { state -> state.profiles.map { it.user } }
                .filter { it.isNotEmpty() }
                .distinctUntilChanged()
                .collectGuarded("follow the profiles") { users ->
                    prefs.reconcileProfiles(users)
                    // And forget the new-app records of removed profiles.
                    try {
                        val live = repo.profileSerials()?.plus(users.map(repo::userSerial).filter { it >= 0 })
                        newInstalls.forgetRemovedProfiles(live, repo::userExists)
                    } catch (e: Exception) {
                        Log.w(TAG, "Can't tidy new-app records", e)
                    }
                }
        }
        // New installs (also those made while Hearth wasn't running) go on home if the
        // setting is on. Every listing is compared with the last one, setting on or not, so
        // turning it on later doesn't bring a pile of apps installed meanwhile. Looked at
        // again when an install reason comes in, and once a waiting app has waited long enough.
        viewModelScope.launch(Dispatchers.IO + guard) {
            combine(repo.state.filter { it.profiles.isNotEmpty() }, newInstalls.sessionsChanged, newInstallRecheck) { state, _, _ -> state }
                .collect { state ->
                    try {
                        if (addNewInstalls(state)) scheduleNewInstallRecheck()
                    } catch (e: Exception) {
                        // Never worth crashing home over; the next listing is compared afresh.
                        Log.w(TAG, "Can't check for new apps", e)
                    }
                }
        }
        // Fit the layout whenever the grid size changes (including at start-up).
        viewModelScope.launch(guard) { grid.collectGuarded("fit the layout") { size -> prefs.updateWorkspace { it.fitTo(size) { placed -> minSpan(placed, size) } } } }

        // Widget ids the host holds but the layout doesn't (lost placements) only waste the
        // provider's updates: free them once at start-up, except those of adds in progress.
        // After that, free each widget's id as it leaves the layout, however it left
        // (Remove, its app uninstalled, its profile removed, ...). Nothing else takes an
        // entry out of the layout: a smaller grid, or an entry that can't be read or
        // resolved, never does.
        widgets.deleteOrphans(prefs.referencedWidgetIds())
        viewModelScope.launch(guard) {
            var before: Set<Int>? = null
            prefs.workspace.collectGuarded("free removed widgets") { ws ->
                val after = prefs.referencedWidgetIds(ws)
                before?.let { old -> WidgetIds.freedByChange(old, after, widgets.inFlightIds()).forEach(widgets::delete) }
                before = after
            }
        }

        // Shortcut search indexes the profiles whose apps are listed: not a paused work
        // profile, and private space only while unlocked.
        shortcutIndex.start()
        viewModelScope.launch(guard) {
            repo.state
                .map { state -> state.profiles.filterNot { it.paused }.mapTo(HashSet()) { it.user } }
                .distinctUntilChanged()
                .collectGuarded("index shortcuts") { shortcutIndex.setUsers(it) }
        }

        pinned.onGone = { gone ->
            prefs.updateWorkspace { ws -> ws.removeDeep(prefs.folders) { it is WorkspaceItem.Shortcut && it.key in gone } }
        }
        // A restored or imported layout's shortcuts were pinned by another install, not this
        // one: while it settles they are pinned again rather than dropped as gone (#101).
        pinned.isSettling = { prefs.isSettlingAfterTakeIn() }
        pinned.start()
        viewModelScope.launch(guard) {
            var before: List<ShortcutKey>? = null
            prefs.workspace.collectGuarded("follow placed shortcuts") { ws ->
                // Shortcuts in folders are placed too: moving one into a folder keeps it pinned.
                // So are those inside entries this build can't read.
                val after = runCatching { prefs.placedShortcuts(ws) }
                    .getOrElse { ws.entries(prefs.folders).mapNotNull { e -> (e.key as? WorkspaceItem.Shortcut)?.key } }
                pinned.setPlaced(after.toSet())
                // Shortcuts taken off the workspace (by the user, or a smaller grid) are
                // unpinned, so the app knows they're no longer on the home screen.
                before?.let { old ->
                    unpinAfterChange(old, after, { PackageUser(it.packageName, it.user) }, { it.id })
                        .keys.forEach(pinned::keepPinned)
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
        // Shortcuts can only be read by the default home app, which may have just changed.
        shortcutIndex.refreshPermission()
        // Shortcuts kept while a taken-in layout settled: once it has, those still gone go.
        pinned.refreshHeld()
        // Contacts access revoked (or never granted after the setting sent the user to App
        // info): the setting goes off rather than silently coming back with the permission.
        val app = getApplication<Application>()
        if (settings.contactsSearch.value && runCatching { !Contacts(app).hasPermission() }.getOrDefault(false)) {
            settings.setContactsSearch(false)
        }
    }

    fun launch(app: AppEntry, view: android.view.View, bounds: android.graphics.Rect?) {
        if (mayRecord(app.key.user)) history.recordLaunch(app.packageName)
        actions.launch(app, view, bounds)
    }

    /**
     * Launch a pinned shortcut. A disabled one doesn't launch.
     *
     * @return null if it launched, otherwise why not (with the reason the app gave, if any).
     */
    fun launch(shortcut: PinnedShortcut, view: android.view.View, bounds: android.graphics.Rect?): ShortcutUnavailable? {
        if (!shortcut.enabled) return ShortcutUnavailable(shortcut.disabledMessage)
        if (!actions.launchPinned(shortcut.info, view, bounds)) return ShortcutUnavailable(null)
        if (mayRecord(shortcut.key.user)) history.recordLaunch(shortcut.key.packageName)
        return null
    }

    /**
     * Whether a launch in [user]'s profile may go in the launch log ([mayRecordLaunch]). A
     * profile that isn't listed, or whose kind is unknown, might be private space: not recorded.
     */
    private fun mayRecord(user: UserHandle): Boolean {
        if (user == android.os.Process.myUserHandle()) return true
        return repo.state.value.profileOf(user).knownKind()?.let(::mayRecordLaunch) ?: false
    }

    /**
     * Drop [item], dragged from [origin], at [to]; with [intoFolder], into a folder there (an
     * existing one, or a new one made with the item there). With [reflow], items in the way
     * on a home page move aside if they can, worked out again here against the layout as it
     * is now (not the preview's). See [dropItem].
     *
     * @return [to] with its page renumbered for any empty page the move removed (the page
     *   to show afterwards), or null if the drop was rejected.
     */
    fun drop(item: WorkspaceItem, origin: ItemOrigin, to: ItemPos, intoFolder: Boolean = false, reflow: Boolean = false): ItemPos? =
        drop(item, origin, to, intoFolder, reflow) { pinned.pin(it) }

    /**
     * Drop shortcut [item], dragged from the pin sheet (`PinDrag`, #124), at [to], as [drop]
     * does a new one. It's pinned by [accept]ing the app's request, only once the drop is
     * known to be possible; if that fails, it isn't placed.
     */
    fun dropPinRequest(item: WorkspaceItem.Shortcut, accept: () -> Boolean, to: ItemPos, intoFolder: Boolean = false, reflow: Boolean = false): ItemPos? =
        drop(item, ItemOrigin.New, to, intoFolder, reflow) { accept() }

    private fun drop(
        item: WorkspaceItem,
        origin: ItemOrigin,
        to: ItemPos,
        intoFolder: Boolean,
        reflow: Boolean,
        pin: (ShortcutKey) -> Boolean,
    ): ItemPos? {
        var landed = to
        val ok = prefs.updateWorkspace { ws ->
            dropResult(ws, item, origin, to, intoFolder, reflow = reflow)
                ?.let { nameNewFolders(ws, it) }
                // A shortcut dragged out of an app's menu is pinned now that it has somewhere
                // to go; if it can't be, it isn't placed (it would only be dropped again as
                // no longer pinned).
                ?.takeIf { item !is WorkspaceItem.Shortcut || origin !is ItemOrigin.New || pin(item.key) }
                ?.also { landed = to.copy(page = it.pageAfterRemovingEmpty(to.page)) }
        }
        return if (ok) landed else null
    }

    /** Open the details of the app [item] in system settings (dropped on *App info*). False if they didn't open. */
    fun appInfo(item: WorkspaceItem.App): Boolean = actions.appInfo(item.key, null)

    /**
     * Start the system's uninstall of the app [item], in its own profile (dropped on
     * *Uninstall*). Once it's gone, its icons go with it ([LauncherPrefs.pruneUninstalled]).
     * Never for private space, whose apps don't go on home. False if it didn't start.
     */
    fun uninstall(item: WorkspaceItem.App): Boolean = mayPlace(item.user) && actions.uninstall(item.packageName, item.user)

    /** Whether the app [item] may be uninstalled by the user ([SystemActions.canUninstall]). Blocking: call off the main thread. */
    fun canUninstall(item: WorkspaceItem.App): Boolean = mayPlace(item.user) && actions.canUninstall(item.packageName, item.user)

    /**
     * What dropping [item] into a folder at [to] would do: add it to the folder there, make a
     * new folder, or nothing (null: it would be refused). For the preview while it hovers.
     */
    fun folderDrop(item: WorkspaceItem, origin: ItemOrigin, to: ItemPos): FolderDrop? {
        val ws = prefs.workspace.value
        dropResult(ws, item, origin, to, intoFolder = true) ?: return null
        return if (ws.folderAt(to, prefs.folders) != null) FolderDrop.Add else FolderDrop.Create
    }

    /**
     * The items that would move aside if [item] (of [span], if new) were dropped at [to] with
     * reflow: old top-left cell to new. Null if nothing would move, or the drop would be
     * refused. For the preview while it hovers; never throws.
     */
    fun reflowPreview(item: WorkspaceItem, origin: ItemOrigin, to: ItemPos, span: Span): Map<ItemPos, ItemPos>? = runCatching {
        val ws = prefs.workspace.value
        val size = grid.value
        val reflow = ws.reflowFor(item, origin, to, size, prefs.folders, span) ?: return@runCatching null
        // Only if the drop itself would be allowed (and would reflow the same way).
        reflow.moves.takeIf { dropResult(ws, item, origin, to, intoFolder = false, span = span, reflow = true) != null }
    }.getOrNull()

    /**
     * The layout after a drop, or null if it is refused: [item] may not be placed (private
     * space; a widget outside home pages), or the drop would put a second copy of something
     * in the dock. Like [pinToDock], an app already in the dock isn't pinned there again,
     * whether dragged from the drawer, as its home copy (unless swapped with the dock's own
     * copy), out of a folder, or inside a folder ([addsDockDuplicate]). Nor does it ever put
     * a widget, or a widget's placeholder, in the dock, even by swapping a 1×1 one into the
     * dragged item's dock slot ([checkedDrop]). Called under the layout's lock.
     */
    private fun dropResult(
        ws: Workspace<WorkspaceItem>,
        item: WorkspaceItem,
        origin: ItemOrigin,
        to: ItemPos,
        intoFolder: Boolean,
        span: Span = Span.ONE,
        reflow: Boolean = false,
    ): Workspace<WorkspaceItem>? {
        when (item) {
            is WorkspaceItem.Resolved -> if (!mayPlace(item.user)) return null
            // A folder only ever moves; its items were checked when they went in.
            is WorkspaceItem.Folder -> if (origin !is ItemOrigin.Placed) return null
            is WorkspaceItem.Unresolved -> return null
        }
        // Widgets only go on home pages: not dropped in the dock, nor swapped into it (#100).
        if (item is WorkspaceItem.Widget && to.container != Container.Home) return null
        return ws.checkedDrop(item, origin, to, grid.value, prefs.folders, intoFolder, span, reflow) { it.mayDock }
    }

    /**
     * [after] (the layout after a drop on [before]) with each folder the drop made named
     * after its apps' category, if most of them share one ([suggestedCategory]): "Games",
     * "Social", ... A shortcut counts with its app's category. Unnamed if not.
     */
    private fun nameNewFolders(before: Workspace<WorkspaceItem>, after: Workspace<WorkspaceItem>): Workspace<WorkspaceItem> {
        val existing = before.items.mapNotNullTo(HashSet()) { (it.key as? WorkspaceItem.Folder)?.id }
        fun isNew(key: WorkspaceItem) = key is WorkspaceItem.Folder && key.id !in existing && key.name.isEmpty()
        if (after.items.none { isNew(it.key) }) return after
        val apps = repo.apps.value
        return Workspace(
            after.items.map { placed ->
                val folder = placed.key
                if (folder !is WorkspaceItem.Folder || !isNew(folder)) return@map placed
                folderName(folder.children, apps)?.let { placed.copy(key = folder.copy(name = it)) } ?: placed
            },
        )
    }

    /** The name of the category most of [children] share, if any, in the system's words. */
    private fun folderName(children: List<WorkspaceItem>, apps: List<AppEntry>): String? = runCatching {
        fun categoryOf(entry: AppEntry?): Int? =
            entry?.info?.applicationInfo?.category?.takeIf { it != ApplicationInfo.CATEGORY_UNDEFINED }
        val categories = children.map { child ->
            when (child) {
                is WorkspaceItem.App -> categoryOf(apps.firstOrNull { it.key == child.key })
                is WorkspaceItem.Shortcut -> categoryOf(apps.firstOrNull { it.packageName == child.packageName && it.key.user == child.user })
                else -> null
            }
        }
        val category = suggestedCategory(categories) ?: return@runCatching null
        ApplicationInfo.getCategoryTitle(getApplication(), category)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /**
     * For accessibility actions, instead of holding [item] (placed at [pos]) over another
     * icon: with [create], the neighbouring items it could make a new folder with
     * ([isNeighbour]); otherwise the folders it could be added to ([isFolderInReach], with
     * [homePage] the page showing). Only those a drop would accept ([folderDrop]), in reading
     * order, the dock last.
     */
    fun folderChoices(item: WorkspaceItem, pos: ItemPos, create: Boolean, homePage: Int): List<PlacedTile> {
        if (!isPlacedAt(item, pos)) return emptyList()
        val origin = ItemOrigin.Placed(pos)
        val wanted = if (create) FolderDrop.Create else FolderDrop.Add
        return placedTiles.value
            .filter { if (create) isNeighbour(pos, it.pos) else it.tile is Tile.Folder && isFolderInReach(pos, it.pos, homePage) }
            .filter { runCatching { folderDrop(item, origin, it.pos) }.getOrNull() == wanted }
            .sortedWith(compareBy({ it.pos.container == Container.Dock }, { it.pos.y }, { it.pos.x }))
    }

    /**
     * Put [item], placed at [pos], into the folder (or a new folder with the icon) at [to],
     * as a [folderChoices] pick. Refused if [item] is no longer at [pos]: the layout changed
     * while the list showed, and [drop] would otherwise place it as a new copy.
     */
    fun dropChosenFolder(item: WorkspaceItem, pos: ItemPos, to: ItemPos): ItemPos? =
        if (isPlacedAt(item, pos)) drop(item, ItemOrigin.Placed(pos), to, intoFolder = true) else null

    private fun isPlacedAt(item: WorkspaceItem, pos: ItemPos): Boolean =
        prefs.workspace.value.items.any { it.pos == pos && it.key == item }

    /**
     * Take item [index] ([item]) out of the folder at [folderPos] and put it on home: in the
     * free cell nearest the folder if that is on a home page, otherwise in the first free one
     * (a new page if they're full). For the accessibility action that stands in for dragging
     * it out. The folder turns back into its last item if only one is left.
     *
     * @return the page it went to, or null if it didn't move.
     */
    fun moveOutOfFolder(folderPos: ItemPos, index: Int, item: WorkspaceItem): Int? {
        var page: Int? = null
        val ok = prefs.updateWorkspace { ws ->
            val taken = ws.takeFromFolder(ItemOrigin.InFolder(folderPos, index), item, prefs.folders) ?: return@updateWorkspace null
            val size = grid.value
            val out = (if (folderPos.container == Container.Home) taken.addNear(item, folderPos, size, Span.ONE) else null)
                ?: taken.add(item, Container.Home, size)
                ?: return@updateWorkspace null
            out.takeUnless { ws.addsDockDuplicate(it, prefs.folders) }
                ?.also { page = it.items.last().pos.page.let(it::pageAfterRemovingEmpty) }
        }
        return page.takeIf { ok }
    }

    /**
     * Move [item], placed on home at [pos], to home page [page] (one past the last: a new
     * page), in its first free cell ([Workspace.moveToPage]). For the *Move to page*
     * accessibility actions (#128). Refused if [item] is no longer at [pos].
     *
     * @return the page it went to (renumbered for any empty page the move removed), or null.
     */
    fun moveToPage(item: WorkspaceItem, pos: ItemPos, page: Int): Int? {
        var landed: Int? = null
        val ok = prefs.updateWorkspace { ws ->
            if (ws.items.none { it.pos == pos && it.key == item }) return@updateWorkspace null
            ws.moveToPage(pos, page, grid.value)?.also { landed = it.pageAfterRemovingEmpty(page) }
        }
        return landed.takeIf { ok }
    }

    /**
     * Take the item at [pos] off the workspace (a shortcut is also unpinned; a folder goes
     * with its items). Offers to undo it ([undo]) unless it was a widget.
     */
    fun remove(pos: ItemPos): Boolean {
        var removal: Removal<WorkspaceItem>? = null
        val ok = prefs.updateWorkspace { ws -> ws.also { removal = it.removalAt(pos) }.remove(pos) }
        if (ok) offerUndo(removal)
        return ok
    }

    /** Take item [index] ([item]) out of the folder at [folderPos] and off the workspace. Offers to undo it ([undo]). */
    fun removeFromFolder(folderPos: ItemPos, index: Int, item: WorkspaceItem): Boolean {
        val origin = ItemOrigin.InFolder(folderPos, index)
        var removal: Removal<WorkspaceItem>? = null
        val ok = prefs.updateWorkspace { ws ->
            removal = ws.removalFromFolder(origin, item, prefs.folders)
            ws.removeFromFolder(origin, item, prefs.folders)
        }
        if (ok) offerUndo(removal)
        return ok
    }

    private val _undo = MutableStateFlow<RemovalUndo?>(null)
    private var nextUndoId = 0L

    /**
     * The last *Remove* from home, the dock or a folder, while it can still be undone (#128):
     * home shows a snackbar with *Undo* for it, then [undoRemoval] or [dismissUndo]. Each
     * removal replaces the one before.
     */
    val undo: StateFlow<RemovalUndo?> = _undo.asStateFlow()

    private fun offerUndo(removal: Removal<WorkspaceItem>?) {
        // A widget's id is freed as it leaves the layout (see init): it can't come back, so
        // its removal isn't offered for undo. Nor is anything holding a widget id.
        // referencedWidgetIds also counts ids outside the layout given (safe mode's backup,
        // unplaced lines, newer layouts): only those the removed entry adds are its own.
        val undoable = removal != null &&
            runCatching {
                (prefs.referencedWidgetIds(Workspace(listOf(removal.placed))) - prefs.referencedWidgetIds(Workspace(emptyList()))).isEmpty() &&
                    removal.placed.key !is WorkspaceItem.Widget
            }.getOrDefault(false)
        _undo.value = if (undoable) RemovalUndo(++nextUndoId, removal!!) else null
    }

    /**
     * Put back what [offer] removed, where it was ([restoreRemoval]); pinned shortcuts are
     * pinned again. A shortcut that can't be pinned again stays out: a folder comes back
     * without it ([Removal.without], #164). Refused (null) if [offer] isn't the current one
     * any more, or nothing of it can be put back (that would put a second copy in the dock,
     * its only shortcut can't be pinned again, ...); shortcuts pinned again for a refused
     * undo are unpinned again.
     */
    fun undoRemoval(offer: RemovalUndo): UndoneRemoval? {
        if (_undo.value?.id != offer.id) return null
        _undo.value = null
        val removal = offer.removal
        val keys = removal.restoredKeys(prefs.folders)
        if (keys.any { it is WorkspaceItem.Resolved && !mayPlace(it.user) }) return null
        var page: Int? = null
        val repinned = ArrayList<ShortcutKey>()
        var dropped = false
        val ok = prefs.updateWorkspace { ws ->
            // Unpinned as they left: pinned again, now they have somewhere to go. Those that
            // can't be (the app no longer has them, ...) are left out.
            val failed = HashSet<WorkspaceItem>()
            keys.filterIsInstance<WorkspaceItem.Shortcut>().forEach { if (pinned.pin(it.key)) repinned += it.key else failed += it }
            val kept = removal.without(failed, prefs.folders) ?: return@updateWorkspace null
            val out = ws.restoreRemoval(kept, grid.value, prefs.folders)
                ?.takeUnless { ws.addsDockDuplicate(it, prefs.folders) }
                ?: return@updateWorkspace null
            dropped = failed.isNotEmpty()
            // A placed item goes back at the end of the list; an item from a folder, into it.
            val folderId = (removal.placed.key as? WorkspaceItem.Folder)?.id
            val pos = if (removal.index == null) {
                out.items.last().pos
            } else {
                out.items.firstOrNull { (it.key as? WorkspaceItem.Folder)?.id == folderId }?.pos
            }
            page = pos?.let { if (it.container == Container.Home) out.pageAfterRemovingEmpty(it.page) else -1 }
            out
        }
        if (!ok) {
            // Refused after all: what was pinned for it is unpinned, unless placed meanwhile.
            // If what is placed can't be read, they stay pinned: unpinning one still placed
            // (another copy) would get it dropped from the workspace as gone.
            if (repinned.isNotEmpty()) {
                runCatching { prefs.placedShortcuts(prefs.workspace.value).toSet() }
                    .onSuccess { stillPlaced -> pinned.unpin(repinned, stillPlaced) }
            }
            return null
        }
        return UndoneRemoval(page ?: -1, someShortcutsDropped = dropped)
    }

    /** The snackbar for [offer] went away without *Undo*: it can't be undone any more. */
    fun dismissUndo(offer: RemovalUndo) {
        _undo.compareAndSet(offer, null)
    }

    /** Move item [from] ([item]) of the folder at [folderPos] to index [to] in it. */
    fun moveInFolder(folderPos: ItemPos, from: Int, to: Int, item: WorkspaceItem) =
        prefs.updateWorkspace { it.moveInFolder(folderPos, from, to, item, prefs.folders) }

    /** Rename folder [id]; a blank [name] makes it unnamed (shown as "Folder"). */
    fun renameFolder(id: Long, name: String) {
        val clean = name.trim()
        prefs.updateWorkspace { ws ->
            Workspace(
                ws.items.map { placed ->
                    val folder = placed.key as? WorkspaceItem.Folder
                    if (folder?.id == id && folder.name != clean) placed.copy(key = folder.copy(name = clean)) else placed
                },
            )
        }
    }
    /**
     * Compare [state]'s listing with the last one of each personal and work profile
     * ([findNewInstalls]) and, if *Add app icons to home screen* is on, put each newly
     * installed app in the first free home cell, unless it is already placed somewhere (in a
     * folder, in the dock, or as an entry that hasn't resolved yet). Never private space
     * ([tracksNewInstalls]), nor a profile whose kind isn't known. What was seen is saved
     * before anything is added, so a failure while adding can't make the same app come back
     * on every start.
     *
     * @return whether a new app is still waiting for its install reason.
     */
    private fun addNewInstalls(state: AppsState): Boolean {
        var waiting = false
        // While a restored or imported layout settles its apps are still being restored: only
        // installs the system reported as the user's own are added then.
        val settling = prefs.isSettlingAfterTakeIn()
        // Per profile: its newly installed packages, and its listed apps.
        val installed = state.profiles
            .filter { tracksNewInstalls(it.kind, it.paused, it.kindKnown) }
            .mapNotNull { profile ->
                val apps = state.apps.filter { it.key.user == profile.user }
                val serial = repo.userSerial(profile.user)
                // Nothing listed is a listing that failed: keep what was seen before.
                if (apps.isEmpty() || serial < 0) return@mapNotNull null
                val byPackage = apps.associateBy { it.packageName }
                val reasons = newInstalls.userInstalled(serial)
                val now = System.currentTimeMillis()
                val check = findNewInstalls(
                    newInstalls.seen(serial),
                    byPackage.keys,
                    state.listedAt,
                    now,
                    firstInstallTime = { pkg -> byPackage[pkg]?.let(repo::firstInstallTime) },
                    userInstalled = reasons::get,
                    addWithoutReason = !settling,
                )
                newInstalls.putSeen(serial, check.seen, now)
                if (check.skippedBatch.isNotEmpty()) {
                    Log.i(TAG, "Not adding ${check.skippedBatch.size} apps without an install reason, a bulk install: ${check.skippedBatch}")
                }
                if (check.seen.pending.isNotEmpty()) waiting = true
                Triple(check.installed, apps, serial).takeIf { check.installed.isNotEmpty() }
            }
        if (installed.isEmpty() || !settings.addNewApps.value) return waiting
        // Read as stored, by serial: not the resolved set, which may not have caught up yet.
        val hidden = settings.hiddenApps.value
        prefs.updateWorkspace { start ->
            // Each package is checked against the layout as it was: adding one app can't
            // place another package's. Apps hidden from the drawer aren't added.
            installed
                .flatMap { (packages, apps, serial) ->
                    appsToAdd(packages, apps, { it.packageName }, isHidden = { HiddenApp(it, serial).key in hidden }) {
                        prefs.isPlaced(WorkspaceItem.App(it.key), start)
                    }
                }
                .fold(start) { ws, app -> ws.add(WorkspaceItem.App(app.key), Container.Home, grid.value) ?: ws }
        }
        return waiting
    }

    /** Look at new apps again once those waiting for their install reason have waited long enough. */
    private fun scheduleNewInstallRecheck() {
        newInstallRecheckJob?.cancel()
        newInstallRecheckJob = viewModelScope.launch(guard) {
            delay(SESSION_WAIT_MS + 1_000)
            newInstallRecheck.value++
        }
    }

    /**
     * The home page last shown (set by home as its pages come to rest): where *Add to home
     * screen* puts an app if it has room (#128).
     */
    @Volatile
    var lastHomePage: Int = 0

    /**
     * Put app [key] on home: in the first free cell of the page last shown ([lastHomePage]),
     * or if it's full the first free cell from the first page on (a new page if need be).
     */
    fun addToHome(key: AppKey) =
        mayPlace(key.user) && prefs.updateWorkspace { it.addOnPage(WorkspaceItem.App(key), lastHomePage, grid.value) }

    /** Pin [key] to the first free dock slot, unless it is already there ([isInDock]). */
    fun pinToDock(key: AppKey): Boolean {
        if (!mayPlace(key.user)) return false
        val item = WorkspaceItem.App(key)
        // Checked under the layout's lock, so a concurrent change can't slip in between.
        return prefs.updateWorkspace { ws ->
            if (prefs.isPlaced(item, ws, Container.Dock)) null else ws.add(item, Container.Dock, grid.value)
        }
    }

    /**
     * Whether the app is pinned to the dock, including as a placeholder that will turn into
     * it (its profile wasn't available at start-up, say): pinning it again would give two
     * copies once that resolves.
     */
    fun isInDock(key: AppKey): Boolean = prefs.isPlaced(WorkspaceItem.App(key), container = Container.Dock)

    /** The package of a dock entry that is an app, resolved or not. */
    private fun dockedPackage(item: WorkspaceItem): String? = when (item) {
        is WorkspaceItem.App -> item.packageName
        is WorkspaceItem.Unresolved -> (item.stored as? StoredItem.App)?.component?.substringBefore('/')
        else -> null
    }

    // Widgets

    /** Size rules of a widget provider, in dp. */
    fun widgetSpec(info: AppWidgetProviderInfo): WidgetSizeSpec = info.sizeSpec(widgets.density)

    /** The home grid's cell size (measured, or estimated before the first layout). */
    fun cellSize(): CellSize = widgets.cellSize(grid.value)

    /** The home grid's cells in both orientations (measured, or estimated), for the sizes widgets are told. */
    fun gridCells(): GridCells = widgets.gridCells(grid.value)

    /** The home grid was laid out with cells of [cell] for [size], in landscape or not. */
    fun onCellSize(size: GridSize, cell: CellSize, landscape: Boolean) = widgets.onCellMeasured(size, cell, landscape)

    /** The smallest span [placed] may shrink to when the grid gets smaller: 1×1 for icons. */
    private fun minSpan(placed: PlacedItem<WorkspaceItem>, size: GridSize): Span {
        // Entries this build can't read keep their size; icons can go down to one cell.
        if (placed.key is WorkspaceItem.Unresolved) return placed.span
        val widget = placed.key as? WorkspaceItem.Widget ?: return Span.ONE
        val info = widgets.info(widget.appWidgetId) ?: return placed.span
        return WidgetSizing.minSpan(widgetSpec(info), widgets.cellSize(size), placed.span)
    }

    /**
     * Widget providers that may be placed, grouped by app: personal and work profiles,
     * never private space ([mayPlace]). Sorted by app name, personal before work.
     */
    suspend fun widgetProviders(): List<WidgetGroup> = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val pm = app.packageManager
        val known = repo.state.value.profiles
        val profiles = known.filter { mayPlaceOnHome(it) }.map { it.user to it.kind }
            .ifEmpty { listOf(android.os.Process.myUserHandle() to ProfileKind.Personal) }
        val labels = repo.apps.value.associate { (it.packageName to it.key.user) to it.label }
        profiles.flatMap { (user, kind) ->
            widgets.providers(user)
                .filter { mayPlace(it.profile) }
                .groupBy { it.provider.packageName }
                .map { (pkg, infos) ->
                    val label = labels[pkg to user]
                        ?: runCatching { infos.first().loadLabel(pm) }.getOrNull()
                        ?: pkg
                    WidgetGroup(
                        appLabel = label,
                        packageName = pkg,
                        user = user,
                        work = kind == ProfileKind.Work,
                        providers = infos.map { WidgetChoice(it, runCatching { it.loadLabel(pm) }.getOrNull() ?: it.provider.shortClassName) }
                            .sortedBy { it.label.lowercase() },
                    )
                }
        }.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.work }))
    }

    /**
     * Start adding a widget for [info]: checks it may be placed, picks its default span and
     * allocates its id. The caller then binds it and, if needed, configures it, and ends
     * with [finishAddWidget] or [cancelAddWidget]. Null if it can't be added.
     *
     * @param target where it was dragged to from the picker (its top-left home cell), or
     *   null to place it in the first free area.
     */
    fun beginAddWidget(info: AppWidgetProviderInfo, target: ItemPos? = null): PendingWidget? {
        if (!mayPlace(info.profile)) return null
        widgets.pending?.let(::cancelAddWidget)
        val span = widgetSpan(info)
        val id = runCatching { widgets.allocate() }.getOrNull() ?: return null
        return PendingWidget(id, info.provider, info.profile, span, target?.takeIf { it.container == Container.Home })
            .also { widgets.pending = it }
    }

    /** The span a new widget of [info] is placed at. */
    fun widgetSpan(info: AppWidgetProviderInfo): Span =
        runCatching { WidgetSizing.defaultSpan(widgetSpec(info), cellSize(), grid.value) }.getOrDefault(Span.ONE)

    /**
     * Place a bound (and configured) widget: near where it was dragged to ([Workspace.addNear]),
     * or else in the first home area it fits, on a new page if none has room.
     *
     * @return the page it went to, or null if it couldn't be placed (its id is freed).
     */
    fun finishAddWidget(pending: PendingWidget): Int? {
        if (widgets.pending?.appWidgetId == pending.appWidgetId) widgets.pending = null
        val item = WorkspaceItem.Widget(pending.appWidgetId, pending.provider, pending.user)
        var page: Int? = null
        val ok = mayPlace(item.user) && prefs.updateWorkspace { ws ->
            // Re-added: in its placeholder's place, if that is still there. It may have moved
            // while the widget was bound or configured (a page before it removed, say): then
            // it is found by its provider and profile, rather than left beside the new widget.
            val placeholder = pending.replaces?.let { pos ->
                val candidates = ws.items.filter { isPlaceholderFor(it.key, pending) }
                candidates.firstOrNull { it.pos == pos } ?: candidates.firstOrNull()
            }
            if (placeholder != null) {
                page = placeholder.pos.page
                return@updateWorkspace Workspace(ws.items.map { if (it === placeholder) it.copy(key = item) else it })
            }
            val size = grid.value
            val out = pending.target?.let { ws.addNear(item, it, size, pending.span, reflow = true) }
                ?: ws.add(item, Container.Home, size, size.clamp(pending.span))
            out?.also { page = it.items.last().pos.page.let(it::pageAfterRemovingEmpty) }
        }
        // Placed: the layout holds the id now. Otherwise nothing does.
        if (ok) widgets.finishedInFlight(pending.appWidgetId) else widgets.delete(pending.appWidgetId)
        return page.takeIf { ok }
    }

    /**
     * Start adding again the widget a *Re-add widget* placeholder at [pos] stands for (from
     * a restored or imported layout): allocates a new id for its provider, at the
     * placeholder's span. Continue as for [beginAddWidget]; [finishAddWidget] puts it in the
     * placeholder's place. Null if it can't be added (its app isn't installed in that
     * profile, or the profile may not be on home).
     */
    fun beginReAddWidget(pos: ItemPos): PendingWidget? {
        val placed = prefs.workspace.value.items.firstOrNull { it.pos == pos } ?: return null
        val stored = (placed.key as? WorkspaceItem.Unresolved)?.stored as? StoredItem.PendingWidget ?: return null
        val provider = ComponentName.unflattenFromString(stored.provider) ?: return null
        val user = prefs.userFor(stored.userSerial) ?: return null
        if (!mayPlace(user) || widgets.providerInfo(provider, user) == null) return null
        widgets.pending?.let(::cancelAddWidget)
        val id = runCatching { widgets.allocate() }.getOrNull() ?: return null
        return PendingWidget(id, provider, user, placed.span, replaces = pos).also { widgets.pending = it }
    }

    /** Whether [key] is a *Re-add widget* placeholder for [pending]'s provider. */
    private fun isPlaceholderFor(key: WorkspaceItem, pending: PendingWidget): Boolean {
        val stored = (key as? WorkspaceItem.Unresolved)?.stored as? StoredItem.PendingWidget ?: return false
        return ComponentName.unflattenFromString(stored.provider) == pending.provider && prefs.userFor(stored.userSerial) == pending.user
    }

    /** The user backed out of binding or configuring: free the id, place nothing. */
    fun cancelAddWidget(pending: PendingWidget) {
        if (widgets.pending?.appWidgetId == pending.appWidgetId) widgets.pending = null
        widgets.delete(pending.appWidgetId)
    }

    /** Whether the widget at [from] could be moved/resized to cover [span] at [to]. */
    fun canResize(from: ItemPos, to: ItemPos, span: Span): Boolean =
        prefs.workspace.value.resize(from, to, span, grid.value) != null

    fun resizeWidget(from: ItemPos, to: ItemPos, span: Span): Boolean =
        prefs.updateWorkspace { it.resize(from, to, span, grid.value) }

    /**
     * The drawer is starting to open: make sure its suggestion row is current. The ranking
     * this refresh finds is the one the drawer (and dock) keep until it closes: any other
     * refresh while it's open waits for [onDrawerClosed], so its row doesn't reshuffle.
     */
    fun onDrawerOpening() {
        drawerOpen = true
        // If this one is throttled, a refresh still running (say from home showing, or the
        // app list loading at startup) is the drawer's: otherwise its result would be held and
        // the row could stay empty, or stale, until the drawer closes.
        refreshSuggestions(force = false)
        openingRefresh = refreshCount
        viewModelScope.launch(Dispatchers.IO) { developerOptions.value = actions.developerOptionsOn() }
    }

    /** The drawer has closed: a ranking held back while it was open ([onDrawerOpening]) applies now. */
    fun onDrawerClosed() {
        drawerOpen = false
        heldRanking?.let { ranking.value = it }
        heldRanking = null
    }

    /** The widget picker is opening: its *Suggested* section follows the same ranking. */
    fun onWidgetPickerOpening() = refreshSuggestions(force = false)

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

    /**
     * How a placed [item] shows: its real tile if it is available and may be on home,
     * otherwise a placeholder. A placeholder only carries the last known app or shortcut
     * (for its icon and label) when [mayShowLastKnown] allows it, so private space never
     * shows more than a generic placeholder. A folder shows each of its items by the same
     * rules.
     */
    private fun tileFor(
        item: WorkspaceItem,
        span: Span,
        state: AppsState,
        placeable: Map<AppKey, AppEntry>,
        shortcuts: Map<ShortcutKey, PinnedShortcut>,
        known: Map<AppKey, AppEntry>,
    ): Tile {
        val resolved = when (item) {
            is WorkspaceItem.Unresolved -> {
                restoredWidgetTile(item, span, state)?.let { return it }
                val reason = if (item.stored is StoredItem.Opaque) UnavailableReason.Unreadable else UnavailableReason.Hidden
                return Tile.Unavailable(item, reason, spanX = span.x, spanY = span.y)
            }
            is WorkspaceItem.Folder ->
                return Tile.Folder(item, item.children.map { tileFor(it, Span.ONE, state, placeable, shortcuts, known) })
            is WorkspaceItem.Resolved -> item
        }
        val profile = state.profileOf(resolved.user)
        // A profile of unknown kind might be private space: nothing of it is shown.
        val reason = unavailableReason(profile.knownKind(), profile?.paused ?: false)
        val visible = profile != null && mayPlaceOnHome(profile) && !profile.paused
        val lastKnown = mayShowLastKnown(reason)
        return when (resolved) {
            is WorkspaceItem.App -> placeable[resolved.key]?.takeIf { visible }?.let(Tile::App)
                ?: Tile.Unavailable(item, reason, app = known[resolved.key]?.takeIf { lastKnown })
            is WorkspaceItem.Shortcut -> shortcuts[resolved.key]?.takeIf { visible }?.let(Tile::Shortcut)
                ?: Tile.Unavailable(item, reason, shortcut = shortcuts[resolved.key]?.takeIf { lastKnown })
            // Shown even if the system has no provider info for it right now: the host view
            // then shows the system's "couldn't load" view in its area.
            is WorkspaceItem.Widget -> if (visible) {
                Tile.Widget(resolved, widgets.info(resolved.appWidgetId))
            } else {
                Tile.Unavailable(item, reason, spanX = span.x, spanY = span.y)
            }
        }
    }

    /**
     * A *Re-add widget* placeholder for [item], if it is a widget to add again of a personal
     * or work profile here; otherwise null (shown as any unresolved entry: a generic
     * placeholder, which says nothing of private space). [Tile.Unavailable.widget] is its
     * provider if installed there (and the profile isn't paused).
     */
    private fun restoredWidgetTile(item: WorkspaceItem.Unresolved, span: Span, state: AppsState): Tile.Unavailable? {
        val stored = item.stored as? StoredItem.PendingWidget ?: return null
        val user = prefs.userFor(stored.userSerial) ?: return null
        val profile = state.profileOf(user) ?: return null
        if (!mayPlaceOnHome(profile)) return null
        val info = ComponentName.unflattenFromString(stored.provider)
            ?.takeUnless { profile.paused }
            ?.let { widgets.providerInfo(it, user) }
        return Tile.Unavailable(item, UnavailableReason.RestoredWidget, spanX = span.x, spanY = span.y, widget = info)
    }

    /** [apps] that may be shown on the home grid or dock, by key ([mayPlaceOnHome]). */
    private fun placeable(apps: List<AppEntry>): Map<AppKey, AppEntry> =
        apps.filter { mayPlaceOnHome(it.profile) }.associateBy { it.key }

    /**
     * Whether an item of [user] may go on the home grid or dock ([mayPlaceOnHome]): not
     * private space, nor a profile that isn't listed or whose kind is unknown (it might be
     * private space).
     */
    private fun mayPlace(user: UserHandle): Boolean =
        mayPlaceOnHome(repo.state.value.profileOf(user), isMainProfile = user == android.os.Process.myUserHandle())

    /** Hide [app] from suggestions; it disappears from the dock and drawer immediately. */
    fun dontSuggest(app: AppEntry) {
        settings.blockSuggestion(app.packageName)
        refreshSuggestions(force = true)
    }

    /** Let [app] be suggested again after *Don't suggest app* (#128). */
    fun suggestAgain(app: AppEntry) {
        settings.unblockSuggestion(app.packageName)
        refreshSuggestions(force = true)
    }

    /**
     * Hide [app] from the drawer (#120): its package in its profile leaves the drawer's list,
     * suggestions and new-app adds; icons already placed stay. Personal and work apps only,
     * never private space ([mayHide]). False if it can't be hidden.
     */
    fun hideApp(app: AppEntry): Boolean {
        val hidden = hiddenAppOf(app) ?: return false
        settings.hideApp(hidden)
        refreshSuggestions(force = true)
        return true
    }

    /** Show [app] in the drawer again. */
    fun unhideApp(app: AppEntry) {
        val hidden = hiddenAppOf(app) ?: return
        settings.unhideApp(hidden)
        refreshSuggestions(force = true)
    }

    /** Whether [app] may be hidden from the drawer: personal and work apps ([mayHide]). */
    fun canHide(app: AppEntry): Boolean =
        mayHide(repo.state.value.profileOf(app.key.user), isMainProfile = app.isMainProfile) && app.profile != ProfileKind.Private

    private fun hiddenAppOf(app: AppEntry): HiddenApp? {
        if (!canHide(app)) return null
        val serial = runCatching { repo.userSerial(app.key.user) }.getOrDefault(-1L)
        return if (serial >= 0) HiddenApp(app.packageName, serial) else null
    }

    private fun refreshSuggestions(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRefresh < REFRESH_THROTTLE_MS) return
        lastRefresh = now
        val id = ++refreshCount
        viewModelScope.launch(guard) {
            val ranked = withContext(Dispatchers.Default) {
                // As stored, not the resolved set, which may not have caught up with a hide yet.
                // Suggestions are main profile only, so only its entries count.
                val mainSerial = repo.userSerial(android.os.Process.myUserHandle())
                val hidden = settings.hiddenApps.value.mapNotNullTo(HashSet()) { key ->
                    HiddenApp.parse(key)?.takeIf { it.userSerial == mainSerial }?.packageName
                }
                val candidates = suggestionCandidates(repo.apps.value, AppEntry::packageName, AppEntry::isSuggestible) { it.packageName in hidden }
                if (candidates.isEmpty()) return@withContext null
                val nowMillis = System.currentTimeMillis()
                val events = history.events(nowMillis - HISTORY_WINDOW_MS, nowMillis)
                val previousApp = events.lastOrNull { it.packageName in candidates }?.packageName
                predictor.rank(events, candidates, ZonedDateTime.now(), previousApp)
            } ?: return@launch
            // Back on the main thread. While the drawer is open only the refresh it started
            // applies; others wait until it closes. (Hiding an app or *Don't suggest* still
            // take it out at once: those are filtered after the ranking.)
            // An older refresh finishing after a newer one doesn't replace its ranking.
            if (id < appliedRefresh) return@launch
            appliedRefresh = id
            if (drawerOpen && id != openingRefresh) {
                heldRanking = ranked
            } else {
                ranking.value = ranked
                heldRanking = null
            }
        }
    }

    /** Start an app shortcut found by search. False if it didn't start. */
    fun launch(shortcut: SearchShortcut, bounds: android.graphics.Rect?): Boolean {
        if (!actions.launchShortcut(shortcut.shortcut.info, bounds)) return false
        if (mayRecord(shortcut.app.key.user)) history.recordLaunch(shortcut.app.packageName)
        return true
    }

    override fun onCleared() {
        shortcutIndex.stop()
        pinned.stop()
        repo.stop()
    }

    private companion object {
        const val TAG = "LauncherViewModel"
        const val REFRESH_THROTTLE_MS = 20_000L
        // Two weeks: long enough for weekly patterns, short enough that habits can change.
        const val HISTORY_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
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

    /** An app widget; [info] is null if the system doesn't know its provider right now. */
    data class Widget(val item: WorkspaceItem.Widget, val info: AppWidgetProviderInfo?) : Tile {
        override val itemKey: Any get() = item
    }

    /**
     * A folder, with a tile for each of its items in order (each an [App], [Shortcut] or
     * [Unavailable]).
     */
    data class Folder(val folder: WorkspaceItem.Folder, val children: List<Tile>) : Tile {
        override val itemKey: Any get() = FolderKey(folder.id)

        /** Each item's own workspace entry, in order, for drags and menus. */
        val items: List<WorkspaceItem> get() = folder.children
    }

    /**
     * A placed item that can't be shown right now: drawn greyed out, it can be removed, and
     * a tap explains [reason]. [app] or [shortcut] is its last known state, for the icon and
     * label; both are null unless [mayShowLastKnown] allows them (never for private space).
     * [spanX] by [spanY] is the block of home cells it takes.
     */
    data class Unavailable(
        val item: WorkspaceItem,
        val reason: UnavailableReason,
        val app: AppEntry? = null,
        val shortcut: PinnedShortcut? = null,
        val spanX: Int = 1,
        val spanY: Int = 1,
        /** For [UnavailableReason.RestoredWidget]: its provider, if it can be added again now. */
        val widget: AppWidgetProviderInfo? = null,
    ) : Tile {
        override val itemKey: Any get() = item

        /** The last known label, if it may be shown. */
        val label: String? get() = app?.label ?: shortcut?.label
    }
}

/** Compose key of a folder tile: stays the same as its items or name change. */
data class FolderKey(val id: Long)

/** What dropping an item on an icon does once it has been held there ([LauncherViewModel.folderDrop]). */
enum class FolderDrop { Add, Create }

/** A tile on the home grid or in the dock at [pos] (its top-left cell), covering [span]. */
data class PlacedTile(val tile: Tile, val pos: ItemPos, val span: Span = Span.ONE)

/** An app's widget providers, for the picker. [work] marks the work profile's copy. */
data class WidgetGroup(
    val appLabel: String,
    val packageName: String,
    val user: UserHandle,
    val work: Boolean,
    val providers: List<WidgetChoice>,
)

data class WidgetChoice(val info: AppWidgetProviderInfo, val label: String)

/** A dock slot: a pinned item, a suggestion filling an empty slot, or nothing. */
data class DockSlot(val pos: ItemPos, val tile: Tile?, val pinned: Boolean)

/** A pinned shortcut that didn't launch, with the app's own reason ([appMessage]) if it gave one. */
data class ShortcutUnavailable(val appMessage: String?)

/** A *Remove* that can still be undone ([LauncherViewModel.undo]); [id] tells one from the next. */
class RemovalUndo internal constructor(val id: Long, internal val removal: Removal<WorkspaceItem>)

/**
 * A *Remove* undone ([LauncherViewModel.undoRemoval]).
 *
 * @param page the home page it went back to (to show), or -1 for the dock.
 * @param someShortcutsDropped whether shortcuts that couldn't be pinned again were left out (#164).
 */
data class UndoneRemoval(val page: Int, val someShortcutsDropped: Boolean = false)
