package art.calebstew.launcher.ui

import android.appwidget.AppWidgetProviderInfo
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.DockSlot
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.PlacedTile
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.WorkspaceItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Events from the activity, e.g. the Home button pressed while already home. */
sealed interface HomeEvent {
    data object HomePressed : HomeEvent
    data object Hidden : HomeEvent

    /** Something was placed on home page [page] (e.g. a new widget): show that page. */
    data class ShowPage(val page: Int) : HomeEvent
}

/**
 * @param onAddWidget called with the widget the user picked in the widget picker; the
 *   activity binds, configures and places it.
 */
@Composable
fun HomeScreen(vm: LauncherViewModel, events: Flow<HomeEvent>, onAddWidget: (AppWidgetProviderInfo) -> Unit) {
    val drawer = rememberDrawerState()
    val drawerContent = rememberDrawerContentState()
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val grid by vm.grid.collectAsStateWithLifecycle()
    val pages = rememberHomePages(vm)
    val drag = rememberDragController(grid) { session, target ->
        val placed = session.source as? DragSource.Placed
        val dropped = when (target) {
            is DropTarget.Cell -> {
                val landed = vm.drop(session.item, placed?.pos, target.pos)
                if (landed?.container == Container.Home) pages.showAfterDrop(landed.page)
                landed != null
            }
            DropTarget.Remove -> placed?.let { vm.remove(it.pos) } ?: false
            null -> false
        }
        if (dropped) haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
    }
    pages.isDragging = { drag.session != null }
    drag.homePage = { pages.pager.currentPage }
    drag.edgeWidthPx = with(LocalDensity.current) { PAGE_EDGE_WIDTH.toPx() }
    drag.widgetInsetPx = with(LocalDensity.current) { WidgetInset.toPx() }

    val widgetUi = remember { WidgetUi(vm.widgets) }
    DisposableEffect(widgetUi) { onDispose { widgetUi.clear() } }
    var pickerOpen by remember { mutableStateOf(false) }

    LaunchedEffect(events) {
        events.collect {
            drag.cancel()
            widgetUi.resizing = null
            pickerOpen = false
            when (it) {
                // Pixel: Home closes the drawer, or if home is already showing, goes to page 0.
                HomeEvent.HomePressed -> if (drawer.progress > 0f) drawer.close() else launch { pages.pager.animateScrollToPage(0) }
                HomeEvent.Hidden -> drawer.snapClosed()
                is HomeEvent.ShowPage -> {
                    drawer.snapClosed()
                    pages.showAfterDrop(it.page)
                }
            }
        }
    }

    PageTurnOnEdge(drag, pages.pager)
    WallpaperScroll(pages)

    // Starting a drag in the drawer closes it so the icon can be dropped on home, as Pixel.
    LaunchedEffect(drag) {
        snapshotFlow { drag.session != null }.distinctUntilChanged().filter { it }.collect {
            focusManager.clearFocus()
            keyboard?.hide()
            drawer.close()
            widgetUi.resizing = null
        }
    }

    // Resize mode ends when the page changes or the drawer starts to open.
    LaunchedEffect(widgetUi) {
        snapshotFlow { pages.pager.currentPage to (drawer.progress > 0f) }.distinctUntilChanged().collect {
            widgetUi.resizing = null
        }
    }

    // Only flips at the ends of a drag, so it doesn't recompose on every frame.
    val drawerShowing by remember { derivedStateOf { drawer.progress > 0f } }

    // Predictive back: the drawer sinks slightly with the back gesture, then closes or
    // springs back if the gesture is cancelled.
    PredictiveBackHandler(enabled = drawerShowing) { backEvents ->
        val start = drawer.progress
        try {
            backEvents.collect { e -> drawer.snapTo(start * (1f - BACK_PEEK * e.progress)) }
            drawer.close()
        } catch (e: CancellationException) {
            drawer.open()
            throw e
        }
    }

    val iconStyle = rememberIconStyle(vm.settings)

    CompositionLocalProvider(LocalDragController provides drag, LocalIconStyle provides iconStyle, LocalWidgetUi provides widgetUi) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val heightPx = constraints.maxHeight.toFloat()
            drawer.travelPx = heightPx
            val shadeTrigger = with(LocalDensity.current) { 16.dp.toPx() }

            Box(
                Modifier
                    .fillMaxSize()
                    .launcherGestures(
                        drawer = drawer,
                        isListAtTop = { drawerContent.isAtTop },
                        // Also while resizing a widget (its handles take vertical drags), and on
                        // a widget's list, which scrolls instead.
                        isIconHeld = {
                            drag.iconHeld || drag.session != null || widgetUi.resizing != null || drag.scrollableWidgetTouched
                        },
                        shadeTriggerPx = shadeTrigger,
                        onDrawerDragStart = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        },
                        // Read at call time: the gesture handler outlives recompositions.
                        onShade = { if (vm.settings.swipeDownForNotifications.value) vm.actions.expandNotifications() },
                    ),
            ) {
                HomeContent(
                    vm = vm,
                    pages = pages,
                    pagerEnabled = !drawerShowing,
                    onSearch = drawer::open, // opening focuses search anyway
                    onLongPressBackground = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onWidgets = { pickerOpen = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .hiddenFromAccessibility(drawerShowing)
                        .graphicsLayer {
                            val p = drawer.progress
                            alpha = 1f - p
                            translationY = -p * HOME_PARALLAX * heightPx
                        },
                )

                // While the drawer shows at all (open, animating, or following a finger), home
                // takes no touches: this layer is hit wherever the drawer isn't, so nothing
                // beneath it is. The root handler above still sees every event.
                if (drawerShowing) Box(Modifier.fillMaxSize().blockTouches())

                // Always composed (just parked off-screen) so the first swipe doesn't wait for
                // the app grid to build. With the drawer at the bottom, nothing on screen is hit.
                AppDrawer(
                    vm = vm,
                    drawer = drawer,
                    content = drawerContent,
                    modifier = Modifier
                        .fillMaxSize()
                        // A pane, so TalkBack announces "Apps" as it appears; out of the
                        // accessibility tree entirely while parked off-screen.
                        .then(if (drawerShowing) Modifier.semantics { paneTitle = "Apps" } else Modifier)
                        .hiddenFromAccessibility(!drawerShowing)
                        .graphicsLayer {
                            val p = drawer.progress
                            translationY = (1f - p) * heightPx
                            alpha = (p * 3f).coerceAtMost(1f)
                        },
                )

                DragOverlay(drag)

                if (pickerOpen) {
                    WidgetPicker(
                        vm,
                        onPick = { info ->
                            pickerOpen = false
                            onAddWidget(info)
                        },
                        onDismiss = { pickerOpen = false },
                    )
                }
            }
        }
    }
}

/**
 * A hit target over its whole bounds that handles nothing. In Compose, once a layout's
 * pointer input is hit, the siblings drawn beneath it aren't hit-tested at all, so this is
 * enough to shield them; ancestors (the root [launcherGestures]) still get every event.
 *
 * It doesn't consume: with nothing beneath hit, there's no one to hide events from. (The
 * root handler reads the Initial pass, before this layer, so it couldn't be starved anyway.)
 */
private fun Modifier.blockTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent()
    }
}

/**
 * While [hidden], removes this layer and everything in it from the accessibility tree:
 * home behind the drawer, or the drawer parked off-screen. Semantics only; pointer input
 * (including the root [launcherGestures] and drag-and-drop) is unaffected.
 */
private fun Modifier.hiddenFromAccessibility(hidden: Boolean): Modifier =
    if (hidden) clearAndSetSemantics {} else this

/** How far home content drifts up as the drawer opens (fraction of screen height). */
private const val HOME_PARALLAX = 0.06f

/** How far the drawer sinks while a back gesture is in progress (fraction of travel). */
private const val BACK_PEEK = 0.12f

/** Space between the home grid and the dock, where the page dots appear. */
private val PAGE_INDICATOR_HEIGHT = 12.dp

/** Scale of the icon under the finger while dragging. */
private const val DRAG_SCALE = 1.15f

@Composable
private fun HomeContent(
    vm: LauncherViewModel,
    pages: HomePages,
    pagerEnabled: Boolean,
    onSearch: () -> Unit,
    onLongPressBackground: () -> Unit,
    onWidgets: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val drag = LocalDragController.current
    var menuOpen by remember { mutableStateOf(false) }
    val openMenu = {
        onLongPressBackground()
        menuOpen = true
    }

    Box(
        modifier.pointerInput(Unit) {
            // A widget's views take its touches without consuming them where Compose can
            // see, so a long-press on a widget would reach here too: it has its own menu.
            detectTapGestures(onLongPress = { if (!drag.widgetTouched) openMenu() })
        },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            TopArea(onLongPress = openMenu, modifier = Modifier.fillMaxWidth())

            HomePager(
                vm,
                pages,
                pagerEnabled,
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )

            PageIndicator(
                pages,
                active = { drag.session != null },
                modifier = Modifier.fillMaxWidth().height(PAGE_INDICATOR_HEIGHT),
            )

            Dock(
                vm,
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .onGloballyPositioned { drag.dockArea = it },
            )

            Spacer(Modifier.height(12.dp))
            SearchPill(onClick = onSearch, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(16.dp))
        }

        Box(Modifier.align(Alignment.Center)) {
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Wallpaper & style") }, onClick = { menuOpen = false; vm.actions.openWallpaperPicker() })
                DropdownMenuItem(text = { Text("Widgets") }, onClick = { menuOpen = false; onWidgets() })
                DropdownMenuItem(text = { Text("Home settings") }, onClick = { menuOpen = false; vm.actions.openLauncherSettings() })
            }
        }
    }
}

/**
 * The home pages, swiped horizontally. Vertical swipes are claimed first by the root
 * [launcherGestures] handler, which lets horizontal ones through to the pager.
 */
@Composable
private fun HomePager(vm: LauncherViewModel, pages: HomePages, enabled: Boolean, modifier: Modifier = Modifier) {
    val items by vm.homeItems.collectAsStateWithLifecycle()
    val byPage = remember(items) { items.groupBy { it.pos.page } }
    val drag = LocalDragController.current
    val widgetUi = LocalWidgetUi.current
    LaunchedEffect(items) {
        widgetUi.retain(items.mapNotNullTo(HashSet()) { (it.tile as? Tile.Widget)?.item?.appWidgetId })
    }

    Box(modifier) {
        HorizontalPager(
            state = pages.pager,
            modifier = Modifier.fillMaxSize(),
            // Off while the drawer shows: horizontal swipes through gaps in the drawer (status
            // bar, around the search field) would otherwise page the hidden home screen.
            // Off while resizing a widget too, so handle drags don't turn the page.
            userScrollEnabled = enabled && widgetUi.resizing == null,
            // Keep every page composed: a dragged icon's gesture lives in its source page, so
            // that page must not be disposed when an edge drag turns away from it.
            beyondViewportPageCount = pages.count,
        ) { page ->
            HomeGrid(vm, page, byPage[page].orEmpty(), Modifier.fillMaxSize().padding(horizontal = 8.dp))
        }
        // The drop zone for the visible page: the same area as a page's grid, but fixed in
        // place while pages slide. No pointer input, so touches pass through to the pager.
        Spacer(
            Modifier
                .matchParentSize()
                .padding(horizontal = 8.dp)
                .onGloballyPositioned { drag.homeArea = it },
        )
    }
}

/** One home page: homeColumns x homeRows equal cells (size from settings). */
@Composable
private fun HomeGrid(vm: LauncherViewModel, page: Int, items: List<PlacedTile>, modifier: Modifier = Modifier) {
    val grid by vm.grid.collectAsStateWithLifecycle()
    val drag = LocalDragController.current
    val target by remember(drag) { derivedStateOf { (drag.target as? DropTarget.Cell)?.pos } }
    val widgetUi = LocalWidgetUi.current

    BoxWithConstraints(modifier) {
        val cellW = maxWidth / grid.homeColumns
        val cellH = maxHeight / grid.homeRows
        // Widgets are sized from the cells (and told their size in dp).
        LaunchedEffect(grid, cellW, cellH) { vm.onCellSize(grid, CellSize(cellW.value, cellH.value)) }

        target?.takeIf { it.container == Container.Home && it.page == page }?.let { pos ->
            val widgetSpan = drag.session?.takeIf { it.isWidget }?.span
            if (widgetSpan != null) {
                WidgetDropOutline(Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW * widgetSpan.x, cellH * widgetSpan.y).padding(WidgetInset))
            } else {
                Box(Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW, cellH), contentAlignment = Alignment.Center) {
                    DropOutline(showLabel = true)
                }
            }
        }

        items.forEach { (tile, pos, span) ->
            key(pos, tile.itemKey) {
                // Widgets fill their block; a placeholder for a multi-cell item is centred in
                // it (within the grid).
                val spanX = span.x.coerceIn(1, maxOf(1, grid.homeColumns - pos.x))
                val spanY = span.y.coerceIn(1, maxOf(1, grid.homeRows - pos.y))
                Box(
                    Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW * spanX, cellH * spanY),
                    contentAlignment = Alignment.Center,
                ) {
                    val remove = listOf(IconMenuAction("Remove") { vm.remove(pos) })
                    when (tile) {
                        is Tile.Widget -> Box(Modifier.fillMaxSize().padding(WidgetInset)) {
                            WidgetTile(tile, pos, span, cellW, cellH, vm, hidden = drag.isDragSource(pos))
                        }
                        is Tile.App -> AppIcon(
                            app = tile.app,
                            vm = vm,
                            onWallpaper = true,
                            dragSource = DragSource.Placed(pos),
                            hidden = drag.isDragSource(pos),
                            menuActions = remove,
                        )
                        is Tile.Shortcut -> ShortcutIcon(
                            shortcut = tile.shortcut,
                            pos = pos,
                            vm = vm,
                            hidden = drag.isDragSource(pos),
                            menuActions = remove,
                        )
                        is Tile.Unavailable -> UnavailableIcon(tile = tile, vm = vm, menuActions = remove)
                    }
                }
            }
        }

        // Resize mode: above everything on the page, so taps elsewhere end it.
        val resizing = widgetUi.resizing
        items.firstOrNull { (it.tile as? Tile.Widget)?.item?.appWidgetId == resizing }?.let { placed ->
            val info = (placed.tile as Tile.Widget).info ?: return@let
            WidgetResizeFrame(
                pos = placed.pos,
                span = placed.span,
                spec = vm.widgetSpec(info),
                grid = grid,
                cellW = cellW,
                cellH = cellH,
                vm = vm,
                onExit = { widgetUi.resizing = null },
            )
        }
    }
}

/** The dock: pinned apps in their slots, empty slots filled with suggestions. */
@Composable
private fun Dock(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    val slots by vm.dock.collectAsStateWithLifecycle()
    val drag = LocalDragController.current
    val target by remember(drag) { derivedStateOf { (drag.target as? DropTarget.Cell)?.pos } }

    Row(modifier) {
        slots.forEach { slot ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                DockIcon(vm, slot, hidden = drag.isDragSource(slot.pos))
                if (target == slot.pos) DropOutline(showLabel = false)
            }
        }
    }
}

@Composable
private fun DockIcon(vm: LauncherViewModel, slot: DockSlot, hidden: Boolean) {
    val app = when (val tile = slot.tile) {
        // Widgets never go in the dock; an empty slot just in case.
        null, is Tile.Widget -> {
            Spacer(Modifier.padding(vertical = 6.dp).size(IconSize))
            return
        }
        is Tile.Shortcut -> {
            ShortcutIcon(
                shortcut = tile.shortcut,
                pos = slot.pos,
                vm = vm,
                showLabel = false,
                hidden = hidden,
                menuActions = listOf(IconMenuAction("Remove from dock") { vm.remove(slot.pos) }),
            )
            return
        }
        is Tile.Unavailable -> {
            UnavailableIcon(
                tile = tile,
                vm = vm,
                showLabel = false,
                menuActions = listOf(IconMenuAction("Remove from dock") { vm.remove(slot.pos) }),
            )
            return
        }
        is Tile.App -> tile.app
    }
    AppIcon(
        app = app,
        vm = vm,
        onWallpaper = true,
        showLabel = false,
        // Dragging a suggestion pins a new placement; a pinned app moves.
        dragSource = if (slot.pinned) DragSource.Placed(slot.pos) else DragSource.New,
        hidden = hidden,
        menuActions = if (slot.pinned) {
            listOf(IconMenuAction("Remove from dock") { vm.remove(slot.pos) })
        } else {
            listOf(
                IconMenuAction("Pin to dock") { vm.drop(WorkspaceItem.App(app.key), null, slot.pos) },
                IconMenuAction("Add to home screen") { vm.addToHome(app.key) },
                IconMenuAction("Don't suggest app") { vm.dontSuggest(app) },
            )
        },
    )
}

/**
 * Top of the home screen: At a Glance normally; long-pressing its text opens the home menu
 * ([onLongPress]), like the background. While an already-placed app is being
 * dragged, the date fades out and a Remove target takes its place, as on Pixel.
 */
@Composable
private fun TopArea(onLongPress: () -> Unit, modifier: Modifier = Modifier) {
    val drag = LocalDragController.current
    val haptics = LocalHapticFeedback.current
    val removing by remember(drag) { derivedStateOf { drag.session?.source is DragSource.Placed } }
    val hovered by remember(drag) { derivedStateOf { drag.target == DropTarget.Remove } }
    val removeAlpha by animateFloatAsState(if (removing) 1f else 0f, tween(150), label = "removeAlpha")

    LaunchedEffect(hovered) {
        if (hovered) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    Box(modifier) {
        AtAGlance(
            onLongPress = onLongPress,
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .graphicsLayer { alpha = 1f - removeAlpha },
        )
        if (removeAlpha > 0f) {
            Box(
                Modifier
                    .matchParentSize()
                    .onGloballyPositioned { drag.removeArea = it }
                    .graphicsLayer { alpha = removeAlpha },
                contentAlignment = Alignment.Center,
            ) {
                RemovePill(hovered)
            }
        }
    }
}

@Composable
private fun RemovePill(hovered: Boolean) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(if (hovered) colors.errorContainer else colors.surfaceContainerHigh, label = "removeBg")
    val content by animateColorAsState(if (hovered) colors.onErrorContainer else colors.onSurface, label = "removeFg")
    val scale by animateFloatAsState(if (hovered) 1.08f else 1f, label = "removeScale")
    Row(
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(container)
            .padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_close), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
        Text("Remove", color = content, style = MaterialTheme.typography.titleMedium)
    }
}

/** The icon under the finger while dragging. */
@Composable
private fun DragOverlay(drag: DragController) {
    val session = drag.session ?: return
    val icon = session.icon ?: return
    if (session.isWidget) {
        // The widget's snapshot at full size, held where it was grabbed.
        Image(
            icon,
            contentDescription = null,
            modifier = Modifier
                .offset {
                    val p = session.pointer - session.grab
                    if (session.pointer.isSpecified) IntOffset(p.x.roundToInt(), p.y.roundToInt()) else IntOffset.Zero
                }
                .graphicsLayer {
                    alpha = 0.85f
                    shadowElevation = 12.dp.toPx()
                },
        )
        return
    }
    val half = with(LocalDensity.current) { (IconSize / 2).roundToPx() }
    Image(
        icon,
        contentDescription = null,
        modifier = Modifier
            .offset {
                val p = session.pointer
                if (p.isSpecified) IntOffset(p.x.roundToInt() - half, p.y.roundToInt() - half) else IntOffset.Zero
            }
            .size(IconSize)
            .graphicsLayer {
                scaleX = DRAG_SCALE
                scaleY = DRAG_SCALE
                shadowElevation = 12.dp.toPx()
                shape = CircleShape
                clip = false
            },
    )
}

@Composable
private fun SearchPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(Modifier.size(12.dp))
        Text("Search apps", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}
