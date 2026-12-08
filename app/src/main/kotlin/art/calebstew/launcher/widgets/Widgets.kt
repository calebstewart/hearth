package art.calebstew.launcher.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Bundle
import android.os.UserHandle
import android.util.Log
import android.util.SizeF
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.Span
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

    private val _providersChanged = MutableStateFlow(0)

    /** Bumped when installed widget providers change (an app with widgets installed, updated or removed). */
    val providersChanged: StateFlow<Int> = _providersChanged.asStateFlow()

    private val host = object : AppWidgetHost(appContext, HOST_ID) {
        override fun onProvidersChanged() {
            super.onProvidersChanged()
            _providersChanged.value++
        }
    }

    /**
     * A widget being added from the picker: its id is allocated, and it is waiting for the
     * bind permission dialog or its configuration activity. Kept here rather than in the
     * home screen's view model so it survives the activity being recreated meanwhile (the
     * result is delivered to the new one). Lost with the process, and then freed as an
     * orphan on the next start.
     */
    @Volatile var pending: PendingWidget? = null

    /**
     * Ids allocated by the pin confirmation sheet (AddShortcutActivity) and waiting for the
     * bind permission dialog. The home screen may start meanwhile (Home pressed while the
     * dialog shows), and its orphan sweep must not free them.
     */
    val pinning: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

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

    fun allocate(): Int = host.allocateAppWidgetId()

    fun delete(appWidgetId: Int) {
        runCatching { host.deleteAppWidgetId(appWidgetId) }.onFailure { Log.w(TAG, "deleting widget $appWidgetId failed", it) }
    }

    /**
     * Free every id this host holds that isn't in [placed]: widgets whose placement was
     * lost (a crash between allocating and placing, a layout that didn't load, a profile
     * that was removed). Without this the provider keeps updating widgets nobody shows.
     */
    fun deleteOrphans(placed: Set<Int>) {
        val held = runCatching { host.appWidgetIds }.getOrNull() ?: return
        val keep = placed + listOfNotNull(pending?.appWidgetId) + pinning
        held.filterNot { it in keep }.forEach {
            Log.i(TAG, "freeing orphaned widget $it")
            delete(it)
        }
    }

    /** The provider a widget is bound to, or null if it isn't bound (or its app is gone). */
    fun info(appWidgetId: Int): AppWidgetProviderInfo? = runCatching { manager.getAppWidgetInfo(appWidgetId) }.getOrNull()

    /** Widget providers installed in [user]'s profile. */
    fun providers(user: UserHandle): List<AppWidgetProviderInfo> =
        runCatching { manager.getInstalledProvidersForProfile(user) }.getOrDefault(emptyList())

    /** A view showing [appWidgetId]. Creating it again for the same id replaces the old one in the host. */
    fun createView(context: Context, appWidgetId: Int, info: AppWidgetProviderInfo?): AppWidgetHostView =
        host.createView(context, appWidgetId, info)

    /** Where the configure / reconfigure activity is started from (it may live in another profile). */
    fun startConfigure(activity: android.app.Activity, appWidgetId: Int, requestCode: Int) {
        host.startAppWidgetConfigureActivityForResult(activity, appWidgetId, 0, requestCode, null)
    }

    companion object {
        private const val TAG = "Widgets"

        /** Identifies Hearth's host to the system; widget ids are allocated per host id. */
        private const val HOST_ID = 0x4ea7

        private const val ESTIMATED_CHROME_DP = 380f

        @Volatile private var instance: Widgets? = null

        fun get(context: Context): Widgets =
            instance ?: synchronized(this) { instance ?: Widgets(context).also { instance = it } }
    }
}

/** A widget allocated for [info] that will be placed at [span] once bound (and configured). */
class PendingWidget(val appWidgetId: Int, val info: AppWidgetProviderInfo, val span: Span)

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
