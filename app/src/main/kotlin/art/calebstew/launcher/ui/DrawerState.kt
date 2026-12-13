package art.calebstew.launcher.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.data.DrawerTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Position of the all-apps drawer: 0 = closed (home), 1 = fully open.
 *
 * While a finger is down, [progress] is set directly from the drag, 1:1 with finger
 * movement. On release it settles with a spring that carries on from the finger's velocity.
 *
 * Read [progress] only inside draw/layout lambdas (e.g. `graphicsLayer { }`) so a drag
 * redraws the screen without recomposing it.
 */
class DrawerState(
    private val scope: CoroutineScope,
    private val flingThresholdPx: Float,
) {
    var progress by mutableFloatStateOf(0f)
        private set

    /**
     * Drag distance (px) for a full open/close: how far the drawer's search header moves
     * from home's pill spot to the top, so it follows the finger 1:1. Also the drawer's
     * translation when closed. State, as the drawer's graphics layer reads it.
     */
    var travelPx by mutableFloatStateOf(1f)

    /** Where the drawer is heading or resting. Composition reads this, not [progress]. */
    var target by mutableFloatStateOf(0f)
        private set

    val isOpen: Boolean get() = target == 1f

    /**
     * How the drawer was opened: [DrawerOpening.Tap] (the search pill) or
     * [DrawerOpening.Swipe] (a drag let go towards open); null while closed or closing. It
     * changes only when the drawer turns towards open, so a drag that goes back to open or a
     * cancelled back gesture doesn't count as opening again.
     */
    var opening by mutableStateOf<DrawerOpening?>(null)
        private set

    /**
     * Fully open and at rest: no finger on it and no animation running. A drag or a back
     * gesture clears it until the drawer comes to rest open again.
     */
    var isSettledOpen by mutableStateOf(false)
        private set

    private var animation: Job? = null

    /** Stop any running animation so a new touch can grab the drawer mid-flight. */
    fun stop() {
        animation?.cancel()
        isSettledOpen = false
    }

    /**
     * Called when a finger drag towards open passes [OPEN_THRESHOLD], past which letting go
     * (without a flick) opens the drawer ([settle]): home gives a haptic tick there (#128).
     */
    var onOpenThreshold: () -> Unit = {}

    /** Positive [deltaPx] = finger moving down (closing). */
    fun dragBy(deltaPx: Float) {
        animation?.cancel()
        isSettledOpen = false
        val before = progress
        progress = (progress - deltaPx / travelPx).coerceIn(0f, 1f)
        if (crossesOpenThreshold(before, progress)) onOpenThreshold()
    }

    fun snapTo(value: Float) {
        animation?.cancel()
        isSettledOpen = false
        progress = value.coerceIn(0f, 1f)
    }

    /**
     * Release after a drag with vertical [velocityPx] (positive = downwards). A deliberate
     * flick decides the direction. Otherwise the drawer goes to whichever end is nearer.
     */
    fun settle(velocityPx: Float) {
        val to = when {
            abs(velocityPx) > flingThresholdPx -> if (velocityPx < 0) 1f else 0f
            else -> if (progress > OPEN_THRESHOLD) 1f else 0f
        }
        if (to == 1f && !isOpen) opening = DrawerOpening.Swipe
        animateTo(to, velocityPx)
    }

    /** A predictive back gesture starts while the drawer shows. */
    fun startBack() = BackGesture()

    /**
     * Predictive back on the drawer: it sinks slightly as the gesture goes on, then closes.
     * If the gesture is cancelled, it goes back to where it was heading when the gesture
     * started: open, or on its way closed (#110).
     */
    inner class BackGesture internal constructor() {
        private val start = progress
        private val before = target

        /** The gesture is [fraction] (0 to 1) of the way along. */
        fun onProgress(fraction: Float) = snapTo(start * (1f - BACK_PEEK * fraction))

        fun onBack() = close()

        fun onCancel() = animateTo(before)
    }

    /** Opens the drawer from a tap on the search pill. */
    fun open() {
        if (!isOpen) opening = DrawerOpening.Tap
        animateTo(1f)
    }

    fun close() = animateTo(0f)

    fun snapClosed() {
        animation?.cancel()
        target = 0f
        opening = null
        isSettledOpen = false
        progress = 0f
    }

    private fun animateTo(to: Float, velocityPx: Float = 0f) {
        animation?.cancel()
        target = to
        if (to == 0f) opening = null
        isSettledOpen = false
        animation = scope.launch {
            animate(
                initialValue = progress,
                targetValue = to,
                // Carry the finger's speed into the spring so release feels continuous.
                initialVelocity = -velocityPx / travelPx,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 400f),
            ) { value, _ -> progress = value }
            // Not reached if cancelled (a finger grabbed the drawer, or another target).
            isSettledOpen = to == 1f
        }
    }
}

/** How the drawer was opened, which decides whether search takes focus ([DrawerState.opening]). */
enum class DrawerOpening {
    /** The search pill was tapped: search gets focus and the keyboard straight away. */
    Tap,

    /** Swiped open: search gets focus once the drawer settles, if the setting is on (#123). */
    Swipe,
}

/**
 * What the drawer shows and where its lists are scrolled: the search query, the
 * Personal/Work pager, and one grid per tab plus one for search results.
 *
 * Hoisted so the root gesture handler can ask [isAtTop] about whichever list is on screen.
 */
@Stable
class DrawerContentState {
    val query = TextFieldState()

    /** Tabs in pager order; set by the drawer from the profiles present. */
    var tabs by mutableStateOf(listOf(DrawerTab.Personal))
        internal set

    val pager = PagerState { tabs.size }

    val searching: Boolean get() = query.text.isNotBlank()

    /** Search results span every profile, so they get their own grid outside the pager. */
    val searchGrid = LazyGridState()
    private val tabGrids = DrawerTab.entries.associateWith { LazyGridState() }

    fun grid(tab: DrawerTab): LazyGridState = tabGrids.getValue(tab)

    /** The tab currently on screen when not searching. */
    val currentTab: DrawerTab
        get() = tabs[pager.currentPage.coerceIn(0, tabs.lastIndex)]

    /** The grid currently on screen. */
    val current: LazyGridState get() = if (searching) searchGrid else grid(currentTab)

    val isAtTop: Boolean get() = !current.canScrollBackward

    /**
     * True while a finger is down on a tab's fast scroller ([FastScrollerBox]). Its vertical
     * drags scroll the list, so the root gesture handler mustn't take them to close the drawer.
     */
    var fastScrollerTouched = false

    /**
     * Back to the first tab with every list at the top. requestScroll* (rather than
     * scrollTo*) applies on the next layout pass and overrides the grid's habit of keeping
     * the first visible item in view by key.
     */
    fun reset() {
        pager.requestScrollToPage(0)
        searchGrid.requestScrollToItem(0)
        tabGrids.values.forEach { it.requestScrollToItem(0) }
    }
}

/** How far open the drawer must be for a slow release to open it ([DrawerState.settle]). */
internal const val OPEN_THRESHOLD = 0.5f

/** Whether a drag from [before] to [after] (progress) passed [OPEN_THRESHOLD] towards open. */
internal fun crossesOpenThreshold(before: Float, after: Float): Boolean = before <= OPEN_THRESHOLD && after > OPEN_THRESHOLD

/** How far the drawer sinks while a back gesture is in progress (fraction of travel). */
private const val BACK_PEEK = 0.12f

@Composable
fun rememberDrawerContentState(): DrawerContentState = remember { DrawerContentState() }

@Composable
fun rememberDrawerState(): DrawerState {
    val scope = rememberCoroutineScope()
    val flingThreshold = with(LocalDensity.current) { 250.dp.toPx() } // per second
    return remember { DrawerState(scope, flingThreshold) }
}
