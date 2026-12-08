package art.calebstew.launcher.ui

import android.app.Activity
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import art.calebstew.launcher.R
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.drawToBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.Edge
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WidgetSizeSpec
import art.calebstew.launcher.data.WidgetSizing
import art.calebstew.launcher.widgets.Widgets
import art.calebstew.launcher.widgets.isReconfigurable
import kotlin.math.roundToInt

/** Gap kept around a widget inside its cells, on each side. */
val WidgetInset = (WidgetSizing.PADDING_DP / 2).dp

private val WidgetCorner = RoundedCornerShape(16.dp)

/** Request code for a placed widget's "Widget settings" (result ignored). */
const val REQUEST_RECONFIGURE_WIDGET = 0x4ea8

/**
 * Home screen state for widgets: their host views, kept for as long as the home screen is
 * shown, and which widget (if any) is in resize mode.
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

    /** The widget id being resized, or null. */
    var resizing by mutableStateOf<Int?>(null)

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
        if (resizing !in ids) resizing = null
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
        resizing = null
        generation++
    }

    private data class WidgetAppearance(val uiMode: Int, val densityDpi: Int)

    private fun View.detach() {
        (parent as? ViewGroup)?.removeView(this)
    }
}

val LocalWidgetUi = staticCompositionLocalOf<WidgetUi> { error("No WidgetUi provided") }

/**
 * A placed widget at [pos], covering [span] cells.
 *
 * The widget's own views get taps and scrolls. A long-press (holding still for the
 * long-press timeout) is the launcher's, as in Launcher3: it's watched for in the *Initial*
 * pass, before the widget's view sees the events, and once it fires every later event is
 * consumed there, so the widget only gets a cancel. That opens the menu (Resize, Widget
 * settings, Remove); moving on drags the widget, like an icon.
 */
@Composable
fun WidgetTile(
    tile: Tile.Widget,
    pos: ItemPos,
    span: Span,
    vm: LauncherViewModel,
    hidden: Boolean,
) {
    val ui = LocalWidgetUi.current
    val drag = LocalDragController.current
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val id = tile.item.appWidgetId
    val info = tile.info
    var menuOpen by remember { mutableStateOf(false) }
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
    LaunchedEffect(id, span, cells) { vm.widgets.reportSize(id, span, cells) }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .semantics { contentDescription = label }
            .onGloballyPositioned { coords[0] = it }
            .widgetGestures(
                key = id,
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                    menuOpen = true
                },
                onDragStart = { local ->
                    menuOpen = false
                    val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@widgetGestures
                    val snapshot = hostView[0]?.let { v -> runCatching { v.drawToBitmap().asImageBitmap() }.getOrNull() }
                    drag.start(tile.item, DragSource.Placed(currentPos), snapshot, root, currentSpan, grab = local)
                },
                onDrag = { local -> coords[0]?.takeIf { it.isAttached }?.let { drag.move(it.localToRoot(local)) } },
                onDragEnd = { drag.end() },
                onGestureEnd = { cancelled ->
                    drag.iconHeld = false
                    if (cancelled) drag.cancel()
                },
                onTouch = { at ->
                    drag.widgetTouched = at != null
                    // The widget fills this box, so its view's coordinates are the box's.
                    drag.scrollableWidgetTouched = at != null && hostView[0]?.scrollableAt(at.x, at.y) == true
                },
            ),
    ) {
        // A new view when the views are remade for a new theme or density (WidgetUi.onAppearance).
        key(ui.generation) {
            AndroidView(
                factory = { ctx -> ui.view(ctx, id, info).also { hostView[0] = it } },
                modifier = Modifier.fillMaxSize(),
                update = { hostView[0] = it },
            )
        }
        if (menuOpen) {
            DropdownMenu(expanded = true, onDismissRequest = { menuOpen = false }) {
                if (info != null && vm.widgetSpec(info).resizable) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.resize_widget)) }, onClick = { menuOpen = false; ui.resizing = id })
                }
                if (info?.isReconfigurable == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.widget_settings)) },
                        onClick = {
                            menuOpen = false
                            reconfigure(context, vm.widgets, id)
                        },
                    )
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.remove)) }, onClick = { menuOpen = false; vm.remove(pos) })
            }
        }
    }
}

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
 */
private fun Modifier.widgetGestures(
    key: Any,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
    /** Where the finger went down, or null once it is lifted. */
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
 * Resize mode for the widget at [pos]: a frame around it with a handle on each edge it can
 * be resized along. Dragging a handle snaps the frame to whole cells, within the widget's
 * [spec] limits and the free space around it; letting go applies it. Tapping elsewhere on
 * the page ends resize mode ([onExit]).
 *
 * Laid over the whole page, so handle drags are measured in coordinates that don't move
 * as the frame grows.
 */
@Composable
fun WidgetResizeFrame(
    pos: ItemPos,
    span: Span,
    spec: WidgetSizeSpec,
    grid: GridSize,
    cellW: Dp,
    cellH: Dp,
    vm: LauncherViewModel,
    onExit: () -> Unit,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var proposal by remember(pos, span) { mutableStateOf(pos to span) }
    val cell = CellSize(cellW.value, cellH.value)
    val min = WidgetSizing.minSpan(spec, cell, span)
    val max = WidgetSizing.maxSpan(spec, cell, span, grid)
    val edges = buildList {
        if (spec.resizeHorizontal) addAll(listOf(Edge.Left, Edge.Right))
        if (spec.resizeVertical) addAll(listOf(Edge.Top, Edge.Bottom))
    }
    val cellWPx = with(density) { cellW.toPx() }
    val cellHPx = with(density) { cellH.toPx() }
    val hitPx = with(density) { HANDLE_HIT.toPx() }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(pos, span, min, max, edges) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val edge = edges.minByOrNull { handleCenter(pos, span, it, cellWPx, cellHPx).minus(down.position).getDistance() }
                        ?.takeIf { handleCenter(pos, span, it, cellWPx, cellHPx).minus(down.position).getDistance() <= hitPx }
                    if (edge == null) {
                        if (waitForUpOrCancellation() != null) onExit()
                        return@awaitEachGesture
                    }
                    down.consume()
                    var last = pos to span
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        val moved = change.position - down.position
                        val cells = when (edge) {
                            Edge.Left, Edge.Right -> (moved.x / cellWPx).roundToInt()
                            Edge.Top, Edge.Bottom -> (moved.y / cellHPx).roundToInt()
                        }
                        val next = WidgetSizing.resize(pos, span, edge, cells, min, max, grid)
                        if (next != last && vm.canResize(pos, next.first, next.second)) {
                            last = next
                            proposal = next
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    }
                    if (last != pos to span) vm.resizeWidget(pos, last.first, last.second)
                }
            },
    ) {
        val (p, s) = proposal
        Box(
            Modifier
                .offset(cellW * p.x, cellH * p.y)
                .size(cellW * s.x, cellH * s.y)
                .border(2.dp, Color.White, WidgetCorner),
        )
        Canvas(Modifier.fillMaxSize()) {
            edges.forEach { edge ->
                val c = handleCenter(p, s, edge, cellWPx, cellHPx)
                drawCircle(Color.White, radius = HANDLE_RADIUS.toPx(), center = c)
            }
        }
    }
}

private val HANDLE_RADIUS = 7.dp
private val HANDLE_HIT = 28.dp

/** Centre of [edge]'s handle for the [span] rectangle at [pos], in page px. */
private fun handleCenter(pos: ItemPos, span: Span, edge: Edge, cellW: Float, cellH: Float): Offset {
    val left = pos.x * cellW
    val top = pos.y * cellH
    val right = (pos.x + span.x) * cellW
    val bottom = (pos.y + span.y) * cellH
    return when (edge) {
        Edge.Left -> Offset(left, (top + bottom) / 2)
        Edge.Right -> Offset(right, (top + bottom) / 2)
        Edge.Top -> Offset((left + right) / 2, top)
        Edge.Bottom -> Offset((left + right) / 2, bottom)
    }
}
