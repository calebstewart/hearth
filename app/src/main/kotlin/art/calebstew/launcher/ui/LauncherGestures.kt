package art.calebstew.launcher.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

private enum class Mode { Undecided, Drawer, Shade }

/**
 * Root-level vertical gesture handling for home and the drawer, in the spirit of
 * Launcher3's touch controllers.
 *
 * It sits on the root, which never moves, and watches events in the *Initial* pass,
 * before children see them. That gives two things:
 *  - finger deltas are in fixed screen coordinates, so the drawer tracks the finger 1:1.
 *    A handler on a layer that is itself moving sees shrinking deltas and lags.
 *  - once a vertical drag is claimed, events are consumed, which cancels child presses
 *    and scrolls. Taps, long-presses and list scrolling still reach children otherwise.
 *
 * Which gestures are claimed:
 *  - drawer closed: swipe up drags the drawer; swipe down opens the notification shade;
 *  - drawer open: swipe down while the list is at the top drags the drawer closed;
 *  - drawer moving: any touch grabs it where it is;
 *  - never once an icon has been long-pressed (that becomes an icon drag);
 *  - never horizontal swipes: those reach the home pager.
 *
 * The loop is keyed on [drawer] alone, but always uses the latest of the other arguments.
 */
@Composable
fun Modifier.launcherGestures(
    drawer: DrawerState,
    isListAtTop: () -> Boolean,
    /** True while an icon has been long-pressed: that gesture belongs to the icon. */
    isIconHeld: () -> Boolean,
    shadeTriggerPx: Float,
    onDrawerDragStart: () -> Unit,
    onShade: () -> Unit,
): Modifier {
    val listAtTop by rememberUpdatedState(isListAtTop)
    val iconHeld by rememberUpdatedState(isIconHeld)
    val shadeTrigger by rememberUpdatedState(shadeTriggerPx)
    val drawerDragStart by rememberUpdatedState(onDrawerDragStart)
    val shade by rememberUpdatedState(onShade)
    return launcherGestureInput(
        drawer,
        isListAtTop = { listAtTop() },
        isIconHeld = { iconHeld() },
        shadeTriggerPx = { shadeTrigger },
        onDrawerDragStart = { drawerDragStart() },
        onShade = { shade() },
    )
}

private fun Modifier.launcherGestureInput(
    drawer: DrawerState,
    isListAtTop: () -> Boolean,
    isIconHeld: () -> Boolean,
    shadeTriggerPx: () -> Float,
    onDrawerDragStart: () -> Unit,
    onShade: () -> Unit,
): Modifier = pointerInput(drawer) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val slop = viewConfiguration.touchSlop
        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }

        val startProgress = drawer.progress
        val inFlight = startProgress > 0f && startProgress < 1f
        var mode = Mode.Undecided
        if (inFlight) {
            drawer.stop()
            mode = Mode.Drawer
            onDrawerDragStart()
        }

        var total = Offset.Zero
        var shadeFired = false

        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            tracker.addPosition(change.uptimeMillis, change.position)

            if (!change.pressed) {
                if (mode == Mode.Drawer) {
                    change.consume()
                    drawer.settle(tracker.calculateVelocity().y)
                }
                break
            }

            val delta = change.positionChange()
            when (mode) {
                Mode.Undecided -> {
                    total += delta
                    val vertical = abs(total.y) > slop && abs(total.y) > abs(total.x)
                    if (!vertical) {
                        if (abs(total.x) > slop) break // horizontal: not ours
                        continue
                    }
                    if (isIconHeld()) break
                    val drawerClosed = startProgress == 0f
                    mode = when {
                        drawerClosed && total.y > 0 -> Mode.Shade
                        drawerClosed -> Mode.Drawer
                        total.y > 0 && isListAtTop() -> Mode.Drawer
                        else -> break // let the list scroll
                    }
                    change.consume()
                    if (mode == Mode.Drawer) {
                        onDrawerDragStart()
                        // Count only the movement beyond the slop so the drawer doesn't jump.
                        drawer.dragBy(total.y - slop * Math.signum(total.y))
                    }
                }

                Mode.Drawer -> {
                    change.consume()
                    drawer.dragBy(delta.y)
                }

                Mode.Shade -> {
                    change.consume()
                    total += delta
                    // Open the shade as soon as the intent is clear, not on release. The shade
                    // can't follow the finger: that needs SystemUI's private launcher channel.
                    if (!shadeFired && total.y > slop + shadeTriggerPx()) {
                        shadeFired = true
                        onShade()
                    }
                }
            }
        }
    }
}
