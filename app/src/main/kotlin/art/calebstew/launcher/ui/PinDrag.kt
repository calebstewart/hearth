package art.calebstew.launcher.ui

import android.content.ClipData
import android.content.ClipDescription
import android.graphics.Canvas
import android.graphics.Point
import android.util.Log
import android.view.View
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import art.calebstew.launcher.data.WorkspaceItem
import android.os.SystemClock
import java.security.SecureRandom

/**
 * A shortcut another app asked to pin, dragged from the pin sheet (`AddShortcutActivity`)
 * straight onto home (#124), as on Pixel. The sheet is a window of its own over that app,
 * so the drag is the system's (View.startDragAndDrop): the sheet starts it and brings home
 * to the front, and home's [pinDragTarget] takes it over and places the shortcut where it's
 * dropped. Both are in this process, so the request itself stays here ([PinDrags]); the
 * drag only carries its [id].
 *
 * [accept] accepts the app's request, which pins the shortcut: only on a drop on home, the
 * dock or a folder, and at most once.
 */
class PinDrag internal constructor(
    val id: Long,
    val item: WorkspaceItem.Shortcut,
    /** Drawn under the finger on home. */
    val icon: ImageBitmap?,
    private val acceptRequest: () -> Boolean,
) {
    private var accepted: Boolean? = null

    /** Accept the request: the first call does, later ones give the first's answer. */
    @Synchronized
    fun accept(): Boolean = accepted ?: runCatching(acceptRequest)
        .onFailure { Log.w(TAG, "accepting ${item.key.id} failed", it) }
        .getOrDefault(false)
        .also { accepted = it }

    private companion object {
        const val TAG = "PinDrag"
    }
}

/** The pin drag in progress, if any, shared by the pin sheet and home. */
object PinDrags {
    /** What a pin drag carries, so home tells it from any other drag. */
    const val MIME_TYPE = "application/vnd.art.calebstew.launcher.pin-shortcut"

    /**
     * How long after [begin] home may still take a pin drag up. The system hands the drag to
     * home's window as it appears, well within this; a drag that never reached home must not
     * be found by a later one.
     */
    const val START_WINDOW_MS = 10_000L

    /** Ids aren't guessable, so another app's drag can't pose as a pin drag. */
    private val random = SecureRandom()

    @Volatile
    private var current: PinDrag? = null

    @Volatile
    private var begunAt = 0L

    /** A new pin drag, replacing any earlier one (which never reached home). */
    @Synchronized
    fun begin(item: WorkspaceItem.Shortcut, icon: ImageBitmap?, accept: () -> Boolean): PinDrag =
        PinDrag(random.nextLong(), item, icon, accept).also {
            begunAt = SystemClock.uptimeMillis()
            current = it
        }

    /** Whether a pin drag has just begun, and home may be about to take it up. */
    val starting: Boolean
        get() = current != null && SystemClock.uptimeMillis() - begunAt <= START_WINDOW_MS

    /** The drag's data: no content, just the [PinDrag.id] as the label. */
    fun clipData(drag: PinDrag): ClipData =
        ClipData(ClipDescription(drag.id.toString(), arrayOf(MIME_TYPE)), ClipData.Item(""))

    /** The pin drag that [description] (a drag's) is of, if it's still in progress. */
    fun find(description: ClipDescription?): PinDrag? {
        if (!starting) return null
        val drag = current ?: return null
        if (description == null || !description.hasMimeType(MIME_TYPE)) return null
        return drag.takeIf { description.label?.toString() == it.id.toString() }
    }

    /** [drag] is over (dropped, cancelled, or never started). */
    @Synchronized
    fun end(drag: PinDrag) {
        if (current === drag) current = null
    }
}

/**
 * The system's drag shadow for a pin drag: nothing, as home draws the icon under the finger
 * itself (as Launcher3 does), and the sheet's window is gone a moment later.
 */
class InvisibleDragShadow(view: View) : View.DragShadowBuilder(view) {
    override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
        // Must not be empty.
        outShadowSize.set(1, 1)
        outShadowTouchPoint.set(0, 0)
    }

    override fun onDrawShadow(canvas: Canvas) = Unit
}

/**
 * Takes over a pin drag ([PinDrag]) that reaches home: from the moment it shows, it's an
 * ordinary drag of a new shortcut on [drag] (drop outlines, folders, page turns, *Cancel*),
 * and a drop calls [onDropped] with the target. A drag that ends otherwise (cancelled, or
 * let go off home) does nothing: the request isn't accepted. Positions are in the root's
 * coordinates, which this modifier's node (the whole window) shares.
 */
@Composable
fun Modifier.pinDragTarget(drag: DragController, onDropped: (PinDrag, DropTarget?) -> Unit): Modifier {
    val currentDropped by rememberUpdatedState(onDropped)
    val target = remember(drag) {
        object : DragAndDropTarget {
            var pin: PinDrag? = null
            var session: DragSession? = null

            /** Whether the drag controller's session is still this pin drag's. */
            val ours: Boolean get() = session != null && drag.session === session

            override fun onStarted(event: DragAndDropEvent) {
                val p = PinDrags.find(event.toAndroidDragEvent().clipDescription) ?: return
                pin = p
                drag.start(p.item, DragSource.New, p.icon, event.position(), onDropped = { t -> currentDropped(p, t) })
                session = drag.session
            }

            override fun onEntered(event: DragAndDropEvent) = move(event)

            override fun onMoved(event: DragAndDropEvent) = move(event)

            private fun move(event: DragAndDropEvent) {
                if (ours) drag.move(event.position())
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                if (!ours) return false
                drag.move(event.position())
                drag.end()
                session = null
                return true
            }

            override fun onEnded(event: DragAndDropEvent) {
                if (ours) drag.cancel()
                session = null
                pin?.let(PinDrags::end)
                pin = null
            }
        }
    }
    return dragAndDropTarget(
        shouldStartDragAndDrop = { PinDrags.find(it.toAndroidDragEvent().clipDescription) != null },
        target = target,
    )
}

private fun DragAndDropEvent.position(): Offset = toAndroidDragEvent().let { Offset(it.x, it.y) }
