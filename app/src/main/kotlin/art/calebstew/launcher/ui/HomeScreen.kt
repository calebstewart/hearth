package art.calebstew.launcher.ui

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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.DockSlot
import art.calebstew.launcher.GRID
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.PlacedApp
import art.calebstew.launcher.R
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Events from the activity, e.g. the Home button pressed while already home. */
sealed interface HomeEvent {
    data object HomePressed : HomeEvent
    data object Hidden : HomeEvent
}

@Composable
fun HomeScreen(vm: LauncherViewModel, events: Flow<HomeEvent>) {
    val drawer = rememberDrawerState()
    val gridState = rememberLazyGridState()
    var searchFocusRequested by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val drag = rememberDragController(GRID) { session, target ->
        val placed = session.source as? DragSource.Placed
        val dropped = when (target) {
            is DropTarget.Cell -> vm.drop(session.app.key, placed?.pos, target.pos)
            DropTarget.Remove -> placed?.let { vm.remove(it.pos) } ?: false
            null -> false
        }
        if (dropped) haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
    }

    LaunchedEffect(events) {
        events.collect {
            drag.cancel()
            when (it) {
                HomeEvent.HomePressed -> drawer.close()
                HomeEvent.Hidden -> drawer.snapClosed()
            }
        }
    }

    // Starting a drag in the drawer closes it so the icon can be dropped on home, as Pixel.
    LaunchedEffect(drag) {
        snapshotFlow { drag.session != null }.distinctUntilChanged().filter { it }.collect {
            focusManager.clearFocus()
            keyboard?.hide()
            drawer.close()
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

    CompositionLocalProvider(LocalDragController provides drag) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val heightPx = constraints.maxHeight.toFloat()
            drawer.travelPx = heightPx
            val shadeTrigger = with(LocalDensity.current) { 16.dp.toPx() }

            Box(
                Modifier
                    .fillMaxSize()
                    .launcherGestures(
                        drawer = drawer,
                        isListAtTop = { !gridState.canScrollBackward },
                        isIconHeld = { drag.iconHeld || drag.session != null },
                        shadeTriggerPx = shadeTrigger,
                        onDrawerDragStart = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        },
                        onShade = vm.actions::expandNotifications,
                    ),
            ) {
                HomeContent(
                    vm = vm,
                    onSearch = {
                        searchFocusRequested = true
                        drawer.open()
                    },
                    onLongPressBackground = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = drawer.progress
                            alpha = 1f - p
                            translationY = -p * HOME_PARALLAX * heightPx
                        },
                )

                // Always composed (just parked off-screen) so the first swipe doesn't wait for
                // the app grid to build. With the drawer at the bottom, nothing on screen is hit.
                AppDrawer(
                    vm = vm,
                    drawer = drawer,
                    gridState = gridState,
                    requestSearchFocus = searchFocusRequested,
                    onSearchFocusHandled = { searchFocusRequested = false },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = drawer.progress
                            translationY = (1f - p) * heightPx
                            alpha = (p * 3f).coerceAtMost(1f)
                        },
                )

                DragOverlay(drag)
            }
        }
    }
}

/** How far home content drifts up as the drawer opens (fraction of screen height). */
private const val HOME_PARALLAX = 0.06f

/** How far the drawer sinks while a back gesture is in progress (fraction of travel). */
private const val BACK_PEEK = 0.12f

/** Scale of the icon under the finger while dragging. */
private const val DRAG_SCALE = 1.15f

@Composable
private fun HomeContent(
    vm: LauncherViewModel,
    onSearch: () -> Unit,
    onLongPressBackground: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val drag = LocalDragController.current
    var menuOpen by remember { mutableStateOf(false) }

    Box(
        modifier.pointerInput(Unit) {
            detectTapGestures(onLongPress = {
                onLongPressBackground()
                menuOpen = true
            })
        },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            TopArea(Modifier.fillMaxWidth())

            HomeGrid(
                vm,
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .onGloballyPositioned { drag.homeArea = it },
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
                DropdownMenuItem(text = { Text("Suggestion access") }, onClick = { menuOpen = false; vm.actions.openUsageAccessSettings() })
                DropdownMenuItem(text = { Text("Default home app") }, onClick = { menuOpen = false; vm.actions.openHomeSettings() })
            }
        }
    }
}

/** The home-screen grid: GRID.homeColumns x GRID.homeRows equal cells. */
@Composable
private fun HomeGrid(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    val items by vm.homeItems.collectAsStateWithLifecycle()
    val drag = LocalDragController.current
    val target by remember(drag) { derivedStateOf { (drag.target as? DropTarget.Cell)?.pos } }

    BoxWithConstraints(modifier) {
        val cellW = maxWidth / GRID.homeColumns
        val cellH = maxHeight / GRID.homeRows

        target?.takeIf { it.container == Container.Home }?.let { pos ->
            DropHighlight(Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW, cellH))
        }

        items.forEach { (app, pos) ->
            key(pos, app.key) {
                Box(
                    Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW, cellH),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(
                        app = app,
                        vm = vm,
                        onWallpaper = true,
                        dragSource = DragSource.Placed(pos),
                        hidden = drag.isDragSource(pos),
                        menuActions = listOf(IconMenuAction("Remove") { vm.remove(pos) }),
                    )
                }
            }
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
                if (target == slot.pos) DropHighlight(Modifier.matchParentSize())
                DockIcon(vm, slot, hidden = drag.isDragSource(slot.pos))
            }
        }
    }
}

@Composable
private fun DockIcon(vm: LauncherViewModel, slot: DockSlot, hidden: Boolean) {
    val app = slot.app
    if (app == null) {
        Spacer(Modifier.size(IconSize).padding(vertical = 6.dp))
        return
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
                IconMenuAction("Pin to dock") { vm.drop(app.key, null, slot.pos) },
                IconMenuAction("Add to home screen") { vm.addToHome(app.key) },
                IconMenuAction("Don't suggest app") { vm.dontSuggest(app) },
            )
        },
    )
}

@Composable
private fun DropHighlight(modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.22f)),
    )
}

/**
 * Top of the home screen: At a Glance normally. While an already-placed app is being
 * dragged, the date fades out and a Remove target takes its place, as on Pixel.
 */
@Composable
private fun TopArea(modifier: Modifier = Modifier) {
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
            Modifier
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

/** Minimal "At a glance": the date, refreshed at midnight. */
@Composable
private fun AtAGlance(modifier: Modifier = Modifier) {
    val date by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            val now = java.time.LocalDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay()
            delay(java.time.Duration.between(now, nextMidnight).toMillis() + 1000)
        }
    }
    val formatter = remember { DateTimeFormatter.ofPattern("EEE, MMM d") }
    Text(
        text = date.format(formatter),
        style = MaterialTheme.typography.titleLarge.onWallpaper(),
        modifier = modifier,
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
