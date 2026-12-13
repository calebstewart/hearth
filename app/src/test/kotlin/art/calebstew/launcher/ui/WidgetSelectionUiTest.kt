package art.calebstew.launcher.ui

import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.view.View
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.SpanReportThrottle
import art.calebstew.launcher.data.WidgetIds
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.widgets.Widgets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The selected widget's frame, menu and removal, laid out and touched as on the home screen
 * (the root deselect watcher, the background's long-press menu, the pager and a page of
 * cells), on Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetSelectionUiTest {
    @get:Rule val rule = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val grid = GridSize(homeColumns = 4, homeRows = 5, dockSlots = 4)

    private fun widgetUi(): WidgetUi {
        val widgets = Widgets::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(app)
        return WidgetUi(widgets)
    }

    /**
     * Home's structure around a page: [page] is given its cell size. Returns how often the
     * background's long-press menu would have opened.
     */
    private fun home(ui: WidgetUi, page: @Composable (cellW: Dp, cellH: Dp) -> Unit): IntArray {
        val backgroundLongPresses = intArrayOf(0)
        rule.setContent {
            CompositionLocalProvider(LocalWidgetUi provides ui) {
                val root = remember { arrayOfNulls<LayoutCoordinates>(1) }
                Box(Modifier.fillMaxSize().onGloballyPositioned { root[0] = it }.deselectsWidgetElsewhere(ui) { root[0] }) {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onLongPress = { backgroundLongPresses[0]++ }) }) {
                        HorizontalPager(rememberPagerState { 2 }) { index ->
                            // As HomeGrid: the page's grid has a narrow margin on each side.
                            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                                if (index == 0) page(maxWidth / grid.homeColumns, maxHeight / grid.homeRows)
                            }
                        }
                    }
                }
            }
        }
        return backgroundLongPresses
    }

    // #56

    @Test
    fun `a widget menu item's click goes through, and deselects`() {
        val ui = widgetUi()
        ui.selection = WidgetSelection.Selected(1)
        var clicks = 0
        val pos = ItemPos(Container.Home, 0, 2, 0)
        val span = Span(4, 2)
        home(ui) { cellW, cellH ->
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.cellArea(pos, span, cellW, cellH).onGloballyPositioned { ui.frameArea = it })
                WidgetMenu(pos, span, cellW, cellH) {
                    DropdownMenuItem(text = { Text("Widget settings") }, onClick = { ui.deselect(); clicks++ })
                }
            }
        }
        rule.onNodeWithText("Widget settings").performClick()
        rule.waitForIdle()
        assertEquals(1, clicks)
        assertEquals(WidgetSelection.None, ui.selection)
    }

    @Test
    fun `a long-press on the menu doesn't open the background's menu or deselect`() {
        val ui = widgetUi()
        ui.selection = WidgetSelection.Selected(1)
        val pos = ItemPos(Container.Home, 1, 2, 0)
        val span = Span(2, 2)
        var item = Rect.Zero
        val longPresses = home(ui) { cellW, cellH ->
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.cellArea(pos, span, cellW, cellH).onGloballyPositioned { ui.frameArea = it })
                WidgetMenu(pos, span, cellW, cellH) {
                    DropdownMenuItem(
                        text = { Text("Widget settings") },
                        onClick = {},
                        modifier = Modifier.onGloballyPositioned { item = it.boundsInRoot() },
                    )
                }
            }
        }
        // On the menu's padding, just above its item.
        rule.onRoot().performTouchInput { longClick(Offset(item.center.x, item.top - 4f)) }
        rule.onNodeWithText("Widget settings").performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(0, longPresses[0])
        assertTrue(ui.selection is WidgetSelection.Selected)
    }

    // #122: a tap that only deselects a widget isn't the wallpaper's

    @Test
    fun `the background's tap sees the selection from before its touch deselected it`() {
        val ui = widgetUi()
        ui.selection = WidgetSelection.Selected(1)
        val seen = mutableListOf<Boolean>()
        rule.setContent {
            val root = remember { arrayOfNulls<LayoutCoordinates>(1) }
            Box(Modifier.fillMaxSize().onGloballyPositioned { root[0] = it }.deselectsWidgetElsewhere(ui) { root[0] }) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { seen += ui.selectedAtDown }) })
            }
        }
        rule.onRoot().performTouchInput { click(center) }
        rule.waitForIdle()
        assertEquals(WidgetSelection.None, ui.selection)
        rule.onRoot().performTouchInput { click(center) }
        rule.waitForIdle()
        assertEquals(listOf(true, false), seen)
    }

    // #55

    @Test
    fun `a full-width frame with room for handles covers every column`() {
        val ui = widgetUi()
        val room = 28.dp
        var frame = Rect.Zero
        var cells = Rect.Zero
        var cellWPx = 0f
        home(ui) { cellW, cellH ->
            Box(Modifier.fillMaxSize()) {
                val pos = ItemPos(Container.Home, 0, 1, 0)
                Box(Modifier.cellArea(pos, Span(grid.homeColumns, 2), cellW, cellH, room).onGloballyPositioned { frame = Rect(it.positionInRoot(), it.size.toSize()) })
                Box(Modifier.cellArea(pos, Span(grid.homeColumns, 2), cellW, cellH).onGloballyPositioned { c -> cells = c.boundsInRoot() })
                Box(Modifier.size(cellW, cellH).onGloballyPositioned { cellWPx = it.size.width.toFloat() })
            }
        }
        rule.waitForIdle()
        val roomPx = with(rule.density) { room.toPx() }
        // The cells span the page's whole grid width.
        assertEquals(cellWPx * grid.homeColumns, cells.width, 1f)
        // The frame is the cells plus the room on each side: not cut to the page.
        assertEquals(cells.left - roomPx, frame.left, 1f)
        assertEquals(cells.right + roomPx, frame.right, 1f)
        assertEquals(cells.height + 2 * roomPx, frame.height, 1f)
    }

    @Test
    fun `a touch on a full-width frame's room beside the grid reaches it, and doesn't deselect`() {
        // The room lies outside the page grid's box (the frame's parent), in the page's side
        // margin: Compose still hit-tests it, as nothing between clips it.
        val ui = widgetUi()
        ui.selection = WidgetSelection.Selected(1)
        val downs = intArrayOf(0)
        var cells = Rect.Zero
        home(ui) { cellW, cellH ->
            Box(Modifier.fillMaxSize()) {
                val pos = ItemPos(Container.Home, 0, 1, 0)
                val span = Span(grid.homeColumns, 2)
                Box(Modifier.cellArea(pos, span, cellW, cellH, 28.dp).onGloballyPositioned { ui.frameArea = it }) {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); downs[0]++ } })
                }
                Box(Modifier.cellArea(pos, span, cellW, cellH).onGloballyPositioned { cells = it.boundsInRoot() })
            }
        }
        rule.waitForIdle()
        val margin = with(rule.density) { 4.dp.toPx() }
        rule.onRoot().performTouchInput { click(Offset(cells.left - margin, cells.center.y)) }
        rule.onRoot().performTouchInput { click(Offset(cells.right + margin, cells.center.y)) }
        rule.waitForIdle()
        assertEquals(2, downs[0])
        assertTrue(ui.selection is WidgetSelection.Selected)
    }

    @Test
    fun `a frame in the last column reaches the grid's right edge`() {
        val ui = widgetUi()
        var page = Rect.Zero
        var cells = Rect.Zero
        home(ui) { cellW, cellH ->
            Box(Modifier.fillMaxSize().onGloballyPositioned { page = it.boundsInRoot() }) {
                Box(Modifier.cellArea(ItemPos(Container.Home, grid.homeColumns - 1, 0, 0), Span(1, 1), cellW, cellH).onGloballyPositioned { cells = it.boundsInRoot() })
            }
        }
        rule.waitForIdle()
        assertEquals(page.right, cells.right, 1f)
    }

    // #167: live resizing

    @Test
    fun `a widget being resized is laid out at the proposed size, and back when refused`() {
        val ui = widgetUi()
        val id = 3
        val pos = ItemPos(Container.Home, 1, 1, 0)
        val span = Span(2, 2)
        var view: View? = null
        var widget = Rect.Zero
        var neighbour = Rect.Zero
        var cell = Rect.Zero
        home(ui) { cellW, cellH ->
            Box(Modifier.fillMaxSize()) {
                // As HomeGrid lays out a widget's tile, and a 1×1 neighbour to its right.
                Box(Modifier.homeTile(ui, id, pos, span, grid, cellW, cellH)) {
                    Box(Modifier.fillMaxSize().padding(WidgetInset)) {
                        AndroidView(
                            factory = { View(it).also { v -> view = v } },
                            modifier = Modifier.fillMaxSize().onGloballyPositioned { widget = it.boundsInRoot() },
                        )
                    }
                }
                val right = ItemPos(Container.Home, 3, 1, 0)
                Box(Modifier.homeTile(ui, null, right, Span(1, 1), grid, cellW, cellH).onGloballyPositioned { neighbour = it.boundsInRoot() })
                Box(Modifier.cellArea(ItemPos(Container.Home, 0, 0, 0), Span(1, 1), cellW, cellH).onGloballyPositioned { cell = it.boundsInRoot() })
            }
        }
        rule.waitForIdle()
        val inset = with(rule.density) { WidgetInset.toPx() }
        val neighbourBefore = neighbour
        fun assertShownAt(x: Int, y: Int, s: Span) {
            rule.waitForIdle()
            assertEquals(cell.left + cell.width * x + inset, widget.left, 1f)
            assertEquals(cell.top + cell.height * y + inset, widget.top, 1f)
            // The widget's own view is laid out at that size, so it redraws for it.
            assertEquals(cell.width * s.x - 2 * inset, view!!.width.toFloat(), 1f)
            assertEquals(cell.height * s.y - 2 * inset, view!!.height.toFloat(), 1f)
            assertEquals(neighbourBefore, neighbour)
        }
        assertShownAt(1, 1, span)

        // The right edge dragged a cell out, over the neighbour (which stays put)...
        rule.runOnIdle { ui.propose(id, pos, span, pos, Span(3, 2)) }
        assertShownAt(1, 1, Span(3, 2))
        // ...then the left edge a cell out instead.
        rule.runOnIdle { ui.propose(id, pos, span, ItemPos(Container.Home, 0, 1, 0), Span(3, 2)) }
        assertShownAt(0, 1, Span(3, 2))

        // Let go and refused: back to its own size.
        rule.runOnIdle { ui.finishResize(id, pos, span) { _, _ -> false } }
        assertShownAt(1, 1, span)
        assertNull(ui.resize)
    }

    /** Reports [id]'s span as a placed widget does, into [reported]; the layout's span is [layout]. */
    private fun reportsOf(ui: WidgetUi, id: Int, layout: MutableState<Span>): List<Span> {
        val reported = mutableListOf<Span>()
        rule.setContent {
            LaunchedEffect(Unit) {
                reportSpans({ ui.resizing(id)?.span ?: layout.value }, SpanReportThrottle(intervalMs = 0), now = { 0L }) { reported += it }
            }
        }
        rule.waitForIdle()
        return reported
    }

    @Test
    fun `a refused resize tells the provider the widget's own size again`() {
        val ui = widgetUi()
        val pos = ItemPos(Container.Home, 0, 1, 0)
        val span = Span(2, 2)
        val reported = reportsOf(ui, 3, mutableStateOf(span))
        for (proposed in listOf(Span(3, 2), Span(3, 2), Span(4, 2))) {
            rule.runOnIdle { ui.propose(3, pos, span, pos, proposed) }
            rule.waitForIdle()
        }
        rule.runOnIdle { ui.finishResize(3, pos, span) { _, _ -> false } }
        rule.waitForIdle()
        // Each change once (not the repeated 3×2), then the widget's own span again.
        assertEquals(listOf(span, Span(3, 2), Span(4, 2), span), reported)
    }

    @Test
    fun `an applied resize keeps its size, and isn't told again once the layout has it`() {
        val ui = widgetUi()
        val pos = ItemPos(Container.Home, 0, 1, 0)
        val span = Span(2, 2)
        val layout = mutableStateOf(span)
        val reported = reportsOf(ui, 3, layout)
        rule.runOnIdle { ui.propose(3, pos, span, pos, Span(3, 2)) }
        rule.waitForIdle()
        var applied: Pair<ItemPos, Span>? = null
        rule.runOnIdle { ui.finishResize(3, pos, span) { p, s -> applied = p to s; true } }
        rule.waitForIdle()
        assertEquals(pos to Span(3, 2), applied)
        // Shown at the new size until the layout has it (no flash back to the old size).
        val shown = WidgetResize(3, pos, Span(3, 2), appliedFrom = pos to span)
        assertEquals(shown, ui.resize)
        // The layout not yet updated (a recomposition first): still shown at the new size.
        rule.runOnIdle { ui.settled(3, pos, span) }
        assertEquals(shown, ui.resize)
        rule.runOnIdle {
            layout.value = Span(3, 2)
            ui.settled(3, pos, Span(3, 2))
        }
        rule.waitForIdle()
        assertNull(ui.resize)
        assertEquals(listOf(span, Span(3, 2)), reported)
    }

    @Test
    fun `an applied resize the layout ends up without isn't shown for ever`() {
        val ui = widgetUi()
        val pos = ItemPos(Container.Home, 0, 1, 0)
        val span = Span(2, 2)
        ui.propose(3, pos, span, pos, Span(3, 2))
        ui.finishResize(3, pos, span) { _, _ -> true }
        assertTrue(ui.resize?.applied == true)
        // Something else moved the widget before the layout had the resize.
        ui.settled(3, ItemPos(Container.Home, 0, 3, 0), span)
        assertNull(ui.resize)
    }

    // Removing a widget: drag it to Remove

    @Test
    fun `a widget dragged onto Remove drops there, from where it was placed`() {
        val pos = ItemPos(Container.Home, 0, 1, 0)
        val widget = WorkspaceItem.Widget(7, ComponentName("p", "p.W"), Process.myUserHandle())
        var dropped: Pair<DragSession, DropTarget?>? = null
        val drag = DragController(grid) { s, t -> dropped = s to t; true }
        var remove = Rect.Zero
        var home = Rect.Zero
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(100.dp).onGloballyPositioned { drag.removeArea = it; remove = it.boundsInRoot() })
                Box(Modifier.padding(top = 120.dp).fillMaxSize().onGloballyPositioned { drag.homeArea = it; home = it.boundsInRoot() })
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            drag.start(widget, DragSource.Placed(pos), null, pointer = home.center, span = Span(4, 2), grab = Offset(10f, 10f))
            assertTrue(drag.target is DropTarget.Cell)
            drag.move(remove.center)
            assertEquals(DropTarget.Remove, drag.target)
            drag.end()
        }
        val (session, target) = dropped!!
        assertEquals(DropTarget.Remove, target)
        assertEquals(DragSource.Placed(pos), session.source)
    }

    @Test
    fun `removing a widget from the layout frees its id`() {
        val prefs = LauncherPrefs.get(app)
        val widget = WorkspaceItem.Widget(7, ComponentName("p", "p.W"), Process.myUserHandle())
        lateinit var placedAt: ItemPos
        assertTrue(
            prefs.updateWorkspace { ws ->
                ws.add(widget, Container.Home, grid, Span(4, 2))?.also { added ->
                    placedAt = added.items.single { it.key == widget }.pos
                }
            },
        )
        val before = prefs.referencedWidgetIds()
        assertTrue(7 in before)
        // What dropping it on Remove does (HomeScreen's onDrop: vm.remove(placed.pos)).
        prefs.updateWorkspace { it.remove(placedAt) }
        val after = prefs.referencedWidgetIds()
        assertFalse(prefs.workspace.value.items.any { it.key == widget })
        assertEquals(setOf(7), WidgetIds.freedByChange(before, after, inFlight = emptySet()))
    }
}
