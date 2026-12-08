package art.calebstew.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WorkspaceItem
import kotlin.math.roundToInt

/** Where a dragged icon came from. */
sealed interface DragSource {
    /** An item already on the home grid or pinned in the dock; dropping elsewhere moves it. */
    data class Placed(val pos: ItemPos) : DragSource

    /** A new placement: from the drawer, the suggestion row, or a suggested dock icon. */
    data object New : DragSource
}

sealed interface DropTarget {
    data class Cell(val pos: ItemPos) : DropTarget
    data object Remove : DropTarget
}

/**
 * A drag in progress. Icons are drawn at icon size centred on the finger. A widget is drawn
 * at its own size from its snapshot [icon], held at [grab] (the finger's offset from the
 * snapshot's top-left corner, in px), and drops by the top-left cell of its [span].
 */
class DragSession(
    val item: WorkspaceItem,
    val source: DragSource,
    val icon: ImageBitmap?,
    val span: Span = Span.ONE,
    val grab: Offset = Offset.Zero,
) {
    /** Finger position in root coordinates. */
    var pointer by mutableStateOf(Offset.Unspecified)

    /** Widgets are drawn as a snapshot at full size rather than as an icon. */
    val isWidget: Boolean get() = item is WorkspaceItem.Widget
}

/**
 * Shared drag-and-drop state for the home grid, dock and drawer.
 *
 * Icons start and update a [DragSession]. Drop zones register their layout
 * coordinates, so the target is just a lookup from the finger position (root coordinates).
 */
class DragController(grid: GridSize, private val onDrop: (DragSession, DropTarget?) -> Unit) {
    /** Updated from composition when the grid size setting changes. */
    var grid: GridSize = grid

    var session by mutableStateOf<DragSession?>(null)
        private set

    /**
     * True from an icon's long-press until the finger lifts. Root gestures check this so a
     * long-press-then-move becomes an icon drag, not a drawer swipe.
     */
    var iconHeld by mutableStateOf(false)

    // Drop zones. Bounds are read at drag time, not cached, because home content moves
    // (drawer parallax) without re-laying out.
    var homeArea: LayoutCoordinates? = null
    var dockArea: LayoutCoordinates? = null
    var removeArea: LayoutCoordinates? = null

    /** The home page currently shown; drops on the home grid land on it. */
    var homePage: () -> Int = { 0 }

    /** Width of the page-turn zone inside each side of the home grid. */
    var edgeWidthPx = 0f

    /** Gap between a widget's cells and the widget itself, on each side. */
    var widgetInsetPx = 0f

    /** Current drop target, recomputed as the finger moves. */
    val target: DropTarget? get() = session?.let(::targetOf)

    /**
     * -1 or 1 while the dragged icon is held near the left or right edge of the home grid
     * (asking to turn the page that way), otherwise 0.
     */
    val edge: Int
        get() {
            val p = session?.pointer?.takeIf { it.isSpecified } ?: return 0
            val home = homeArea.bounds
            if (home.isEmpty || p.y !in home.top..home.bottom) return 0
            return when {
                p.x < home.left + edgeWidthPx -> -1
                p.x > home.right - edgeWidthPx -> 1
                else -> 0
            }
        }

    /**
     * True while a finger is down on a widget. The widget's own views take the touch, so the
     * home background's long-press menu would otherwise open alongside the widget's.
     */
    var widgetTouched = false

    /**
     * True while a finger is down on a list, grid or stack inside a widget. Like Launcher3,
     * vertical swipes there scroll the widget instead of opening the drawer or the shade.
     */
    var scrollableWidgetTouched = false

    fun start(item: WorkspaceItem, source: DragSource, icon: ImageBitmap?, pointer: Offset, span: Span = Span.ONE, grab: Offset = Offset.Zero) {
        session = DragSession(item, source, icon, span, grab).also { it.pointer = pointer }
    }

    fun move(pointer: Offset) {
        session?.pointer = pointer
    }

    fun end() {
        val s = session ?: return
        session = null
        onDrop(s, targetOf(s))
    }

    fun cancel() {
        session = null
        iconHeld = false
    }

    /** Whether [pos] is the dragged item's original position (shown empty while dragging). */
    fun isDragSource(pos: ItemPos): Boolean = (session?.source as? DragSource.Placed)?.pos == pos

    private fun targetOf(s: DragSession): DropTarget? {
        val p = s.pointer
        if (!p.isSpecified) return null
        return when {
            s.source is DragSource.Placed && p in removeArea.bounds -> DropTarget.Remove
            p in homeArea.bounds && s.isWidget ->
                widgetCellIn(homeArea.bounds, p - s.grab - Offset(widgetInsetPx, widgetInsetPx), s.span)
            p in homeArea.bounds -> cellIn(homeArea.bounds, p, Container.Home, grid.homeColumns, grid.homeRows)
            // Widgets only go on home pages.
            p in dockArea.bounds && !s.isWidget -> cellIn(dockArea.bounds, p, Container.Dock, grid.dockSlots, 1)
            else -> null
        }
    }

    /**
     * The top-left cell for a widget whose top-left corner is at [corner]: the nearest cell
     * corner, kept so the whole widget is on the page.
     */
    private fun widgetCellIn(bounds: Rect, corner: Offset, span: Span): DropTarget {
        val cellW = bounds.width / grid.homeColumns
        val cellH = bounds.height / grid.homeRows
        val x = ((corner.x - bounds.left) / cellW).roundToInt().coerceIn(0, (grid.homeColumns - span.x).coerceAtLeast(0))
        val y = ((corner.y - bounds.top) / cellH).roundToInt().coerceIn(0, (grid.homeRows - span.y).coerceAtLeast(0))
        return DropTarget.Cell(ItemPos(Container.Home, x, y, homePage()))
    }

    private fun cellIn(bounds: Rect, p: Offset, container: Container, cols: Int, rows: Int): DropTarget {
        val x = ((p.x - bounds.left) / (bounds.width / cols)).toInt().coerceIn(0, cols - 1)
        val y = ((p.y - bounds.top) / (bounds.height / rows)).toInt().coerceIn(0, rows - 1)
        val page = if (container == Container.Home) homePage() else 0
        return DropTarget.Cell(ItemPos(container, x, y, page))
    }

    private val LayoutCoordinates?.bounds: Rect
        get() = this?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}

val LocalDragController = staticCompositionLocalOf<DragController> { error("No DragController provided") }

@Composable
fun rememberDragController(grid: GridSize, onDrop: (DragSession, DropTarget?) -> Unit): DragController {
    val latest by rememberUpdatedState(onDrop)
    // One controller for the screen's lifetime: drop zones register with it during layout,
    // so replacing it would lose them until the next layout pass.
    return remember { DragController(grid) { s, t -> latest(s, t) } }.also { it.grid = grid }
}
