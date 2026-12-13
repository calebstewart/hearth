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
import art.calebstew.launcher.data.ItemOrigin
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WorkspaceItem
import kotlin.math.roundToInt

/** Where a dragged icon came from. */
sealed interface DragSource {
    /** An item already on the home grid or pinned in the dock; dropping elsewhere moves it. */
    data class Placed(val pos: ItemPos) : DragSource

    /** Item [index] of folder [folderId], placed at [folderPos]. */
    data class InFolder(val folderPos: ItemPos, val folderId: Long, val index: Int) : DragSource

    /** A new placement: from the drawer, the suggestion row, or a suggested dock icon. */
    data object New : DragSource
}

/** The workspace's view of where a dragged item came from. */
val DragSource.origin: ItemOrigin
    get() = when (this) {
        is DragSource.Placed -> ItemOrigin.Placed(pos)
        is DragSource.InFolder -> ItemOrigin.InFolder(folderPos, index)
        DragSource.New -> ItemOrigin.New
    }

sealed interface DropTarget {
    /**
     * On the home or dock cell [pos] (a widget's top-left cell). With [reflow], items in the
     * way on a home page move aside ([DragController.reflow]); not while the finger is on an
     * icon a folder could be made with ([DragController.folderCandidate]).
     */
    data class Cell(val pos: ItemPos, val reflow: Boolean = true) : DropTarget

    /**
     * Into a folder at [pos]: the folder there, or a new one made with the icon there. Only
     * after the icon has been held over it ([DragController.folderArmed]).
     */
    data class IntoFolder(val pos: ItemPos) : DropTarget

    /** Position [index] in the open folder's panel (reordering). */
    data class FolderSlot(val index: Int) : DropTarget

    /** The first target at the top: *Remove*, or *Cancel* for a new placement (see [topTargets]). */
    data object Remove : DropTarget

    /** *App info*, for a dragged app. */
    data object AppInfo : DropTarget

    /** *Uninstall*, for a dragged app that can be uninstalled. */
    data object Uninstall : DropTarget
}

/**
 * A drag in progress. Icons are drawn at icon size centred on the finger: [icon], or
 * [content] when there's no bitmap for it (a folder's preview). A widget is drawn at its own
 * size from its snapshot [icon], held at [grab] (the finger's offset from the snapshot's
 * top-left corner, in px), and drops by the top-left cell of its [span].
 *
 * [onDropped], if given, handles this drag's drop instead of the controller's own handler
 * (a widget from the picker, which isn't bound until it lands).
 */
class DragSession(
    val item: WorkspaceItem,
    val source: DragSource,
    val icon: ImageBitmap?,
    val span: Span = Span.ONE,
    val grab: Offset = Offset.Zero,
    val content: (@Composable () -> Unit)? = null,
    val onDropped: ((DropTarget?) -> Unit)? = null,
) {
    /** Finger position in root coordinates. */
    var pointer by mutableStateOf(Offset.Unspecified)

    /** Widgets are drawn as a snapshot at full size rather than as an icon. */
    val isWidget: Boolean get() = item is WorkspaceItem.Widget
}

/**
 * The open folder's panel as a drop zone: its grid's bounds ([coords]), and which position
 * a point (root coordinates) in it falls on ([slotAt]).
 */
class FolderDropZone(val folderId: Long, val coords: () -> LayoutCoordinates?, val slotAt: (Offset) -> Int?)

/**
 * Items moved aside to make room at [target] while a drag hovers there: old top-left cell to
 * new ([moves]), as worked out against the home items [basis] (only shown while those are
 * still what's on screen).
 */
class ReflowPreview(val target: ItemPos, val moves: Map<ItemPos, ItemPos>, val basis: Any?)

/** The home or dock cell under the dragged icon, and whether the finger is over its middle (where its icon is). */
data class Hover(val pos: ItemPos, val overIcon: Boolean)

/**
 * Shared drag-and-drop state for the home grid, dock and drawer.
 *
 * Icons start and update a [DragSession]. Drop zones register their layout
 * coordinates, so the target is just a lookup from the finger position (root coordinates).
 * [onDrop] handles a drop and says whether anything happened.
 */
class DragController(grid: GridSize, private val onDrop: (DragSession, DropTarget?) -> Boolean) {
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
    var appInfoArea: LayoutCoordinates? = null
    var uninstallArea: LayoutCoordinates? = null

    /** The open folder's panel, while it shows; drops on it reorder the folder. */
    var folderZone by mutableStateOf<FolderDropZone?>(null)

    /** The home page currently shown; drops on the home grid land on it. */
    var homePage: () -> Int = { 0 }

    /** Shows home page [page] once the layout has it (after a *Move to page* action, say). */
    var showPage: (Int) -> Unit = {}

    /** Width of the page-turn zone inside each side of the home grid. */
    var edgeWidthPx = 0f

    /** Gap between a widget's cells and the widget itself, on each side. */
    var widgetInsetPx = 0f

    /** How far from a cell's icon centre the finger may be to count as over the icon. */
    var iconRadiusPx = 0f

    /** Vertical offset of an icon's centre from its cell's centre (the label sits below it). */
    var iconOffsetYPx = 0f

    /**
     * The cell whose icon the dragged item has been held over long enough to go into a folder
     * there (set by the home screen, which knows what's in the cell); a drop on it then goes
     * [DropTarget.IntoFolder]. Cleared when the finger leaves that cell.
     */
    var folderArmed by mutableStateOf<ItemPos?>(null)

    /**
     * The cell whose icon the finger is on, where a folder could be made (or added to) once
     * [folderArmed]: set by the home screen. Folders take precedence there, so nothing
     * reflows for a drop on it ([DropTarget.Cell.reflow]).
     */
    var folderCandidate by mutableStateOf<ItemPos?>(null)

    /**
     * The items moved aside for the current target, shown while hovering (set by the home
     * screen, debounced). Kept after a drop until the layout catches up, so the moved items
     * don't jump back for a frame.
     */
    var reflow by mutableStateOf<ReflowPreview?>(null)

    /** Current drop target, recomputed as the finger moves. */
    val target: DropTarget? get() = session?.let(::targetOf)

    /**
     * -1 or 1 while the dragged icon is held near the left or right edge of the home grid
     * (asking to turn the page that way), otherwise 0. Never while over an open folder.
     */
    val edge: Int
        get() {
            if (folderZone != null) return 0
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
     * The home or dock cell under a dragged icon (not a widget), outside an open folder, or
     * null. Only changes when the finger crosses into another cell or onto or off its icon.
     */
    val hover: Hover?
        get() {
            val s = session?.takeIf { !it.isWidget } ?: return null
            val p = s.pointer.takeIf { it.isSpecified } ?: return null
            if (folderZone?.coords?.invoke().bounds.contains(p)) return null
            val (bounds, container, cols, rows) = when {
                p in homeArea.bounds -> Quad(homeArea.bounds, Container.Home, grid.homeColumns, grid.homeRows)
                p in dockArea.bounds -> Quad(dockArea.bounds, Container.Dock, grid.dockSlots, 1)
                else -> return null
            }
            val pos = cellAt(bounds, p, container, cols, rows)
            val cellW = bounds.width / cols
            val cellH = bounds.height / rows
            // Dock icons have no label: centred in their slot.
            val dy = if (container == Container.Home) iconOffsetYPx else 0f
            val centre = Offset(bounds.left + (pos.x + 0.5f) * cellW, bounds.top + (pos.y + 0.5f) * cellH + dy)
            return Hover(pos, (p - centre).getDistance() <= iconRadiusPx)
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

    fun start(
        item: WorkspaceItem,
        source: DragSource,
        icon: ImageBitmap?,
        pointer: Offset,
        span: Span = Span.ONE,
        grab: Offset = Offset.Zero,
        // Before content, which callers pass as a trailing lambda.
        onDropped: ((DropTarget?) -> Unit)? = null,
        content: (@Composable () -> Unit)? = null,
    ) {
        folderArmed = null
        folderCandidate = null
        reflow = null
        session = DragSession(item, source, icon, span, grab, content, onDropped).also { it.pointer = pointer }
    }

    fun move(pointer: Offset) {
        session?.pointer = pointer
    }

    fun end() {
        val s = session ?: return
        val target = targetOf(s)
        session = null
        folderArmed = null
        folderCandidate = null
        val own = s.onDropped
        if (own != null) {
            // Nothing is placed yet (a widget is bound first): the preview goes.
            reflow = null
            own(target)
        } else if (!onDrop(s, target) || target !is DropTarget.Cell || reflow?.target != target.pos) {
            // Moved items stay where the preview put them until the new layout shows (see
            // [ReflowPreviewEffect]); otherwise they go back now. A preview for another cell
            // (dropped before the debounce caught up) goes too.
            reflow = null
        }
    }

    fun cancel() {
        session = null
        folderArmed = null
        folderCandidate = null
        reflow = null
        iconHeld = false
    }

    /** Whether [pos] is the dragged item's original position (shown empty while dragging). */
    fun isDragSource(pos: ItemPos): Boolean = (session?.source as? DragSource.Placed)?.pos == pos

    /** Whether item [index] of folder [folderId] is being dragged (shown empty while dragging). */
    fun isDragSource(folderId: Long, index: Int): Boolean =
        (session?.source as? DragSource.InFolder)?.let { it.folderId == folderId && it.index == index } == true

    private fun targetOf(s: DragSession): DropTarget? {
        val p = s.pointer
        if (!p.isSpecified) return null
        val zone = folderZone
        return when {
            // The open folder's panel first (as for [hover]): it covers the top targets when
            // it opens near the top, and they're hidden under it.
            zone != null && p in zone.coords().bounds -> zone.slotAt(p)?.let(DropTarget::FolderSlot)
            // The top targets only count while shown: detached coordinates have no bounds.
            p in removeArea.bounds -> DropTarget.Remove
            s.item is WorkspaceItem.App && p in appInfoArea.bounds -> DropTarget.AppInfo
            s.item is WorkspaceItem.App && p in uninstallArea.bounds -> DropTarget.Uninstall
            p in homeArea.bounds && s.isWidget ->
                widgetCellIn(homeArea.bounds, p - s.grab - Offset(widgetInsetPx, widgetInsetPx), s.span)
            p in homeArea.bounds -> cellTarget(cellAt(homeArea.bounds, p, Container.Home, grid.homeColumns, grid.homeRows))
            // Widgets only go on home pages.
            p in dockArea.bounds && !s.isWidget -> cellTarget(cellAt(dockArea.bounds, p, Container.Dock, grid.dockSlots, 1))
            else -> null
        }
    }

    private fun cellTarget(pos: ItemPos): DropTarget =
        if (pos == folderArmed) DropTarget.IntoFolder(pos) else DropTarget.Cell(pos, reflow = pos != folderCandidate)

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

    private fun cellAt(bounds: Rect, p: Offset, container: Container, cols: Int, rows: Int): ItemPos {
        val x = ((p.x - bounds.left) / (bounds.width / cols)).toInt().coerceIn(0, cols - 1)
        val y = ((p.y - bounds.top) / (bounds.height / rows)).toInt().coerceIn(0, rows - 1)
        val page = if (container == Container.Home) homePage() else 0
        return ItemPos(container, x, y, page)
    }

    private data class Quad(val bounds: Rect, val container: Container, val cols: Int, val rows: Int)

    private val LayoutCoordinates?.bounds: Rect
        get() = this?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}

val LocalDragController = staticCompositionLocalOf<DragController> { error("No DragController provided") }

@Composable
fun rememberDragController(grid: GridSize, onDrop: (DragSession, DropTarget?) -> Boolean): DragController {
    val latest by rememberUpdatedState(onDrop)
    // One controller for the screen's lifetime: drop zones register with it during layout,
    // so replacing it would lose them until the next layout pass.
    return remember { DragController(grid) { s, t -> latest(s, t) } }.also { it.grid = grid }
}
