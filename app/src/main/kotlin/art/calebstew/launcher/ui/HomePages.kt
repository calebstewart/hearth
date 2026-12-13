package art.calebstew.launcher.ui

import android.app.WallpaperManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

/** Width of the zone at each side of the home grid that turns the page during a drag. */
val PAGE_EDGE_WIDTH = 20.dp

/** How long a dragged icon must rest at the edge before the page turns, and between turns. */
private const val PAGE_TURN_DWELL_MS = 500L
private const val PAGE_TURN_REPEAT_MS = 900L

/**
 * The home pages shown by the pager.
 *
 * While an icon is being dragged there is one extra, empty page after the last: dropping
 * there is how a new page is made. It goes away when the drag ends unless something was
 * dropped on it.
 */
@Stable
class HomePages internal constructor(private val stored: State<Int>) {
    /** Set by the screen: whether an icon is being dragged. Read from snapshot state. */
    var isDragging: () -> Boolean = { false }

    /** Page to show once a drop has reached the stored layout. */
    private var pendingPage by mutableStateOf<Int?>(null)

    /** Pages in the stored layout (at least one). */
    val storedCount: Int get() = stored.value

    /** Pages shown, including the spare page while dragging. */
    val count: Int
        get() = maxOf(storedCount + if (isDragging()) 1 else 0, (pendingPage ?: 0) + 1)

    lateinit var pager: PagerState
        internal set

    /**
     * Show [page] after a drop. The layout update reaches the UI asynchronously, so keep
     * enough pages until it does (otherwise the pager would clamp off a just-created page).
     */
    fun showAfterDrop(page: Int) {
        pendingPage = page
    }

    internal suspend fun followDrops() {
        snapshotFlow { pendingPage?.takeIf { it < storedCount } }.filterNotNull().collect {
            pager.scrollToPage(it)
            pendingPage = null
        }
    }
}

@Composable
fun rememberHomePages(vm: LauncherViewModel): HomePages {
    val stored = vm.homePageCount.collectAsStateWithLifecycle()
    val pages = remember(stored) { HomePages(stored) }
    pages.pager = rememberPagerState { pages.count }
    LaunchedEffect(pages) { pages.followDrops() }
    return pages
}

/** Turns the page while a dragged icon is held at the left or right edge of the grid. */
@Composable
fun PageTurnOnEdge(drag: DragController, pager: PagerState) {
    LaunchedEffect(drag, pager) {
        snapshotFlow { drag.edge }.collectLatest { direction ->
            if (direction == 0) return@collectLatest
            delay(PAGE_TURN_DWELL_MS)
            while (true) {
                val next = pager.currentPage + direction
                if (next !in 0 until pager.pageCount) break
                // Finish the turn even if the icon leaves the edge or is dropped meanwhile:
                // a cancelled animation would leave the pager stuck between two pages.
                withContext(NonCancellable) { pager.animateScrollToPage(next) }
                delay(PAGE_TURN_REPEAT_MS)
            }
        }
    }
}

/**
 * Scrolls the wallpaper with the pages, as Pixel does, via [WallpaperManager.setWallpaperOffsets].
 * A wallpaper cropped to the screen doesn't move; wider ones and live wallpapers do. With a
 * single page the wallpaper stays centred.
 */
@Composable
fun WallpaperScroll(pages: HomePages) {
    val view = LocalView.current
    LaunchedEffect(pages, view) {
        val wallpaper = WallpaperManager.getInstance(view.context)
        snapshotFlow { (pages.pager.currentPage + pages.pager.currentPageOffsetFraction) to pages.storedCount }
            .collect { (position, count) ->
                val token = view.windowToken ?: return@collect
                if (count > 1) {
                    val step = 1f / (count - 1)
                    wallpaper.setWallpaperOffsetSteps(step, 1f)
                    wallpaper.setWallpaperOffsets(token, (position * step).coerceIn(0f, 1f), 0.5f)
                } else {
                    wallpaper.setWallpaperOffsetSteps(0f, 1f)
                    wallpaper.setWallpaperOffsets(token, 0.5f, 0.5f)
                }
            }
    }
}

/** How long the page dots stay after the pages come to rest on another page. */
internal const val PAGE_DOTS_AFTER_CHANGE_MS = 1_000L

/**
 * Page dots, shown only while swiping between pages or dragging an icon (and briefly after),
 * and for [PAGE_DOTS_AFTER_CHANGE_MS] after the pages come to rest on another page (Home
 * going back to the first, a drop showing its page, ...), so they don't clutter the home
 * screen. [onPageChanged] is called then too (home's haptic tick).
 *
 * For screen readers they read "Page N of M", and say it as a polite live region whenever
 * the pages come to rest on another page (#128). Only then: not as the count changes while
 * dragging (the spare page), nor as they first show.
 */
@Composable
fun PageIndicator(pages: HomePages, active: () -> Boolean, modifier: Modifier = Modifier, onPageChanged: () -> Unit = {}) {
    val resources = LocalContext.current.resources
    fun describe(page: Int) = resources.getString(R.string.home_page, page + 1, pages.count.coerceAtLeast(page + 1))
    var afterChange by remember(pages) { mutableStateOf(false) }
    var description by remember(pages) { mutableStateOf(describe(pages.pager.settledPage)) }
    val currentOnPageChanged by rememberUpdatedState(onPageChanged)
    LaunchedEffect(pages) {
        snapshotFlow { pages.pager.settledPage }.drop(1).collectLatest { page ->
            description = describe(page)
            currentOnPageChanged()
            afterChange = true
            delay(PAGE_DOTS_AFTER_CHANGE_MS)
            afterChange = false
        }
    }
    val visible by remember(pages) {
        derivedStateOf { pages.count > 1 && (pages.pager.isScrollInProgress || active() || afterChange) }
    }
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) tween(150) else tween(300, delayMillis = 300),
        label = "pageDots",
    )
    Box(
        modifier
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            }
            .graphicsLayer { this.alpha = alpha },
        contentAlignment = Alignment.Center,
    ) {
        if (alpha > 0f) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(pages.count) { page ->
                    val selected = page == pages.pager.currentPage
                    Box(
                        Modifier
                            .size(if (selected) 8.dp else 6.dp)
                            .background(Color.White.copy(alpha = if (selected) 1f else 0.5f), CircleShape),
                    )
                }
            }
        }
    }
}
