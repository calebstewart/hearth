package art.calebstew.launcher.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.R
import art.calebstew.launcher.data.sectionAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** A place the fast scroller jumps to: [label]'s apps (null: private space, a lock) from grid item [start]. */
@Immutable
internal data class ScrollSection(val label: String?, val start: Int)

/**
 * The drawer grid's fast scroller, as on Pixel: a thin track along the end edge that shows
 * while the list scrolls. Dragging along that edge (a [TouchWidth] strip, though the track is
 * thin) jumps the list to the section under the finger, with a bubble showing its letter and a
 * tick as it changes. Unused (and hidden) with fewer than two [sections] or a list that fits.
 *
 * The drag is watched in the Initial pass on the box around the grid, so taps and long-presses
 * still reach the icons under the strip, and the grid doesn't scroll and the tabs don't page
 * once the scroller has the drag. [onTouch] is told while a finger is down on the strip: the
 * root gesture handler must then leave vertical drags alone (they'd close the drawer).
 *
 * The track runs from the top to [bottomPadding] above the bottom, clear of the navigation bar
 * and the Pause work apps button. TalkBack users have the section headings instead.
 */
@Composable
internal fun FastScrollerBox(
    grid: LazyGridState,
    sections: List<ScrollSection>,
    bottomPadding: Dp,
    onTouch: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val drag = LocalDragController.current
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val usable = sections.size >= 2 && (grid.canScrollForward || grid.canScrollBackward)

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var section by remember { mutableStateOf<ScrollSection?>(null) }
    var trackPx by remember { mutableIntStateOf(0) }

    // Shown while the list scrolls (and a moment after) and while dragged.
    var recentlyScrolled by remember { mutableStateOf(false) }
    LaunchedEffect(grid) {
        snapshotFlow { grid.isScrollInProgress }.collectLatest { scrolling ->
            if (scrolling) {
                recentlyScrolled = true
            } else {
                delay(HIDE_DELAY_MS)
                recentlyScrolled = false
            }
        }
    }
    val alpha by animateFloatAsState(if (usable && (dragging || recentlyScrolled)) 1f else 0f, label = "fastScroller")

    val current by rememberUpdatedState(sections)
    val currentUsable by rememberUpdatedState(usable)
    val currentLtr by rememberUpdatedState(ltr)
    val currentOnTouch by rememberUpdatedState(onTouch)
    val currentBottom by rememberUpdatedState(bottomPadding)

    Box(
        modifier.pointerInput(grid) {
            val strip = TouchWidth.toPx()
            val top = TrackTop.toPx()
            val thumb = ThumbHeight.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val bottom = size.height - currentBottom.toPx() - TrackBottom.toPx()
                val x = down.position.x
                val onStrip = if (currentLtr) x >= size.width - strip else x <= strip
                if (!currentUsable || !onStrip || down.position.y !in top..bottom) return@awaitEachGesture

                fun jumpTo(y: Float) {
                    val travel = (bottom - top - thumb).coerceAtLeast(1f)
                    val fraction = ((y - top - thumb / 2) / travel).coerceIn(0f, 1f)
                    dragFraction = fraction
                    val sections = current
                    val index = sectionAt(sections.map { it.start }, fraction, grid.layoutInfo.totalItemsCount)
                    val target = sections.getOrNull(index) ?: return
                    if (target == section) return
                    if (section != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    section = target
                    // The first section from the very top, so whatever leads it (suggestions) shows too.
                    scope.launch { grid.scrollToItem(if (index == 0) 0 else target.start) }
                }

                currentOnTouch(true)
                try {
                    val slop = viewConfiguration.touchSlop
                    var total = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (dragging) change.consume()
                            break
                        }
                        if (!dragging) {
                            // Claimed above (a drawer in flight), or an icon long-pressed and now dragged.
                            if (change.isConsumed || drag.iconHeld || drag.session != null) break
                            total += change.positionChange()
                            if (abs(total.x) > slop && abs(total.x) >= abs(total.y)) break // horizontal: the tabs'
                            if (abs(total.y) <= slop) continue
                            section = null
                            dragging = true
                        }
                        change.consume()
                        jumpTo(change.position.y)
                    }
                } finally {
                    dragging = false
                    currentOnTouch(false)
                }
            }
        },
    ) {
        content()

        // Drawn only; the box above takes the touches. Nothing here for screen readers.
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier
                .matchParentSize()
                .padding(top = TrackTop, bottom = bottomPadding + TrackBottom)
                .onSizeChanged { trackPx = it.height }
                .graphicsLayer { this.alpha = alpha }
                .clearAndSetSemantics { },
        ) {
            val trackColor = colors.onSurface.copy(alpha = 0.12f)
            val thumbColor = colors.primary
            Canvas(Modifier.fillMaxSize()) {
                val width = TrackWidth.toPx()
                val inset = TrackInset.toPx()
                val left = if (layoutDirection == LayoutDirection.Ltr) size.width - inset - width else inset
                val radius = CornerRadius(width / 2)
                drawRoundRect(trackColor, Offset(left, 0f), Size(width, size.height), radius)
                val thumb = ThumbHeight.toPx()
                val fraction = if (dragging) dragFraction else grid.scrollFraction()
                val y = fraction * (size.height - thumb).coerceAtLeast(0f)
                drawRoundRect(thumbColor, Offset(left, y), Size(width, thumb), radius)
            }
            val shown = section
            if (dragging && shown != null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = BubbleGap)
                        .offset {
                            val thumb = ThumbHeight.toPx()
                            val center = dragFraction * (trackPx - thumb).coerceAtLeast(0f) + thumb / 2
                            IntOffset(0, (center - BubbleSize.toPx() / 2).roundToInt())
                        }
                        .size(BubbleSize)
                        .background(colors.primary, BubbleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (shown.label != null) {
                        Text(shown.label, style = MaterialTheme.typography.headlineMedium, color = colors.onPrimary)
                    } else {
                        Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(28.dp))
                    }
                }
            }
        }
    }
}

/** How far down the list is scrolled, 0 (top) to 1 (bottom), roughly: by item. */
private fun LazyGridState.scrollFraction(): Float {
    if (!canScrollBackward) return 0f
    if (!canScrollForward) return 1f
    val info = layoutInfo
    val scrollable = (info.totalItemsCount - info.visibleItemsInfo.size).coerceAtLeast(1)
    return (firstVisibleItemIndex.toFloat() / scrollable).coerceIn(0f, 1f)
}

/** The strip along the end edge that takes the scroller's drags: a full touch target. */
private val TouchWidth = 48.dp
private val TrackWidth = 4.dp
private val TrackInset = 6.dp
private val TrackTop = 8.dp
private val TrackBottom = 8.dp
private val ThumbHeight = 48.dp
private val BubbleSize = 64.dp

/** Between the bubble and the edge: clear of the finger on the track. */
private val BubbleGap = 56.dp

/** A teardrop pointing at the track (mirrored in right-to-left layouts). */
private val BubbleShape = RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomStartPercent = 50, bottomEndPercent = 10)

/** How long the track stays after the list stops. */
private const val HIDE_DELAY_MS = 1500L
