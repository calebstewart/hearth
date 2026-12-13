package art.calebstew.launcher.ui

import android.app.Activity
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.view.drawToBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.Edge
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.SpanReportThrottle
import art.calebstew.launcher.data.WidgetSizeSpec
import art.calebstew.launcher.data.WidgetSizing
import art.calebstew.launcher.widgets.Widgets
import art.calebstew.launcher.widgets.isReconfigurable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/** Gap kept around a widget inside its cells, on each side. */
val WidgetInset = (WidgetSizing.PADDING_DP / 2).dp

private val WidgetCorner = RoundedCornerShape(16.dp)

/** Request code for a placed widget's "Widget settings" (result ignored). */
const val REQUEST_RECONFIGURE_WIDGET = 0x4ea8

/**
 * Home screen state for widgets: their host views, kept for as long as the home screen is
 * shown, and which widget (if any) is long-pressed or selected ([selection]).
 *
 * Views are cached by widget id so a widget keeps its view (and its scroll position, and
 * doesn't flash) when it moves to another cell or page, which recreates its composable.
 * A view is released ([Widgets.releaseViews]) once its widget is no longer shown ([retain])
 * and when the home screen goes ([clear]), so neither this cache nor the widget host keeps
 * views, and through them the activity, that won't be shown again.
 */
@Stable
class WidgetUi(private val widgets: Widgets) {
    /** Each widget's view, with the context it was made with. */
    private val views = HashMap<Int, Pair<Context, AppWidgetHostView>>()

    /** The long-pressed or selected widget (resize handles and menu), if any. */
    var selection by mutableStateOf<WidgetSelection>(WidgetSelection.None)

    /** Ends resize mode and closes the menu. */
    fun deselect() {
        selection = WidgetSelection.None
        resize = null
    }

    /**
     * The widget being resized, shown (and its provider told it is) at the proposed size
     * rather than its own: while a handle is dragged, and once the resize is applied, until
     * the layout has it at that size ([settled]). Changes only when the proposal snaps to
     * other cells, not on every pointer move.
     */
    var resize by mutableStateOf<WidgetResize?>(null)
        private set

    /** The resize of [appWidgetId] in progress, if it is the one being resized. */
    fun resizing(appWidgetId: Int?): WidgetResize? = resize?.takeIf { appWidgetId != null && it.appWidgetId == appWidgetId }

    /** [appWidgetId], at [pos] covering [span], is proposed to go to [to] covering [toSpan]. */
    fun propose(appWidgetId: Int, pos: ItemPos, span: Span, to: ItemPos, toSpan: Span) {
        resize = if (to == pos && toSpan == span) null else WidgetResize(appWidgetId, to, toSpan)
    }

    /**
     * The handle of [appWidgetId] (at [pos] covering [span]) was let go: the last proposal
     * is applied with [apply] ([WidgetSizing.finishResize]). Applied, the widget stays at its
     * new size until the layout has it there; refused or unchanged, it goes back to its own
     * size, and its provider is told that size again.
     */
    fun finishResize(appWidgetId: Int, pos: ItemPos, span: Span, apply: (ItemPos, Span) -> Boolean) {
        val proposed = resizing(appWidgetId)?.let { it.pos to it.span } ?: (pos to span)
        val shown = WidgetSizing.finishResize(pos, span, proposed, apply)
        resize = if (shown != (pos to span)) WidgetResize(appWidgetId, shown.first, shown.second, appliedFrom = pos to span) else null
    }

    /** The resize of [appWidgetId] was cut short (its gesture cancelled): back to its own size. */
    fun cancelResize(appWidgetId: Int) {
        if (resize?.let { it.appWidgetId == appWidgetId && !it.applied } == true) resize = null
    }

    /**
     * The layout has [appWidgetId] at [pos] covering [span]: an applied resize is done as soon
     * as the layout no longer has the widget where it was before. Usually that's the applied
     * size; if something else moved or resized it meanwhile, the layout's own wins, rather than
     * the widget staying (and its provider being told it is) at a size it doesn't have.
     */
    fun settled(appWidgetId: Int, pos: ItemPos, span: Span) {
        if (resizing(appWidgetId)?.appliedFrom?.let { it != (pos to span) } == true) resize = null
    }

    /** The selected widget's frame, with room for its handles, while shown. */
    internal var frameArea: LayoutCoordinates? = null

    /** The selected widget's menu, while shown. */
    internal var menuArea: LayoutCoordinates? = null

    /**
     * Whether a widget was long-pressed or selected when the last finger went down (before
     * that touch deselected it): that touch was for the widget, not the wallpaper.
     */
    var selectedAtDown = false
        private set

    /**
     * A finger went down at [root] (root coordinates): anywhere but the selected widget, its
     * handles and its menu deselects it, as on Pixel.
     */
    fun onDown(root: Offset) {
        selectedAtDown = selection != WidgetSelection.None
        if (selection !is WidgetSelection.Selected) return
        val inside = listOf(frameArea, menuArea).any { c -> c != null && c.isAttached && root in c.boundsInRoot() }
        if (!inside) deselect()
    }

    /** The view of [appWidgetId], made with [context] (the activity's). */
    fun view(context: Context, appWidgetId: Int, info: AppWidgetProviderInfo?): AppWidgetHostView {
        // A cached view made with another context (shouldn't happen: this lives as long as
        // the activity's composition) would keep that context and its resources.
        views[appWidgetId]?.takeIf { it.first !== context }?.let { (_, stale) ->
            views.remove(appWidgetId)
            stale.detach()
            widgets.releaseViews(listOf(stale))
        }
        val view = views.getOrPut(appWidgetId) { context to widgets.createView(context, appWidgetId, info) }.second
        // A moved widget's old composable may not have released the view yet.
        view.detach()
        return view
    }

    /** Release the views of widgets no longer shown: removed, or now shown as placeholders. */
    fun retain(ids: Set<Int>) {
        val gone = views.filterKeys { it !in ids }.values.map { it.second }
        views.keys.retainAll(ids)
        widgets.releaseViews(gone)
        selection = selection.retain(ids)
        if (resize?.let { it.appWidgetId !in ids } == true) resize = null
    }

    /** Release every view: the home screen is going (its activity is destroyed or recreated). */
    fun clear() {
        val all = views.values.map { it.second }
        views.clear()
        widgets.releaseViews(all)
    }

    /**
     * Bumped when every view is remade ([onAppearance]); [WidgetTile] makes a new view
     * when it changes.
     */
    var generation by mutableIntStateOf(0)
        private set

    private var appearance: WidgetAppearance? = null

    /**
     * The activity's configuration now has [uiMode] (dark theme) and [densityDpi]. The
     * activity handles those changes itself rather than being recreated, so widget views
     * inflated before would keep the old theme's colours and the old density's resources:
     * as in Launcher3, they are released and made again, and the host gives the new views
     * the widgets' current `RemoteViews`, inflated for the new configuration.
     */
    fun onAppearance(uiMode: Int, densityDpi: Int) {
        val next = WidgetAppearance(uiMode, densityDpi)
        val previous = appearance
        appearance = next
        if (previous == null || previous == next) return
        clear()
        deselect()
        generation++
    }

    private data class WidgetAppearance(val uiMode: Int, val densityDpi: Int)

    private fun View.detach() {
        (parent as? ViewGroup)?.removeView(this)
    }
}

/**
 * Widget [appWidgetId] shown at [pos] covering [span] while it is resized: proposed, or
 * applied over the position and span [appliedFrom] but not yet in the layout.
 */
@Immutable
data class WidgetResize(val appWidgetId: Int, val pos: ItemPos, val span: Span, val appliedFrom: Pair<ItemPos, Span>? = null) {
    val applied: Boolean get() = appliedFrom != null
}

val LocalWidgetUi = staticCompositionLocalOf<WidgetUi> { error("No WidgetUi provided") }

/**
 * Lays out the home item at [pos] covering [span] (the cells it's drawn on: [WidgetSizing.shownSpan])
 * on a grid of [cellW] by [cellH] cells. The widget being resized ([WidgetUi.resize]) is laid
 * out at its proposed size instead, so its view resizes live, and drawn over its neighbours,
 * which stay where they are until the resize is applied.
 */
internal fun Modifier.homeTile(ui: WidgetUi, appWidgetId: Int?, pos: ItemPos, span: Span, grid: GridSize, cellW: Dp, cellH: Dp): Modifier {
    val resizing = ui.resizing(appWidgetId)
    val at = resizing?.pos ?: pos
    val shown = WidgetSizing.shownSpan(at, resizing?.span ?: span, grid)
    return zIndex(if (resizing != null) 1f else 0f)
        .offset(cellW * at.x, cellH * at.y)
        .size(cellW * shown.x, cellH * shown.y)
}

/**
 * Tells a widget its size as [span] gives it (the layout's span, or a resize's proposal),
 * calling [report] whenever it changes, throttled by [throttle] on [now]'s clock. A report
 * waiting out the throttle is dropped for a newer span.
 */
internal suspend fun reportSpans(span: () -> Span, throttle: SpanReportThrottle, now: () -> Long, report: suspend (Span) -> Unit) {
    snapshotFlow(span).collectLatest { s ->
        val wait = throttle.waitFor(s, now()) ?: return@collectLatest
        if (wait > 0) delay(wait)
        // Recorded first: a newer span may cancel this while the report is under way.
        throttle.sent(s, now())
        report(s)
    }
}

/** At most one size report every this many ms while a widget is resized live. */
private const val LIVE_REPORT_INTERVAL_MS = 150L

/**
 * For the home screen's root, whose coordinates [coordinates] gives: a touch anywhere but
 * the selected widget, its handles and its menu deselects it ([WidgetUi.onDown]). Watched
 * before anything else sees the touch, and not consumed: the touch still does whatever it
 * would have.
 */
internal fun Modifier.deselectsWidgetElsewhere(ui: WidgetUi, coordinates: () -> LayoutCoordinates?): Modifier =
    pointerInput(ui) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            coordinates()?.takeIf { it.isAttached }?.let { ui.onDown(it.localToRoot(down.position)) }
        }
    }

/**
 * A placed widget at [pos], covering [span] cells of [cell] size.
 *
 * The widget's own views get taps and scrolls. A long-press (holding still for the
 * long-press timeout) is the launcher's, as in Launcher3: it's watched for in the *Initial*
 * pass, before the widget's view sees the events, and once it fires every later event is
 * consumed there, so the widget only gets a cancel. As on Pixel, the long-press lifts the
 * widget: moving on drags it, like an icon; letting go without moving selects it, showing
 * its resize handles and menu ([WidgetSelectionFrame]).
 *
 * For accessibility services, moving, resizing, its settings and removing it are custom
 * actions.
 */
@Composable
fun WidgetTile(
    tile: Tile.Widget,
    pos: ItemPos,
    span: Span,
    cell: CellSize,
    vm: LauncherViewModel,
    hidden: Boolean,
) {
    val ui = LocalWidgetUi.current
    val drag = LocalDragController.current
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val id = tile.item.appWidgetId
    val info = tile.info
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hostView = remember { arrayOfNulls<AppWidgetHostView>(1) }
    val currentPos by rememberUpdatedState(pos)
    val currentSpan by rememberUpdatedState(span)
    val fallbackLabel = stringResource(R.string.widget)
    val label = remember(info, fallbackLabel) { info?.let { runCatching { it.loadLabel(context.packageManager) }.getOrNull() } ?: fallbackLabel }

    // The widget's sizes in both orientations: they only change with its span, the grid
    // size or the display size, not when home rotates (once both orientations are measured).
    val grid by vm.grid.collectAsStateWithLifecycle()
    val measured by vm.widgets.measured.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current // gridCells reads the display size
    val cells = remember(grid, measured, configuration) { vm.widgets.gridCells(grid, measured) }
    // While a handle is dragged, the proposed span (throttled); a refused resize goes back
    // to the layout's span, so the provider is told that again.
    LaunchedEffect(id, cells) {
        reportSpans(
            span = { ui.resizing(id)?.span ?: currentSpan },
            throttle = SpanReportThrottle(LIVE_REPORT_INTERVAL_MS),
            now = SystemClock::uptimeMillis,
        ) { vm.widgets.reportSize(id, it, cells) }
    }
    // An applied resize is shown until the layout has it: from here on, the layout's own.
    LaunchedEffect(id, pos, span) { ui.settled(id, pos, span) }

    // Lifted while held after a long-press, before it's dragged or let go.
    val lift by animateFloatAsState(if (ui.selection == WidgetSelection.Held(id)) LIFT_SCALE else 1f, label = "widgetLift")
    val actions = widgetActions(id, info, pos, span, cell, grid, vm)

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .semantics {
                contentDescription = label
                customActions = actions
            }
            .onGloballyPositioned { coords[0] = it }
            .widgetGestures(
                key = id,
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                    ui.selection = ui.selection.onLongPress(id)
                },
                onDragStart = { local ->
                    ui.selection = ui.selection.onDragStart()
                    val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@widgetGestures
                    val snapshot = hostView[0]?.let { v -> runCatching { v.drawToBitmap().asImageBitmap() }.getOrNull() }
                    drag.start(tile.item, DragSource.Placed(currentPos), snapshot, root, currentSpan, grab = local)
                },
                onDrag = { local -> coords[0]?.takeIf { it.isAttached }?.let { drag.move(it.localToRoot(local)) } },
                onDragEnd = { drag.end() },
                onGestureEnd = { cancelled ->
                    drag.iconHeld = false
                    if (cancelled) drag.cancel()
                    ui.selection = ui.selection.onRelease(id, cancelled)
                },
                onTouch = { at ->
                    drag.widgetTouched = at != null
                    // The widget fills this box, so its view's coordinates are the box's.
                    drag.scrollableWidgetTouched = at != null && hostView[0]?.scrollableAt(at.x, at.y) == true
                },
            ),
    ) {
        // Scaled in its own layer, so the gesture's coordinates above don't move as it lifts.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = lift
                    scaleY = lift
                },
        ) {
            // A new view when the views are remade for a new theme or density (WidgetUi.onAppearance).
            key(ui.generation) {
                AndroidView(
                    factory = { ctx -> ui.view(ctx, id, info).also { hostView[0] = it } },
                    modifier = Modifier.fillMaxSize(),
                    update = { hostView[0] = it },
                )
            }
        }
    }
}

/** How much a long-pressed widget grows as it's picked up. */
private const val LIFT_SCALE = 1.04f

/**
 * Custom accessibility actions for the widget at [pos]: move it a cell each way, grow or
 * shrink it a cell (within its limits), its settings, and remove it. They stand in for
 * dragging it and its resize handles, which a screen reader can't use.
 */
@Composable
private fun widgetActions(
    appWidgetId: Int,
    info: AppWidgetProviderInfo?,
    pos: ItemPos,
    span: Span,
    cell: CellSize,
    grid: GridSize,
    vm: LauncherViewModel,
): List<CustomAccessibilityAction> {
    val context = LocalContext.current
    val labels = WidgetActionLabels(
        left = stringResource(R.string.move_widget_left),
        right = stringResource(R.string.move_widget_right),
        up = stringResource(R.string.move_widget_up),
        down = stringResource(R.string.move_widget_down),
        wider = stringResource(R.string.widget_wider),
        narrower = stringResource(R.string.widget_narrower),
        taller = stringResource(R.string.widget_taller),
        shorter = stringResource(R.string.widget_shorter),
        settings = stringResource(R.string.widget_settings),
        remove = stringResource(R.string.remove),
    )
    val spec = info?.let(vm::widgetSpec)
    return remember(labels, appWidgetId, info, spec, pos, span, cell, grid) {
        buildList {
            fun move(label: String, dx: Int, dy: Int) {
                val to = WidgetSizing.moved(pos, span, dx, dy, grid) ?: return
                add(CustomAccessibilityAction(label) { vm.resizeWidget(pos, to, span) })
            }
            move(labels.left, -1, 0)
            move(labels.right, 1, 0)
            move(labels.up, 0, -1)
            move(labels.down, 0, 1)
            if (spec != null) {
                val min = WidgetSizing.minSpan(spec, cell, span)
                val max = WidgetSizing.maxSpan(spec, cell, span, grid)
                fun resize(label: String, horizontal: Boolean, grow: Boolean) {
                    val steps = WidgetSizing.resizeSteps(pos, span, horizontal, grow, min, max, grid)
                    if (steps.isEmpty()) return
                    add(
                        CustomAccessibilityAction(label) {
                            steps.firstOrNull { (to, s) -> vm.canResize(pos, to, s) }
                                ?.let { (to, s) -> vm.resizeWidget(pos, to, s) } ?: false
                        },
                    )
                }
                resize(labels.wider, horizontal = true, grow = true)
                resize(labels.narrower, horizontal = true, grow = false)
                resize(labels.taller, horizontal = false, grow = true)
                resize(labels.shorter, horizontal = false, grow = false)
            }
            if (info?.isReconfigurable == true) {
                add(CustomAccessibilityAction(labels.settings) { reconfigure(context, vm.widgets, appWidgetId); true })
            }
            add(CustomAccessibilityAction(labels.remove) { vm.remove(pos) })
        }
    }
}

private data class WidgetActionLabels(
    val left: String,
    val right: String,
    val up: String,
    val down: String,
    val wider: String,
    val narrower: String,
    val taller: String,
    val shorter: String,
    val settings: String,
    val remove: String,
)

private fun reconfigure(context: Context, widgets: Widgets, appWidgetId: Int) {
    val activity = context.findActivity() ?: return
    runCatching { widgets.startConfigure(activity, appWidgetId, REQUEST_RECONFIGURE_WIDGET) }.onFailure {
        Log.w("WidgetTile", "reconfiguring $appWidgetId failed", it)
        Toast.makeText(context, R.string.widget_settings_failed, Toast.LENGTH_SHORT).show()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Long-press and long-press-drag on a widget, without taking taps and scrolls from it.
 * Watches the *Initial* pass (before the widget's view, which is dispatched later): before
 * the long-press it only looks; moving past touch slop, lifting, or a parent claiming the
 * gesture (drawer swipe) gives up. After it, it consumes everything until the finger lifts.
 *
 * As with [iconGestures], the loop is keyed on [key] alone but calls the latest callbacks.
 */
@Composable
private fun Modifier.widgetGestures(
    key: Any,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
    /** Where the finger went down, or null once it is lifted. */
    onTouch: (Offset?) -> Unit,
): Modifier {
    val longPress by rememberUpdatedState(onLongPress)
    val dragStart by rememberUpdatedState(onDragStart)
    val dragMove by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val gestureEnd by rememberUpdatedState(onGestureEnd)
    val touch by rememberUpdatedState(onTouch)
    return widgetGestureInput(
        key,
        onLongPress = { longPress() },
        onDragStart = { dragStart(it) },
        onDrag = { dragMove(it) },
        onDragEnd = { dragEnd() },
        onGestureEnd = { gestureEnd(it) },
        onTouch = { touch(it) },
    )
}

private fun Modifier.widgetGestureInput(
    key: Any,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
    onTouch: (Offset?) -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onTouch(down.position)
        try {
            val slop = viewConfiguration.touchSlop
            val longPressed = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var gaveUp = false
                while (!gaveUp) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    gaveUp = change == null || !change.pressed || change.isConsumed ||
                        (change.position - down.position).getDistance() > slop
                }
                false
            } ?: true
            if (longPressed) {
                trackAfterLongPress(
                    down.id, down.position, slop, draggable = true,
                    onLongPress, onDragStart, onDrag, onDragEnd, onGestureEnd,
                    pass = PointerEventPass.Initial,
                )
            }
        } finally {
            onTouch(null)
        }
    }
}

/**
 * Whether a list, grid or stack (an `AdapterView`: what `RemoteViews` collections are) is
 * under ([x], [y]), in this view's px. As in Launcher3, a touch there belongs to the widget's
 * vertical scrolling, not the drawer gesture.
 */
private fun View.scrollableAt(x: Float, y: Float): Boolean {
    if (this is AdapterView<*>) return true
    val group = this as? ViewGroup ?: return false
    for (i in group.childCount - 1 downTo 0) {
        val child = group.getChildAt(i)
        if (child.visibility != View.VISIBLE) continue
        val cx = x + group.scrollX - child.left
        val cy = y + group.scrollY - child.top
        if (cx >= 0f && cy >= 0f && cx < child.width && cy < child.height && child.scrollableAt(cx, cy)) return true
    }
    return false
}

/** Where a dragged widget will land: a rounded outline of its area. */
@Composable
fun WidgetDropOutline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(Color.White.copy(alpha = 0.18f), WidgetCorner)
            .border(2.dp, Color.White.copy(alpha = 0.9f), WidgetCorner),
    )
}

/**
 * The selected widget ([WidgetSelection.Selected]) at [pos]: if it can be resized, a frame
 * around it with a handle on each edge it can be resized along, and while [menu], its menu
 * just above or below it, if it has anything to show (*Widget settings*, for a widget that
 * can be reconfigured). A widget is removed by dragging it to *Remove*, like an icon.
 *
 * Dragging a handle hides the menu and snaps the frame to whole cells, within the widget's
 * limits and the free space around it; letting go applies it. Only the handles and the menu
 * take touches, so the widget itself still works; a touch anywhere else deselects it
 * ([WidgetUi.onDown], watched from the root).
 *
 * Laid over the whole page, in the page's cell coordinates.
 */
@Composable
fun WidgetSelectionFrame(
    appWidgetId: Int,
    info: AppWidgetProviderInfo?,
    pos: ItemPos,
    span: Span,
    menu: Boolean,
    grid: GridSize,
    cellW: Dp,
    cellH: Dp,
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
) {
    val ui = LocalWidgetUi.current
    val context = LocalContext.current
    val spec = info?.let(vm::widgetSpec)
    DisposableEffect(ui) {
        onDispose {
            ui.frameArea = null
            ui.menuArea = null
        }
    }

    Box(modifier.fillMaxSize()) {
        // The proposed size while a handle is dragged, as the widget's tile (homeTile).
        val proposal = ui.resizing(appWidgetId)
        val p = proposal?.pos ?: pos
        val s = proposal?.span ?: span
        // Drawn on the same cells as the widget's tile (HomeGrid).
        val shown = WidgetSizing.shownSpan(p, s, grid)
        // The widget's cells and room around them for the handles: what a touch may land on
        // without deselecting. No pointer input of its own, so touches reach the widget.
        // No room without handles, so a touch just beside the widget still deselects it.
        val resizable = spec != null && spec.resizable
        val room = if (resizable) HANDLE_HIT else 0.dp
        Box(
            Modifier
                .cellArea(p, shown, cellW, cellH, room)
                .onGloballyPositioned { ui.frameArea = it },
        ) {
            if (resizable && spec != null) {
                Box(Modifier.padding(room).fillMaxSize().border(2.dp, Color.White, WidgetCorner))
                ResizeHandles(
                    appWidgetId, spec, pos, span, shown, grid, cellW, cellH,
                    canResize = { to, s -> vm.canResize(pos, to, s) },
                    apply = { to, s -> vm.resizeWidget(pos, to, s) },
                )
            }
        }
        // Only Widget settings: like an icon, a widget is removed by dragging it to Remove
        // (TalkBack users have a Remove action). Nothing to show, no menu: just the handles.
        if (menu && info?.isReconfigurable == true) {
            WidgetMenu(pos, WidgetSizing.shownSpan(pos, span, grid), cellW, cellH) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.widget_settings)) },
                    onClick = {
                        ui.deselect()
                        reconfigure(context, vm.widgets, appWidgetId)
                    },
                )
            }
        }
    }
}

/**
 * Lays this out over [span] cells from [pos], on a grid of [cellW] by [cellH] cells, with
 * [room] more on every side.
 *
 * The area may reach past the page: the room around a widget at the page's edge, or all
 * of it for a full-width or full-height widget. It must not be cut to the page's size, as
 * `size` alone would be (to the page's constraints), which shrinks it from the right and
 * bottom while the offset still moves it left and up.
 */
internal fun Modifier.cellArea(pos: ItemPos, span: Span, cellW: Dp, cellH: Dp, room: Dp = 0.dp): Modifier =
    offset(cellW * pos.x - room, cellH * pos.y - room)
        .wrapContentSize(Alignment.TopStart, unbounded = true)
        .size(cellW * span.x + room * 2, cellH * span.y + room * 2)

/**
 * The handles of widget [appWidgetId] at [pos] covering [span], drawn on its proposed frame of
 * [shown] cells, inside a box with [HANDLE_HIT] of room around the frame. Each snap to other
 * cells is proposed in [WidgetUi.resize], which the widget's tile follows live.
 */
@Composable
internal fun ResizeHandles(
    appWidgetId: Int,
    spec: WidgetSizeSpec,
    pos: ItemPos,
    span: Span,
    shown: Span,
    grid: GridSize,
    cellW: Dp,
    cellH: Dp,
    /** Whether the widget may be resized to cover the given cells. */
    canResize: (ItemPos, Span) -> Boolean,
    /** Let go: resize the widget to the given cells; false if refused. */
    apply: (ItemPos, Span) -> Boolean,
) {
    val ui = LocalWidgetUi.current
    val currentCanResize by rememberUpdatedState(canResize)
    val currentApply by rememberUpdatedState(apply)
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val cell = CellSize(cellW.value, cellH.value)
    val min = WidgetSizing.minSpan(spec, cell, span)
    val max = WidgetSizing.maxSpan(spec, cell, span, grid)
    val cellWPx = with(density) { cellW.toPx() }
    val cellHPx = with(density) { cellH.toPx() }
    val edges = buildList {
        if (spec.resizeHorizontal) addAll(listOf(Edge.Left, Edge.Right))
        if (spec.resizeVertical) addAll(listOf(Edge.Top, Edge.Bottom))
    }
    edges.forEach { edge ->
        key(edge) {
            // The handle's centre, from the frame's top-left corner; with the box's room
            // around the frame, that is also the handle box's top-left corner.
            val (cx, cy) = when (edge) {
                Edge.Left -> 0.dp to cellH * shown.y / 2
                Edge.Right -> cellW * shown.x to cellH * shown.y / 2
                Edge.Top -> cellW * shown.x / 2 to 0.dp
                Edge.Bottom -> cellW * shown.x / 2 to cellH * shown.y
            }
            Canvas(
                Modifier
                    .offset(cx, cy)
                    .size(HANDLE_HIT * 2)
                    // A handle of a widget in the first or last column is in the back
                    // gesture's zone: keep the system from taking its drags (#104), as
                    // Launcher3 does. Each handle is HANDLE_HIT * 2 tall, well within the
                    // 200 dp per edge that Android 10+ honours.
                    .systemGestureExclusion()
                    .pointerInput(appWidgetId, edge, pos, span, min, max, grid, cellWPx, cellHPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            ui.selection = ui.selection.onHandlePressed()
                            // Finger travel since the press. The handle moves as the frame
                            // snaps, but each change's movement is in the same (current)
                            // coordinates, so the sum is the finger's real travel.
                            var moved = Offset.Zero
                            var last = pos to span
                            var cancelled = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (event.isCancel(change)) {
                                        cancelled = true
                                        break
                                    }
                                    moved += change.positionChange()
                                    change.consume()
                                    if (!change.pressed) break
                                    val cells = when (edge) {
                                        Edge.Left, Edge.Right -> (moved.x / cellWPx).roundToInt()
                                        Edge.Top, Edge.Bottom -> (moved.y / cellHPx).roundToInt()
                                    }
                                    val next = WidgetSizing.resize(pos, span, edge, cells, min, max, grid)
                                    if (next != last && currentCanResize(next.first, next.second)) {
                                        last = next
                                        // Only on a snap to other cells: the frame and the
                                        // widget's view follow, and its provider is told.
                                        ui.propose(appWidgetId, pos, span, next.first, next.second)
                                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    }
                                }
                            } catch (e: CancellationException) {
                                // The handle went (deselected, or the layout changed under it):
                                // nothing is applied, and the widget goes back to its own size.
                                ui.cancelResize(appWidgetId)
                                throw e
                            }
                            if (cancelled) {
                                // The system took the gesture (ACTION_CANCEL, #170): it wasn't
                                // let go, so, as when the handle goes, nothing is applied.
                                ui.cancelResize(appWidgetId)
                                return@awaitEachGesture
                            }
                            // Refused (the space was taken meanwhile, e.g. by auto-add): the
                            // frame, the widget's view and its size options go back to the
                            // widget's own size (#104).
                            ui.finishResize(appWidgetId, pos, span) { to, s -> currentApply(to, s) }
                        }
                    },
            ) {
                drawCircle(Color.White, radius = HANDLE_RADIUS.toPx())
            }
        }
    }
}

/**
 * The selected widget's menu: centred above the widget at [pos] if there's room on the page,
 * else below it, else over its top.
 */
@Composable
internal fun WidgetMenu(pos: ItemPos, span: Span, cellW: Dp, cellH: Dp, items: @Composable () -> Unit) {
    val ui = LocalWidgetUi.current
    Layout(
        content = {
            Surface(
                shape = MenuDefaults.shape,
                color = MenuDefaults.containerColor,
                tonalElevation = MenuDefaults.TonalElevation,
                shadowElevation = MenuDefaults.ShadowElevation,
                modifier = Modifier
                    .onGloballyPositioned { ui.menuArea = it }
                    // A press on the menu (its items consume theirs, this also takes one on
                    // its padding) mustn't start the home background's long-press menu, which
                    // only starts on an unconsumed down. Only the down: an item's click
                    // checks, after every handler has seen the lift, that nobody consumed
                    // it, so consuming the rest here would cancel every click (#56).
                    .pointerInput(Unit) {
                        awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() }
                    },
            ) {
                Column(Modifier.width(IntrinsicSize.Max).padding(vertical = 8.dp)) { items() }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val menu = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val gap = MENU_GAP.roundToPx()
            val left = (cellW * pos.x).roundToPx()
            val width = (cellW * span.x).roundToPx()
            val top = (cellH * pos.y).roundToPx()
            val bottom = (cellH * (pos.y + span.y)).roundToPx()
            val y = when {
                top - gap - menu.height >= 0 -> top - gap - menu.height
                bottom + gap + menu.height <= constraints.maxHeight -> bottom + gap
                else -> (top + gap).coerceAtMost(constraints.maxHeight - menu.height).coerceAtLeast(0)
            }
            val x = (left + (width - menu.width) / 2).coerceAtMost(constraints.maxWidth - menu.width).coerceAtLeast(0)
            menu.place(x, y)
        }
    }
}

private val HANDLE_RADIUS = 7.dp

/** Touch radius of a resize handle, and the room kept around a selected widget's frame. */
private val HANDLE_HIT = 28.dp

private val MENU_GAP = 8.dp
