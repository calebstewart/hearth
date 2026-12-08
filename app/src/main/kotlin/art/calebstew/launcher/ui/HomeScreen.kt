package art.calebstew.launcher.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import art.calebstew.launcher.R
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.ROW_SIZE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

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

    LaunchedEffect(events) {
        events.collect {
            when (it) {
                HomeEvent.HomePressed -> drawer.close()
                HomeEvent.Hidden -> drawer.snapClosed()
            }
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
        }
    }
}

/** How far home content drifts up as the drawer opens (fraction of screen height). */
private const val HOME_PARALLAX = 0.06f

/** How far the drawer sinks while a back gesture is in progress (fraction of travel). */
private const val BACK_PEEK = 0.12f

@Composable
private fun HomeContent(
    vm: LauncherViewModel,
    onSearch: () -> Unit,
    onLongPressBackground: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dock by vm.dock.collectAsStateWithLifecycle()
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
            AtAGlance(Modifier.padding(horizontal = 24.dp, vertical = 24.dp))
            Spacer(Modifier.weight(1f))

            // Dock: pinned apps, remaining slots filled with suggestions.
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                dock.forEach { item ->
                    AppIcon(
                        app = item.app,
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        onWallpaper = true,
                        showLabel = false,
                        menuActions = if (item.pinned) {
                            listOf(IconMenuAction("Remove from dock") { vm.unpin(item.app.key) })
                        } else {
                            listOf(
                                IconMenuAction("Pin to dock") { vm.pin(item.app.key) },
                                IconMenuAction("Don't suggest app") { vm.dontSuggest(item.app) },
                            )
                        },
                    )
                }
                repeat(ROW_SIZE - dock.size) { Spacer(Modifier.weight(1f)) }
            }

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
