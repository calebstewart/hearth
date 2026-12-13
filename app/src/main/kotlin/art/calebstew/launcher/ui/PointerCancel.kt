package art.calebstew.launcher.ui

import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange

/**
 * Whether [change], a pointer of this event that is no longer pressed, went up because the
 * gesture was cancelled (`ACTION_CANCEL`: a system gesture took over, the window lost touch
 * focus, a parent view intercepted it) rather than because the finger was lifted.
 *
 * Compose has no cancel event type: on `ACTION_CANCEL` each pointer input node is sent a
 * made-up event in which every pressed pointer goes up where it last was (a `Release`). Unlike
 * a real lift, that event has no [PointerEvent.motionEvent] (it isn't from one), and its
 * changes come already consumed, from the very first pass. A drag must not act on it as on a
 * lift (drop, apply a resize): a cancelled gesture puts things back.
 */
internal fun PointerEvent.isCancel(change: PointerInputChange): Boolean =
    !change.pressed && change.isConsumed && motionEvent == null
