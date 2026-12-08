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
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.InFlightWidgets
import art.calebstew.launcher.data.SavedWidgetAdd
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WidgetIds
import art.calebstew.launcher.data.WidgetSizeSpec
import art.calebstew.launcher.data.WidgetSizing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    /** The home grid's cell size as last laid out, for that grid size. Set by the home screen. */
    @Volatile var measuredCell: Pair<GridSize, CellSize>? = null

    /**
     * The home grid's cell size for [grid]: as last laid out, or an estimate from the
     * screen size before the home screen has been laid out (or for another grid size).
     */
    fun cellSize(grid: GridSize): CellSize {
        measuredCell?.takeIf { it.first == grid }?.let { return it.second }
        val metrics = appContext.resources.configuration
        // Portrait, like the measured cells (home only reports its portrait layout), so a
        // widget added before home has been laid out in portrait gets its portrait span.
        val width = minOf(metrics.screenWidthDp, metrics.screenHeightDp).toFloat()
        val height = maxOf(metrics.screenWidthDp, metrics.screenHeightDp).toFloat()
        // Roughly what At a Glance, the dock, the search pill and system bars leave over.
        val gridHeight = maxOf(height - ESTIMATED_CHROME_DP, height / 2)
        return CellSize((width - 16f) / grid.homeColumns, gridHeight / grid.homeRows)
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
        ) ?: return null
        val provider = ComponentName.unflattenFromString(saved.provider) ?: return null
        val user = runCatching { userManager.getUserForSerialNumber(saved.userSerial) }.getOrNull() ?: return null
        return PendingWidget(saved.appWidgetId, provider, user, saved.span)
    }

    companion object {
        private const val TAG = "Widgets"

        /** Identifies Hearth's host to the system; widget ids are allocated per host id. */
        private const val HOST_ID = 0x4ea7

        private const val ESTIMATED_CHROME_DP = 380f

        private const val KEY_IN_FLIGHT = "in_flight"
        private const val KEY_ID = "pendingWidget.id"
        private const val KEY_PROVIDER = "pendingWidget.provider"
        private const val KEY_USER = "pendingWidget.user"
        private const val KEY_SPAN_X = "pendingWidget.spanX"
        private const val KEY_SPAN_Y = "pendingWidget.spanY"

        @Volatile private var instance: Widgets? = null

        fun get(context: Context): Widgets =
            instance ?: synchronized(this) { instance ?: Widgets(context).also { instance = it } }
    }
}

/** A widget allocated for [provider] in [user]'s profile that will be placed at [span] once bound (and configured). */
data class PendingWidget(val appWidgetId: Int, val provider: ComponentName, val user: UserHandle, val span: Span)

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

/** The widget's size for [span], as the options a provider reads (sizes in dp). */
fun sizeOptions(span: Span, cell: CellSize): Bundle {
    val (w, h) = WidgetSizing.contentSize(span, cell)
    return Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h.toInt())
        putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w, h)))
    }
}

/** Tell the widget the size it is shown at, so it can pick a layout (Android 12+ responsive layouts). */
fun AppWidgetHostView.updateSize(span: Span, cell: CellSize) {
    val (w, h) = WidgetSizing.contentSize(span, cell)
    try {
        updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
    } catch (e: RuntimeException) {
        // The system server can refuse (e.g. the widget was just deleted); nothing to do.
        Log.w("Widgets", "updating the size of widget $appWidgetId failed", e)
    }
}
