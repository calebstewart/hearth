package art.calebstew.launcher.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.util.SizeF
import androidx.core.content.edit
import androidx.core.os.BundleCompat
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridCells
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.InFlightWidgets
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.MeasuredCell
import art.calebstew.launcher.data.SavedWidgetAdd
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WidgetIds
import art.calebstew.launcher.data.WidgetSizeSpec
import art.calebstew.launcher.data.WidgetSizing
import art.calebstew.launcher.ui.LANDSCAPE_SIDE_FRACTION
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Hearth's app widget host: allocates, binds and frees widget ids, and creates the views
 * that show them. One per process ([get]), shared by the home screen and the pin
 * confirmation sheet.
 *
 * The host only receives updates while listening: [startListening] when the home screen
 * starts, [stopListening] when it stops (as Launcher3 does), so widgets don't keep pushing
 * updates to a launcher nobody can see.
 */
class Widgets private constructor(context: Context) {
    private val appContext = context.applicationContext
    val manager: AppWidgetManager = AppWidgetManager.getInstance(appContext)
    private val userManager = appContext.getSystemService(UserManager::class.java)

    /** Adds in progress (see [markInFlight]); kept apart from the layout's prefs. */
    private val prefs = appContext.getSharedPreferences("widget_host", Context.MODE_PRIVATE)

    private val _providersChanged = MutableStateFlow(0)

    /** Bumped when installed widget providers change (an app with widgets installed, updated or removed). */
    val providersChanged: StateFlow<Int> = _providersChanged.asStateFlow()

    private inner class Host : AppWidgetHost(appContext, HOST_ID) {
        override fun onProvidersChanged() {
            super.onProvidersChanged()
            _providersChanged.value++
        }

        /** Forget every view: the host stops updating them, and stops holding on to them. */
        fun forgetViews() = clearViews()
    }

    private val host = Host()

    /**
     * A widget being added from the picker: its id is allocated, and it is waiting for the
     * bind permission dialog or its configuration activity. Kept here rather than in the
     * home screen's view model so it survives the activity being recreated meanwhile (the
     * result is delivered to the new one). The home activity also saves it with its state
     * ([save], [restore]), so the add can finish if the process is killed meanwhile.
     */
    @Volatile var pending: PendingWidget? = null

    private val _measured = MutableStateFlow(
        MeasuredCells(
            portrait = MeasuredCell.decode(prefs.getString(KEY_CELL_PORTRAIT, null)),
            landscape = MeasuredCell.decode(prefs.getString(KEY_CELL_LANDSCAPE, null)),
        ),
    )

    /**
     * The home grid's cells as last laid out in each orientation. Kept with the host's
     * prefs, so the sizes widgets are told (see [gridCells]) don't go back to an estimate,
     * and get sent again, each time the process starts.
     */
    val measured: StateFlow<MeasuredCells> = _measured.asStateFlow()

    /** The home grid was laid out with cells of [cell] for [grid], in landscape or not. Set by the home screen. */
    fun onCellMeasured(grid: GridSize, cell: CellSize, landscape: Boolean) {
        val (long, short) = displaySidesDp()
        val next = MeasuredCell(grid, cell, long, short)
        val current = _measured.value
        if ((if (landscape) current.landscape else current.portrait) == next) return
        _measured.value = if (landscape) current.copy(landscape = next) else current.copy(portrait = next)
        prefs.edit { putString(if (landscape) KEY_CELL_LANDSCAPE else KEY_CELL_PORTRAIT, next.encode()) }
    }

    /**
     * The home grid's cells for [grid] in both orientations: as last laid out in each, or
     * estimated from the display size for an orientation home hasn't been laid out in with
     * that grid size and display size (landscape, when home never rotates; the other
     * orientation after a display size or density change).
     */
    fun gridCells(grid: GridSize, measured: MeasuredCells = this.measured.value): GridCells {
        val (long, short) = displaySidesDp()
        val estimate = WidgetSizing.estimateCells(long.toFloat(), short.toFloat(), grid, landscapeGridFraction = 1f - LANDSCAPE_SIDE_FRACTION)
        return GridCells(
            portrait = measured.portrait?.takeIf { it.matches(grid, long, short) }?.cell ?: estimate.portrait,
            landscape = measured.landscape?.takeIf { it.matches(grid, long, short) }?.cell ?: estimate.landscape,
        )
    }

    /**
     * The display's long and short sides in dp: the whole display (this app targets Android
     * 15+, so it includes the system bars), the same whichever way the device is held.
     */
    private fun displaySidesDp(): Pair<Int, Int> {
        val config = appContext.resources.configuration
        return maxOf(config.screenWidthDp, config.screenHeightDp) to minOf(config.screenWidthDp, config.screenHeightDp)
    }

    /**
     * The home grid's portrait cell size for [grid], which new widgets' spans are worked
     * out from: a widget added in landscape, whose cells are wide and short, gets the same
     * span as in portrait.
     */
    fun cellSize(grid: GridSize): CellSize = gridCells(grid).portrait

    /**
     * Tell [appWidgetId], shown at [span], its size in portrait and landscape ([sizeOptions]),
     * unless it already has those sizes: as in Launcher3, the options are sent only when
     * they change (a resize, another grid size, a new display size), not on every rotation
     * or recomposition. Runs on [sizeDispatcher], one at a time and in the order called, so
     * an older report can't overwrite a newer one (as Launcher3's single helper thread).
     */
    suspend fun reportSize(appWidgetId: Int, span: Span, cells: GridCells) {
        val options = sizeOptions(span, cells)
        withContext(sizeDispatcher) {
            runCatching {
                if (!sameSizes(manager.getAppWidgetOptions(appWidgetId), options)) {
                    manager.updateAppWidgetOptions(appWidgetId, options)
                }
            }.onFailure {
                // The system server can refuse (e.g. the widget was just deleted); nothing to do.
                Log.w(TAG, "updating the size of widget $appWidgetId failed", it)
            }
        }
    }

    /** Where [reportSize] talks to the system server: off the main thread, one at a time. */
    private val sizeDispatcher = Dispatchers.IO.limitedParallelism(1)

    private fun sameSizes(a: Bundle?, b: Bundle): Boolean {
        a ?: return false
        val keys = listOf(
            AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
            AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
        )
        return keys.all { a.getInt(it, -1) == b.getInt(it, -2) } &&
            BundleCompat.getParcelableArrayList(a, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java) ==
            BundleCompat.getParcelableArrayList(b, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
    }

    /** Pixels per dp on this display. */
    val density: Float get() = appContext.resources.displayMetrics.density

    fun startListening() {
        // Throws if the system server is unhappy (e.g. during a user switch); widgets just
        // won't update until the next start.
        runCatching { host.startListening() }.onFailure { Log.w(TAG, "startListening failed", it) }
    }

    fun stopListening() {
        runCatching { host.stopListening() }.onFailure { Log.w(TAG, "stopListening failed", it) }
    }

    /**
     * Allocate an id for a new widget, recorded as in flight ([markInFlight]) so no orphan
     * sweep frees it before it is placed. End with [finishedInFlight] once it is placed, or
     * [delete] if it isn't.
     */
    @Synchronized
    fun allocate(): Int = host.allocateAppWidgetId().also(::markInFlight)

    /** Free [appWidgetId]: its widget goes, and so does any add of it in progress. */
    fun delete(appWidgetId: Int) {
        runCatching { host.deleteAppWidgetId(appWidgetId) }.onFailure { Log.w(TAG, "deleting widget $appWidgetId failed", it) }
        synchronized(hostViews) { hostViews.remove(appWidgetId) }
        finishedInFlight(appWidgetId)
    }

    // Adds in progress. Stored rather than only held in memory: the orphan sweep can run in
    // a new process before the activity that owns the add is recreated (Home pressed while
    // the pin sheet's bind dialog shows, then the process killed).

    @Synchronized
    private fun markInFlight(appWidgetId: Int) {
        val now = System.currentTimeMillis()
        // Written straight away: the process may be killed while the dialog shows.
        prefs.edit(commit = true) { putString(KEY_IN_FLIGHT, InFlightWidgets.encode(inFlight() + (appWidgetId to now))) }
    }

    /** The add of [appWidgetId] is over: it is placed (or freed). */
    @Synchronized
    fun finishedInFlight(appWidgetId: Int) {
        val current = inFlight()
        if (appWidgetId in current) prefs.edit { putString(KEY_IN_FLIGHT, InFlightWidgets.encode(current - appWidgetId)) }
    }

    private fun inFlight(): Map<Int, Long> = InFlightWidgets.decode(prefs.getString(KEY_IN_FLIGHT, null))

    /** Ids of adds in progress, which the layout doesn't hold yet. */
    fun inFlightIds(): Set<Int> = inFlight().keys

    /**
     * Free every id this host holds that isn't in [placed] and isn't being added: widgets
     * whose placement was lost (a crash between allocating and placing, a layout that didn't
     * load, a profile that was removed, an add abandoned long ago). Without this the
     * provider keeps updating widgets nobody shows.
     */
    @Synchronized
    fun deleteOrphans(placed: Set<Int>) {
        val held = runCatching { host.appWidgetIds }.getOrNull() ?: return
        // The picker's add in memory is recorded as in flight too; this is belt and braces.
        val referenced = placed + listOfNotNull(pending?.appWidgetId)
        val inFlight = inFlight()
        val sweep = WidgetIds.sweep(held.toList(), referenced, inFlight, System.currentTimeMillis())
        sweep.free.forEach {
            Log.i(TAG, "freeing orphaned widget $it")
            delete(it)
        }
        if (sweep.forget.isNotEmpty()) prefs.edit { putString(KEY_IN_FLIGHT, InFlightWidgets.encode(inFlight() - sweep.forget)) }
    }

    /** The provider a widget is bound to, or null if it isn't bound (or its app is gone). */
    fun info(appWidgetId: Int): AppWidgetProviderInfo? = runCatching { manager.getAppWidgetInfo(appWidgetId) }.getOrNull()

    /** [provider] as installed in [user]'s profile, or null if it isn't (its app isn't installed there). */
    fun providerInfo(provider: ComponentName, user: UserHandle): AppWidgetProviderInfo? = runCatching {
        manager.getInstalledProvidersForPackage(provider.packageName, user).firstOrNull { it.provider == provider }
    }.getOrNull()

    /** Widget providers installed in [user]'s profile. */
    fun providers(user: UserHandle): List<AppWidgetProviderInfo> =
        runCatching { manager.getInstalledProvidersForProfile(user) }.getOrDefault(emptyList())

    // Views. The system's host keeps the last view created for each id (to send it updates)
    // until the id is deleted or its views are cleared, and through it the context it was
    // created with. These are the same views, so that an activity's views can be let go.

    /** Views made by [createView] that the host still holds, by id. */
    private val hostViews = HashMap<Int, AppWidgetHostView>()

    /**
     * A view showing [appWidgetId], created with [context] (the activity showing it).
     * Creating one again for the same id replaces the old one in the host.
     */
    fun createView(context: Context, appWidgetId: Int, info: AppWidgetProviderInfo?): AppWidgetHostView =
        host.createView(context, appWidgetId, info).also { synchronized(hostViews) { hostViews[appWidgetId] = it } }

    /**
     * [views] are no longer shown and won't be again (their widgets left the home screen, or
     * the activity showing them is going away). Those the host still holds are let go, so
     * they don't keep the activity alive: when no other view is held, the host's views are
     * all cleared; otherwise the host is given a stand-in for each of those ids, made with
     * the application context, which the next real view of it replaces.
     */
    fun releaseViews(views: Collection<AppWidgetHostView>) {
        val released = synchronized(hostViews) {
            val ids = views.mapNotNull { view -> view.appWidgetId.takeIf { hostViews[it] === view } }
            if (ids.isEmpty()) return
            ids.forEach(hostViews::remove)
            if (hostViews.isEmpty()) {
                // Also drops any stand-ins. Released together, so a whole home screen going
                // (activity recreated) doesn't first inflate a stand-in for all but one widget.
                runCatching { host.forgetViews() }.onFailure { Log.w(TAG, "clearing views failed", it) }
                return
            }
            ids
        }
        // Only for ids still allocated: a deleted id is already gone from the host.
        val held = runCatching { host.appWidgetIds }.getOrNull()?.toSet() ?: return
        for (id in released) {
            if (id !in held) continue
            // Not recorded in hostViews: a stand-in has nothing to release.
            runCatching { host.createView(appContext, id, info(id)) }.onFailure { Log.w(TAG, "parking widget $id failed", it) }
        }
    }

    /** Where the configure / reconfigure activity is started from (it may live in another profile). */
    fun startConfigure(activity: android.app.Activity, appWidgetId: Int, requestCode: Int) {
        host.startAppWidgetConfigureActivityForResult(activity, appWidgetId, 0, requestCode, null)
    }

    // The picker's add, saved with the home activity's state.

    /** Save [pending] in [state] (nothing if it is null). */
    fun save(pending: PendingWidget?, state: Bundle) {
        pending ?: return
        val serial = runCatching { userManager.getSerialNumberForUser(pending.user) }.getOrDefault(-1L)
        state.putInt(KEY_ID, pending.appWidgetId)
        state.putString(KEY_PROVIDER, pending.provider.flattenToString())
        state.putLong(KEY_USER, serial)
        state.putInt(KEY_SPAN_X, pending.span.x)
        state.putInt(KEY_SPAN_Y, pending.span.y)
        pending.target?.let {
            state.putInt(KEY_TARGET_PAGE, it.page)
            state.putInt(KEY_TARGET_X, it.x)
            state.putInt(KEY_TARGET_Y, it.y)
        }
        pending.replaces?.let { pos ->
            state.putInt(KEY_REPLACES_PAGE, pos.page)
            state.putInt(KEY_REPLACES_X, pos.x)
            state.putInt(KEY_REPLACES_Y, pos.y)
        }
    }

    /** The add saved in [state] by [save], or null if there is none (or its profile is gone). */
    fun restore(state: Bundle?): PendingWidget? {
        state ?: return null
        val saved = SavedWidgetAdd.of(
            appWidgetId = state.getInt(KEY_ID),
            provider = state.getString(KEY_PROVIDER),
            userSerial = state.getLong(KEY_USER, -1L),
            spanX = state.getInt(KEY_SPAN_X),
            spanY = state.getInt(KEY_SPAN_Y),
            targetPage = state.getInt(KEY_TARGET_PAGE, -1),
            targetX = state.getInt(KEY_TARGET_X, -1),
            targetY = state.getInt(KEY_TARGET_Y, -1),
        ) ?: return null
        val provider = ComponentName.unflattenFromString(saved.provider) ?: return null
        val user = runCatching { userManager.getUserForSerialNumber(saved.userSerial) }.getOrNull() ?: return null
        val replaces = if (state.containsKey(KEY_REPLACES_X)) {
            ItemPos(Container.Home, state.getInt(KEY_REPLACES_X), state.getInt(KEY_REPLACES_Y), state.getInt(KEY_REPLACES_PAGE))
        } else {
            null
        }
        return PendingWidget(saved.appWidgetId, provider, user, saved.span, saved.target, replaces)
    }

    companion object {
        private const val TAG = "Widgets"

        /** Identifies Hearth's host to the system; widget ids are allocated per host id. */
        private const val HOST_ID = 0x4ea7

        private const val KEY_CELL_PORTRAIT = "cell.portrait"
        private const val KEY_CELL_LANDSCAPE = "cell.landscape"

        private const val KEY_IN_FLIGHT = "in_flight"
        private const val KEY_ID = "pendingWidget.id"
        private const val KEY_PROVIDER = "pendingWidget.provider"
        private const val KEY_USER = "pendingWidget.user"
        private const val KEY_SPAN_X = "pendingWidget.spanX"
        private const val KEY_SPAN_Y = "pendingWidget.spanY"
        private const val KEY_TARGET_PAGE = "pendingWidget.targetPage"
        private const val KEY_TARGET_X = "pendingWidget.targetX"
        private const val KEY_TARGET_Y = "pendingWidget.targetY"
        private const val KEY_REPLACES_PAGE = "pendingWidget.replacesPage"
        private const val KEY_REPLACES_X = "pendingWidget.replacesX"
        private const val KEY_REPLACES_Y = "pendingWidget.replacesY"

        @Volatile private var instance: Widgets? = null

        fun get(context: Context): Widgets =
            instance ?: synchronized(this) { instance ?: Widgets(context).also { instance = it } }
    }
}

/**
 * A widget allocated for [provider] in [user]'s profile that will be placed at [span] once
 * bound (and configured): near [target] (its top-left home cell) if it was dragged out of
 * the picker, otherwise in the first home area it fits. [replaces] is the home position of
 * the *Re-add widget* placeholder it takes the place of, if it is one being added again.
 */
data class PendingWidget(
    val appWidgetId: Int,
    val provider: ComponentName,
    val user: UserHandle,
    val span: Span,
    val target: ItemPos? = null,
    val replaces: ItemPos? = null,
)

/** The provider's size rules in dp. Provider sizes are in px for the current display. */
fun AppWidgetProviderInfo.sizeSpec(density: Float): WidgetSizeSpec = WidgetSizeSpec(
    minWidthDp = minWidth / density,
    minHeightDp = minHeight / density,
    minResizeWidthDp = minResizeWidth / density,
    minResizeHeightDp = minResizeHeight / density,
    maxResizeWidthDp = maxResizeWidth / density,
    maxResizeHeightDp = maxResizeHeight / density,
    targetCellWidth = targetCellWidth,
    targetCellHeight = targetCellHeight,
    resizeHorizontal = resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0,
    resizeVertical = resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0,
)

/** Whether the provider must be configured before it is placed (Android 12+ lets it opt out). */
val AppWidgetProviderInfo.needsConfiguration: Boolean
    get() = configure != null && widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL == 0

/** Whether the widget can be configured again after placing ("Widget settings"). */
val AppWidgetProviderInfo.isReconfigurable: Boolean
    get() = configure != null && widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0

/** The home grid's cells as last laid out in portrait and in landscape (null if not yet). */
data class MeasuredCells(val portrait: MeasuredCell?, val landscape: MeasuredCell?)

/**
 * The widget's sizes for [span] in portrait and landscape, as the options a provider reads
 * (sizes in dp): `OPTION_APPWIDGET_SIZES` and the legacy min/max width and height.
 *
 * These are the only size options Hearth sends (at bind and through [Widgets.reportSize]);
 * it doesn't call `AppWidgetHostView.updateAppWidgetSize`, which would replace them with
 * the size of the current orientation alone. The host view still picks among a widget's
 * size-mapped `RemoteViews` by its actual laid-out size.
 */
fun sizeOptions(span: Span, cells: GridCells): Bundle {
    val reported = WidgetSizing.reportedSizes(span, cells)
    return Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, reported.minWidth)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, reported.minHeight)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, reported.maxWidth)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, reported.maxHeight)
        putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, reported.sizes.mapTo(ArrayList()) { (w, h) -> SizeF(w, h) })
    }
}
