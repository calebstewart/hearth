package art.calebstew.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.PlacedTile
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/*
 * The reflow preview (#74): while a dragged item hovers over occupied home cells, the items
 * in its way slide to where a drop would move them ([LauncherViewModel.reflowPreview]).
 * The drop works the reflow out again against the layout as it is then; this is only what
 * the user sees meanwhile.
 *
 * Precedence: on an icon's centre where a folder could be made, the folder wins (the cell is
 * [DragController.folderCandidate], its target doesn't reflow, and nothing moves); anywhere
 * else over occupied cells (including a widget's cells, and for a dragged widget), a reflow.
 */

/** How long the dragged item must stay on a cell before items move aside for it. */
private const val REFLOW_HOVER_MS = 100L

/**
 * How long a preview is kept after a drop, waiting for the new layout to show (it is only
 * shown while the layout it was made for is on screen, so this just tidies up).
 */
private const val REFLOW_KEEP_MS = 1_000L

/**
 * Keeps [DragController.reflow] up to date for the drag in progress, against the home
 * [items] on screen: worked out [REFLOW_HOVER_MS] after the target cell changes, and again
 * if [items] change. Leaving the home grid (or a drop on a folder) clears it at once.
 */
@Composable
internal fun ReflowPreviewEffect(vm: LauncherViewModel, drag: DragController, items: List<PlacedTile>) {
    LaunchedEffect(drag, items) {
        snapshotFlow {
            drag.session?.let { s ->
                s to (drag.target as? DropTarget.Cell)?.takeIf { it.reflow && it.pos.container == Container.Home }?.pos
            }
        }.distinctUntilChanged().collectLatest { query ->
            // No drag: the drop handler decides what becomes of the preview.
            val (session, pos) = query ?: return@collectLatest
            if (pos == null) {
                drag.reflow = null
                return@collectLatest
            }
            if (drag.reflow?.let { it.target == pos && it.basis === items } == true) return@collectLatest
            delay(REFLOW_HOVER_MS)
            // Off the main thread: the solver is bounded, but can take a few ms on a crowded page.
            val moves = withContext(Dispatchers.Default) { vm.reflowPreview(session.item, session.source.origin, pos, session.span) }
            drag.reflow = moves?.takeIf { it.isNotEmpty() }?.let { ReflowPreview(pos, it, items) }
        }
    }
    LaunchedEffect(drag) {
        snapshotFlow { drag.session == null && drag.reflow != null }.distinctUntilChanged().collectLatest { stale ->
            if (stale) {
                delay(REFLOW_KEEP_MS)
                drag.reflow = null
            }
        }
    }
}

/**
 * The offset (px) an item whose top-left cell is [pos] is drawn at, sliding to [movedTo]
 * (its cell in the reflow preview) or back to its own cell (null). Read it in a
 * `graphicsLayer` block, so the animation only redraws.
 */
@Composable
internal fun rememberReflowShift(pos: ItemPos, movedTo: ItemPos?, cellW: Dp, cellH: Dp): Animatable<Offset, AnimationVector2D> {
    val shift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val density = LocalDensity.current
    LaunchedEffect(movedTo, cellW, cellH, density) {
        val target = movedTo?.let {
            with(density) { Offset((cellW * (it.x - pos.x)).toPx(), (cellH * (it.y - pos.y)).toPx()) }
        } ?: Offset.Zero
        shift.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow))
    }
    return shift
}
