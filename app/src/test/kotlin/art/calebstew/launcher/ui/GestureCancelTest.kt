package art.calebstew.launcher.ui

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WidgetSizeSpec
import art.calebstew.launcher.widgets.Widgets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A gesture the system cancels (`ACTION_CANCEL`: a system gesture takes over, the window
 * loses touch focus) isn't a lift (#170): a resize handle doesn't apply its resize, and an
 * icon or a shortcut dragged out of a menu isn't dropped. The touches go through the
 * activity's window, as the system's do; a real lift still applies.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GestureCancelTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var downTime = 0L

    private fun send(action: Int, at: Offset) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val event = MotionEvent.obtain(downTime, now, action, at.x, at.y, 0)
        rule.runOnUiThread { rule.activity.window.decorView.dispatchTouchEvent(event) }
        event.recycle()
        rule.waitForIdle()
    }

    private fun px(dp: Float) = with(rule.density) { dp.dp.toPx() }

    // Resize handles

    private val grid = GridSize(homeColumns = 4, homeRows = 5, dockSlots = 4)
    private val pos = ItemPos(Container.Home, 0, 0, 0)
    private val span = Span(2, 2)

    private fun widgetUi(): WidgetUi {
        val widgets = Widgets::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(RuntimeEnvironment.getApplication())
        return WidgetUi(widgets)
    }

    /** A 2×2 widget's handles on 80 dp cells; returns where its right handle is, in the window. */
    private fun handles(ui: WidgetUi, applied: MutableList<Pair<ItemPos, Span>>): () -> Offset {
        var origin = Offset.Zero
        rule.setContent {
            CompositionLocalProvider(LocalWidgetUi provides ui) {
                Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
                    ResizeHandles(
                        appWidgetId = 1,
                        spec = WidgetSizeSpec(minWidthDp = 40f, minHeightDp = 40f, resizeHorizontal = true),
                        pos = pos,
                        span = span,
                        shown = ui.resizing(1)?.span ?: span,
                        grid = grid,
                        cellW = 80.dp,
                        cellH = 80.dp,
                        canResize = { _, _ -> true },
                        apply = { p, s -> applied += p to s; true },
                    )
                }
            }
        }
        rule.waitForIdle()
        // The handle's box (twice its 28 dp reach) is drawn from the frame's right edge, half-way down.
        return { origin + Offset(px(80f * 2 + 28f), px(80f + 28f)) }
    }

    @Test
    fun `a cancelled resize isn't applied, and the widget goes back to its size`() {
        val ui = widgetUi().apply { selection = WidgetSelection.Selected(1) }
        val applied = mutableListOf<Pair<ItemPos, Span>>()
        val handle = handles(ui, applied)()

        send(MotionEvent.ACTION_DOWN, handle)
        send(MotionEvent.ACTION_MOVE, handle + Offset(px(50f), 0f))
        send(MotionEvent.ACTION_MOVE, handle + Offset(px(100f), 0f))
        assertEquals(Span(3, 2), ui.resizing(1)?.span)
        send(MotionEvent.ACTION_CANCEL, handle + Offset(px(100f), 0f))

        assertEquals(emptyList<Pair<ItemPos, Span>>(), applied)
        assertNull(ui.resize)
    }

    @Test
    fun `a resize let go is applied`() {
        val ui = widgetUi().apply { selection = WidgetSelection.Selected(1) }
        val applied = mutableListOf<Pair<ItemPos, Span>>()
        val handle = handles(ui, applied)()

        send(MotionEvent.ACTION_DOWN, handle)
        send(MotionEvent.ACTION_MOVE, handle + Offset(px(50f), 0f))
        send(MotionEvent.ACTION_MOVE, handle + Offset(px(100f), 0f))
        send(MotionEvent.ACTION_UP, handle + Offset(px(100f), 0f))

        assertEquals(listOf(pos to Span(3, 2)), applied)
    }

    // Icon drags ([iconGestures]: home, dock, folders, the widget picker; widgets track the same way)

    private val events = mutableListOf<String>()

    /**
     * An icon with [iconGestures]. With [consumeLifts], a parent consumes every lift in the
     * Initial pass, before the icon sees it: a real lift that comes already consumed is still
     * a lift (it has a MotionEvent), not a cancel.
     */
    private fun icon(consumeLifts: Boolean = false): Rect {
        var bounds = Rect.Zero
        rule.setContent {
            Box(
                Modifier.fillMaxSize().then(
                    if (!consumeLifts) Modifier else Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (!it.pressed) it.consume() }
                            }
                        }
                    },
                ),
            ) {
                Box(
                    Modifier
                        .size(100.dp)
                        .onGloballyPositioned { bounds = it.boundsInWindow() }
                        .iconGestures(
                            key = 1,
                            draggable = true,
                            onTap = { events += "tap" },
                            onLongPress = { events += "long-press" },
                            onDragStart = { events += "drag" },
                            onDrag = {},
                            onDragEnd = { events += "drop" },
                            onGestureEnd = { cancelled -> events += if (cancelled) "cancelled" else "lifted" },
                        ),
                )
            }
        }
        rule.waitForIdle()
        return bounds
    }

    private fun dragIcon(end: Int, consumeLifts: Boolean = false) {
        val start = icon(consumeLifts).center
        send(MotionEvent.ACTION_DOWN, start)
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        send(MotionEvent.ACTION_MOVE, start + Offset(px(60f), 0f))
        send(MotionEvent.ACTION_MOVE, start + Offset(px(120f), 0f))
        send(end, start + Offset(px(120f), 0f))
    }

    @Test
    fun `a cancelled icon drag isn't dropped`() {
        dragIcon(MotionEvent.ACTION_CANCEL)
        assertEquals(listOf("long-press", "drag", "cancelled"), events)
    }

    @Test
    fun `an icon drag let go is dropped`() {
        dragIcon(MotionEvent.ACTION_UP)
        assertEquals(listOf("long-press", "drag", "drop", "lifted"), events)
    }

    @Test
    fun `an icon drag let go is dropped even if its lift was consumed first`() {
        dragIcon(MotionEvent.ACTION_UP, consumeLifts = true)
        assertEquals(listOf("long-press", "drag", "drop", "lifted"), events)
    }

    // A shortcut dragged out of an app's long-press menu ([dragOutOfMenu])

    private fun dragOutOfMenu(end: Int) {
        var bounds = Rect.Zero
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .size(200.dp, 60.dp)
                        .onGloballyPositioned { bounds = it.boundsInWindow() }
                        .dragOutOfMenu(
                            key = 1,
                            onArmed = {},
                            onDragStart = { events += "drag" },
                            onDrag = {},
                            onDragEnd = { events += "drop" },
                            onGestureEnd = { cancelled -> events += if (cancelled) "cancelled" else "lifted" },
                        ),
                )
            }
        }
        rule.waitForIdle()
        val start = bounds.center
        send(MotionEvent.ACTION_DOWN, start)
        send(MotionEvent.ACTION_MOVE, start + Offset(px(40f), 0f))
        send(MotionEvent.ACTION_MOVE, start + Offset(px(80f), 0f))
        send(end, start + Offset(px(80f), 0f))
    }

    @Test
    fun `a cancelled drag out of a menu isn't dropped`() {
        dragOutOfMenu(MotionEvent.ACTION_CANCEL)
        assertEquals(listOf("drag", "cancelled"), events)
    }

    @Test
    fun `a drag out of a menu let go is dropped`() {
        dragOutOfMenu(MotionEvent.ACTION_UP)
        assertEquals(listOf("drag", "drop", "lifted"), events)
    }
}
