package art.calebstew.launcher.ui

import android.appwidget.AppWidgetProviderInfo
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.DockSlot
import art.calebstew.launcher.FolderDrop
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.PlacedTile
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.CellSize
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.UnavailableReason
import art.calebstew.launcher.data.ItemOrigin
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Events from the activity, e.g. the Home button pressed while already home. */
sealed interface HomeEvent {
    data object HomePressed : HomeEvent
    data object Hidden : HomeEvent

    /** Something was placed on home page [page] (e.g. a new widget): show that page. */
    data class ShowPage(val page: Int) : HomeEvent

    /** Home is visible again after another app (started after being stopped): reveal it ([HomeReveal]). */
    data object Returned : HomeEvent
}

/**
 * @param onAddWidget called with the widget the user picked in the widget picker, and the
 *   home cell it was dragged to (null when tapped); the activity binds, configures and
 *   places it.
 * @param onReAddWidget called with the home position of a *Re-add widget* placeholder the
 *   user tapped ([RestoredWidget]); the activity adds that widget again in its place.
 * @param reveal home's animation as it comes back from an app, started by [HomeEvent.Returned].
 */
@Composable
fun HomeScreen(
    vm: LauncherViewModel,
    events: Flow<HomeEvent>,
    onAddWidget: (AppWidgetProviderInfo, ItemPos?) -> Unit,
    onReAddWidget: (ItemPos) -> Unit = {},
    reveal: HomeReveal = remember { HomeReveal() },
) {
    val drawer = rememberDrawerState()
    val drawerContent = rememberDrawerContentState()
    val haptics = rememberLauncherHaptics()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val grid by vm.grid.collectAsStateWithLifecycle()
    val pages = rememberHomePages(vm)
    val wallpaper = rememberWallpaperCommands()
    val drag = rememberDragController(grid) { session, target ->
        val source = session.source
        fun landed(pos: ItemPos?): Boolean {
            if (pos?.container == Container.Home) pages.showAfterDrop(pos.page)
            return pos != null
        }
        val dropped = when (target) {
            is DropTarget.Cell -> landed(vm.drop(session.item, source.origin, target.pos, reflow = target.reflow))
            is DropTarget.IntoFolder -> landed(vm.drop(session.item, source.origin, target.pos, intoFolder = true))
            is DropTarget.FolderSlot ->
                (source as? DragSource.InFolder)?.let { vm.moveInFolder(it.folderPos, it.index, target.index, session.item) } ?: false
            DropTarget.Remove -> when (source) {
                is DragSource.Placed -> vm.remove(source.pos)
                is DragSource.InFolder -> vm.removeFromFolder(source.folderPos, source.index, session.item)
                // Cancel: nothing was placed yet.
                DragSource.New -> false
            }
            // The icon goes back to its place either way; an uninstalled app's icons go
            // once the system reports it gone.
            DropTarget.AppInfo -> (session.item as? WorkspaceItem.App)?.let(vm::appInfo) ?: false
            DropTarget.Uninstall -> (session.item as? WorkspaceItem.App)?.let(vm::uninstall) ?: false
            null -> false
        }
        if (dropped) haptics.perform(HapticEvent.Drop)
        // As Launcher3: an item landing on home or the dock tells the wallpaper where.
        if (dropped && (target is DropTarget.Cell || target is DropTarget.IntoFolder)) wallpaper.drop(session.pointer)
        dropped
    }
    // A shortcut dragged here from the pin sheet (#124): placed, and its request accepted,
    // only if it lands somewhere; *Cancel* or letting go elsewhere leaves it unaccepted.
    val context = LocalContext.current
    val onPinDropped: (PinDrag, DropTarget?) -> Unit = { pin, target ->
        val landed = when (target) {
            is DropTarget.Cell -> vm.dropPinRequest(pin.item, pin::accept, target.pos, reflow = target.reflow)
            is DropTarget.IntoFolder -> vm.dropPinRequest(pin.item, pin::accept, target.pos, intoFolder = true)
            else -> null
        }
        if (landed != null) {
            haptics.perform(HapticEvent.Drop)
            if (landed.container == Container.Home) pages.showAfterDrop(landed.page)
        } else if (target is DropTarget.Cell || target is DropTarget.IntoFolder) {
            Toast.makeText(context, R.string.add_shortcut_failed, Toast.LENGTH_SHORT).show()
        }
    }
    pages.isDragging = { drag.session != null }
    drag.homePage = { pages.pager.currentPage }
    drag.showPage = pages::showAfterDrop
    // Where *Add to home screen* puts an app (#128).
    LaunchedEffect(pages) {
        snapshotFlow { pages.pager.settledPage }.collect { vm.lastHomePage = it }
    }
    // A swipe up passing the point where letting go opens the drawer.
    drawer.onOpenThreshold = { haptics.perform(HapticEvent.DrawerThreshold) }
    // Items starting to move aside for a dragged one (a new reflow target, not each update).
    LaunchedEffect(drag) {
        snapshotFlow { drag.reflow?.target }.distinctUntilChanged().filter { it != null }.collect {
            haptics.perform(HapticEvent.ReflowStart)
        }
    }
    with(LocalDensity.current) {
        drag.edgeWidthPx = PAGE_EDGE_WIDTH.toPx()
        drag.widgetInsetPx = WidgetInset.toPx()
        drag.iconRadiusPx = FOLDER_HOVER_RADIUS.toPx()
        // drag.iconOffsetYPx is set by HomeGrid, which knows whether icons have labels.
    }
    val folderUi = remember { FolderUi() }
    val overlays = remember { OverlayDismissal() }

    val widgetUi = remember { WidgetUi(vm.widgets) }
    DisposableEffect(widgetUi) { onDispose { widgetUi.clear() } }
    // Dark theme and density changes don't recreate the activity (see the manifest), so
    // widget views are remade for them here.
    val configuration = LocalConfiguration.current
    LaunchedEffect(widgetUi, configuration.uiMode, configuration.densityDpi) {
        widgetUi.onAppearance(configuration.uiMode, configuration.densityDpi)
    }
    var pickerOpen by remember { mutableStateOf(false) }
    // Set when the picker is opened from an app's *Widgets* menu entry: only its widgets show.
    var pickerFilter by remember { mutableStateOf<WidgetPickerFilter?>(null) }
    // Remembered: a new lambda each time would recompose every icon below the local.
    val showAppWidgets: (AppEntry) -> Unit = remember(drawer, folderUi, widgetUi, focusManager, keyboard) {
        { app ->
            // The menu has closed itself; the drawer and an open folder close too, as the
            // picker comes up over home.
            focusManager.clearFocus()
            keyboard?.hide()
            drawer.close()
            folderUi.close()
            widgetUi.deselect()
            pickerFilter = WidgetPickerFilter(app.packageName, app.key.user, app.label, work = app.profile == ProfileKind.Work)
            pickerOpen = true
        }
    }

    LaunchedEffect(events) {
        events.collect {
            if (it == HomeEvent.Returned) {
                // Leaving home closed everything (Hidden): nothing is reset here.
                val overlayOpen = drawer.progress > 0f || folderUi.openId != null || pickerOpen || drag.session != null
                // Not revealing: don't leave home part-way through an earlier reveal (one cut
                // off by leaving again within 280 ms: the frame clock stops with home).
                if (shouldRevealHome(animatorDurationScale(context), animatorsEnabled(), overlayOpen)) launch { reveal.play() } else reveal.finish()
                return@collect
            }
            drag.cancel()
            widgetUi.deselect()
            folderUi.close()
            pickerOpen = false
            // Long-press menus and dialogs too (#110).
            overlays.dismissAll()
            when (it) {
                // Pixel: Home closes the drawer, or if home is already showing, goes to page 0.
                HomeEvent.HomePressed -> if (drawer.progress > 0f) drawer.close() else launch { pages.pager.animateScrollToPage(0) }
                HomeEvent.Hidden -> {
                    drawer.snapClosed()
                    // Leaving home: a removal can't be undone once its snackbar has gone.
                    vm.undo.value?.let(vm::dismissUndo)
                }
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
            widgetUi.deselect()
            // A shortcut dragged out of the menu of an app in the open folder goes to home
            // too: the folder steps aside (and closes when the drag ends).
            if (drag.session?.source == DragSource.New && folderUi.openId != null) folderUi.hideForDrag()
        }
    }

    // A selected widget is deselected when the page changes or the drawer starts to open.
    LaunchedEffect(widgetUi) {
        snapshotFlow { pages.pager.currentPage to (drawer.progress > 0f) }.distinctUntilChanged().collect {
            widgetUi.deselect()
        }
    }

    // The drawer, a folder, the picker or a drag taking over cuts the reveal short.
    LaunchedEffect(reveal) {
        snapshotFlow { drawer.progress > 0f || folderUi.openId != null || pickerOpen || drag.session != null }
            .distinctUntilChanged().filter { it }.collect { reveal.finish() }
    }

    // The drawer starting to open closes an open folder, and the undo snackbar (#128).
    LaunchedEffect(folderUi) {
        snapshotFlow { drawer.progress > 0f }.distinctUntilChanged().filter { it }.collect {
            folderUi.close()
            vm.undo.value?.let(vm::dismissUndo)
        }
    }

    // An icon held over another (in its middle) for a moment goes into a folder with it when
    // dropped, as on Pixel; over a folder, straight away. The target shows a folder preview.
    // Folders take precedence over reflow: while the finger is on such an icon it is the
    // folder candidate, and nothing moves aside for it (see [HomePager]).
    LaunchedEffect(drag) {
        snapshotFlow { drag.session?.let { it to drag.hover } }.distinctUntilChanged().collectLatest { held ->
            val hover = held?.second
            if (drag.folderArmed != null && drag.folderArmed != hover?.pos) drag.folderArmed = null
            val onIcon = hover?.takeIf { it.overIcon }?.pos
            if (drag.folderCandidate != null && drag.folderCandidate != onIcon) drag.folderCandidate = null
            val session = held?.first ?: return@collectLatest
            if (onIcon == null || drag.folderArmed == onIcon) return@collectLatest
            val kind = vm.folderDrop(session.item, session.source.origin, onIcon) ?: return@collectLatest
            drag.folderCandidate = onIcon
            if (kind == FolderDrop.Create) delay(FOLDER_HOVER_MS)
            drag.folderArmed = hover.pos
            haptics.perform(HapticEvent.FolderArmed)
        }
    }

    // Only flips at the ends of a drag, so it doesn't recompose on every frame.
    val drawerShowing by remember { derivedStateOf { drawer.progress > 0f } }

    // Back deselects a selected widget (the drawer's handler below takes over while it shows).
    BackHandler(enabled = widgetUi.selection is WidgetSelection.Selected) { widgetUi.deselect() }
    // Back closes an open folder.
    BackHandler(enabled = folderUi.openId != null) { folderUi.animateClose() }

    // Predictive back: the drawer sinks slightly with the back gesture, then closes or
    // goes back to where it was heading if the gesture is cancelled.
    PredictiveBackHandler(enabled = drawerShowing) { backEvents ->
        val back = drawer.startBack()
        try {
            backEvents.collect { e -> back.onProgress(e.progress) }
            back.onBack()
        } catch (e: CancellationException) {
            back.onCancel()
            throw e
        }
    }

    val iconStyle = rememberIconStyle(vm.settings)
    val iconSize = rememberIconSize(vm.settings)
    // Drop renders in an old style (#155). After the composition that switched styles is
    // applied (so before any icon in the new style is rendered and cached), and a no-op
    // otherwise.
    SideEffect { vm.icons.useStyle(iconStyle) }

    // *Remove* from home, the dock or a folder can be undone for a few seconds (#128). A new
    // removal replaces the snackbar (this restarts, cancelling the one showing).
    val snackbar = remember { SnackbarHostState() }
    val undo by vm.undo.collectAsStateWithLifecycle()
    val removedMessage = stringResource(R.string.item_removed)
    val undoLabel = stringResource(R.string.undo)
    LaunchedEffect(undo) {
        val offer = undo ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(removedMessage, actionLabel = undoLabel, duration = SnackbarDuration.Short)
        if (result == SnackbarResult.ActionPerformed) {
            val undone = vm.undoRemoval(offer)
            when {
                undone == null -> Toast.makeText(context, R.string.undo_failed, Toast.LENGTH_SHORT).show()
                undone.someShortcutsDropped -> Toast.makeText(context, R.string.undo_some_shortcuts_dropped, Toast.LENGTH_SHORT).show()
            }
            // -1: the dock.
            if (undone != null && undone.page != -1) pages.showAfterDrop(undone.page)
        } else {
            vm.dismissUndo(offer)
        }
    }

    CompositionLocalProvider(
        LocalDragController provides drag,
        LocalIconStyle provides iconStyle,
        LocalIconSize provides iconSize,
        LocalWidgetUi provides widgetUi,
        LocalFolderUi provides folderUi,
        LocalOverlayDismissal provides overlays,
        LocalReAddWidget provides onReAddWidget,
        LocalShowAppWidgets provides showAppWidgets,
        LocalAccessibilityOn provides rememberAccessibilityOn(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().pinDragTarget(drag, onPinDropped)) {
            val heightPx = constraints.maxHeight.toFloat()
            val landscape = constraints.maxWidth > constraints.maxHeight
            val density = LocalDensity.current
            val statusTop = WindowInsets.statusBars.getTop(density)
            val navBottom = WindowInsets.navigationBars.getBottom(density)
            // Where the drawer parks so its header sits in the space home leaves for the pill.
            val pill = remember(heightPx, statusTop, navBottom, density) {
                // Whole pixels, as layout rounds the header's padding and height: the clip
                // then matches the header exactly and the parked pill isn't drawn at a
                // fractional offset.
                with(density) {
                    pillGeometry(
                        screenHeightPx = heightPx,
                        statusTopPx = statusTop.toFloat(),
                        navBottomPx = navBottom.toFloat(),
                        heightPx = SearchPill.Height.roundToPx().toFloat(),
                        openPaddingPx = SearchPill.OpenPadding.roundToPx().toFloat(),
                        bottomMarginPx = SearchPill.BottomMargin.roundToPx().toFloat(),
                    )
                }
            }
            SideEffect { drawer.travelPx = pill.travelPx }
            val shadeTrigger = with(density) { 16.dp.toPx() }

            val rootCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { rootCoords[0] = it }
                    .deselectsWidgetElsewhere(widgetUi) { rootCoords[0] }
                    .launcherGestures(
                        drawer = drawer,
                        isListAtTop = { drawerContent.isAtTop },
                        // Also while a widget is selected (its handles take vertical drags; a
                        // touch elsewhere deselects it first, below), on a widget's list,
                        // which scrolls instead, while a folder is open (it scrolls too), and on
                        // the drawer's fast scroller.
                        isIconHeld = {
                            drag.iconHeld || drag.session != null ||
                                widgetUi.selection != WidgetSelection.None || drag.scrollableWidgetTouched ||
                                drawerContent.fastScrollerTouched ||
                                folderUi.openId != null || pickerOpen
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
                    landscape = landscape,
                    pagerEnabled = !drawerShowing,
                    onLongPressBackground = { haptics.perform(HapticEvent.LongPress) },
                    // Read at tap time. A selected widget is checked as the finger went down
                    // (that touch deselects it), as is a widget under the finger.
                    onTapBackground = { root, onWidget ->
                        val covered = drawer.progress > 0f || folderUi.openId != null || pickerOpen || drag.session != null
                        if (isWallpaperTap(onWidget, widgetUi.selectedAtDown, covered)) wallpaper.tap(root)
                    },
                    onWidgets = {
                        pickerFilter = null
                        pickerOpen = true
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .hiddenFromAccessibility(drawerShowing || folderUi.isShowing || pickerOpen)
                        .graphicsLayer {
                            val p = drawer.progress
                            val r = reveal.progress
                            alpha = (1f - p) * revealAlpha(r)
                            translationY = -p * HOME_PARALLAX * heightPx
                            // Coming back from an app (#121): about the centre, as Launcher3.
                            scaleX = revealScale(r)
                            scaleY = scaleX
                        },
                )

                // While the drawer shows at all (open, animating, or following a finger), home
                // takes no touches: this layer is hit wherever the drawer isn't, so nothing
                // beneath it is. The root handler above still sees every event.
                if (drawerShowing) Box(Modifier.fillMaxSize().blockTouches())

                // Always composed, so the first swipe doesn't wait for the app grid to build.
                // Closed, it's parked with only its search header on screen, as home's search
                // pill: that's all of it that's drawn, hit-tested or seen by accessibility.
                // An open folder hides the pill from screen readers too, like the rest of home
                // (the drawer starting to open closes the folder).
                AppDrawer(
                    vm = vm,
                    drawer = drawer,
                    content = drawerContent,
                    pill = pill,
                    modifier = Modifier.fillMaxSize().hiddenFromAccessibility(folderUi.isShowing || pickerOpen),
                )

                FolderPanel(vm, folderUi)
                FolderChooser(vm, folderUi)

                // Undo for *Remove* (#128): over the dock (and an open folder), above the
                // search pill; it goes with home as the drawer opens.
                if (!drawerShowing) {
                    SnackbarHost(
                        snackbar,
                        Modifier
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(HomeInsets)
                            .padding(bottom = SearchPill.HomeReserve),
                    )
                }

                // In this window rather than a dialog's, so a widget can be dragged out of it
                // onto home (it stays composed, unseen, until that drag ends).
                if (pickerOpen) {
                    WidgetPicker(
                        vm,
                        onPick = { info, target ->
                            pickerOpen = false
                            onAddWidget(info, target)
                        },
                        onDismiss = { pickerOpen = false },
                        filter = pickerFilter,
                    )
                }

                DragOverlay(drag)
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
 * home behind the drawer, or the drawer's body while it's parked. Semantics only; pointer input
 * (including the root [launcherGestures] and drag-and-drop) is unaffected.
 */
internal fun Modifier.hiddenFromAccessibility(hidden: Boolean): Modifier =
    if (hidden) clearAndSetSemantics {} else this

/** How far home content drifts up as the drawer opens (fraction of screen height). */
private const val HOME_PARALLAX = 0.06f

/** Space between the home grid and the dock, where the page dots appear. */
private val PAGE_INDICATOR_HEIGHT = 12.dp

/** Scale of the icon under the finger while dragging. */
private const val DRAG_SCALE = 1.15f

/** How long an icon must be held over another before dropping it there makes a folder. */
private const val FOLDER_HOVER_MS = 250L

/** How close to an icon's centre the finger must be to count as over it (for folders). */
private val FOLDER_HOVER_RADIUS = 28.dp

/** The top area's height with At a Glance off: room for the drop targets' pills. */
private val GLANCE_OFF_HEIGHT = 64.dp

@Composable
private fun HomeContent(
    vm: LauncherViewModel,
    pages: HomePages,
    landscape: Boolean,
    pagerEnabled: Boolean,
    onLongPressBackground: () -> Unit,
    /** A tap on the background at a root position, and whether it went down on a widget. */
    onTapBackground: (Offset, Boolean) -> Unit,
    onWidgets: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val drag = LocalDragController.current
    val haptics = rememberLauncherHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    // Opened from At a Glance, the menu offers *Customise At a Glance* too; with At a Glance
    // switched off there's nothing to long-press, so the background's menu does (#145).
    var menuFromGlance by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val glanceSettings = remember(context) { GlanceSettings(context) }
    val glanceOn by glanceSettings.enabled.collectAsStateWithLifecycle()
    val openMenu = {
        onLongPressBackground()
        menuFromGlance = false
        menuOpen = true
    }
    val openGlanceMenu = {
        onLongPressBackground()
        menuFromGlance = true
        menuOpen = true
    }
    // The detector below is never restarted: it calls the latest one (#103).
    val currentOpenMenu by rememberUpdatedState(openMenu)
    val currentOnTap by rememberUpdatedState(onTapBackground)
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }

    Box(
        modifier
            .onGloballyPositioned { coords[0] = it }
            .pointerInput(Unit) {
                var onWidget = false
                // A widget's views take its touches without consuming them where Compose can
                // see, so a long-press on a widget would reach here too: it has its own menu.
                // Taps reach here only where nothing else took them (icons, the dock, At a
                // Glance and the pill all do); swipes and long-presses aren't taps.
                detectTapGestures(
                    onPress = { onWidget = drag.widgetTouched },
                    onLongPress = { if (!drag.widgetTouched) currentOpenMenu() },
                    onTap = { local ->
                        val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@detectTapGestures
                        if (!menuOpen) currentOnTap(root, onWidget || drag.widgetTouched)
                    },
                )
            },
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(HomeInsets)) {
            val dockModifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .onGloballyPositioned { drag.dockArea = it }

            if (landscape) {
                // Too short for the portrait stack: At a Glance and the dock go to the side,
                // and the grid gets the full height (icons shrink, labels go if they don't fit).
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.fillMaxHeight().fillMaxWidth(LANDSCAPE_SIDE_FRACTION)) {
                        TopArea(vm, onLongPress = openGlanceMenu, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.weight(1f))
                        Dock(vm, dockModifier)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        HomePager(vm, pages, pagerEnabled, compact = true, modifier = Modifier.weight(1f).fillMaxWidth())
                        PageIndicator(
                            pages,
                            active = { drag.session != null },
                            onPageChanged = { haptics.perform(HapticEvent.PageSnap) },
                            modifier = Modifier.fillMaxWidth().height(PAGE_INDICATOR_HEIGHT),
                        )
                    }
                }
            } else {
                TopArea(vm, onLongPress = openGlanceMenu, modifier = Modifier.fillMaxWidth())

                HomePager(
                    vm,
                    pages,
                    pagerEnabled,
                    compact = false,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                PageIndicator(
                    pages,
                    active = { drag.session != null },
                    onPageChanged = { haptics.perform(HapticEvent.PageSnap) },
                    modifier = Modifier.fillMaxWidth().height(PAGE_INDICATOR_HEIGHT),
                )

                Dock(vm, dockModifier)
            }

            // The search pill is the drawer's header, parked over this space (see AppDrawer).
            Spacer(Modifier.height(SearchPill.HomeReserve))
        }

        Box(Modifier.align(Alignment.Center)) {
            if (menuOpen) DismissOnHome { menuOpen = false }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (menuFromGlance || !glanceOn) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.customise_glance)) }, onClick = { menuOpen = false; vm.actions.openGlanceSettings() })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.wallpaper_and_style)) }, onClick = { menuOpen = false; vm.actions.openWallpaperPicker() })
                DropdownMenuItem(text = { Text(stringResource(R.string.widgets)) }, onClick = { menuOpen = false; onWidgets() })
                DropdownMenuItem(text = { Text(stringResource(R.string.home_settings)) }, onClick = { menuOpen = false; vm.actions.openLauncherSettings() })
            }
        }
    }
}

/**
 * The home pages, swiped horizontally. Vertical swipes are claimed first by the root
 * [launcherGestures] handler, which lets horizontal ones through to the pager.
 *
 * [compact] (landscape): icons lose their labels as soon as a full-size icon and its label
 * don't fit; in portrait they shrink first ([fitIcon]).
 */
@Composable
private fun HomePager(vm: LauncherViewModel, pages: HomePages, enabled: Boolean, compact: Boolean, modifier: Modifier = Modifier) {
    val items by vm.homeItems.collectAsStateWithLifecycle()
    val byPage = remember(items) { items.groupBy { it.pos.page } }
    val drag = LocalDragController.current
    val widgetUi = LocalWidgetUi.current
    LaunchedEffect(items) {
        widgetUi.retain(items.mapNotNullTo(HashSet()) { (it.tile as? Tile.Widget)?.item?.appWidgetId })
    }
    ReflowPreviewEffect(vm, drag, items)
    // Where the reflow preview moves the item at a cell, while these items are what's shown.
    val movedTo: (ItemPos) -> ItemPos? = remember(drag, items) { { pos -> drag.reflow?.takeIf { it.basis === items }?.moves?.get(pos) } }

    Box(modifier) {
        HorizontalPager(
            state = pages.pager,
            modifier = Modifier.fillMaxSize(),
            // Off while the drawer shows: horizontal swipes through gaps in the drawer (status
            // bar, around the search field) would otherwise page the hidden home screen.
            // A selected widget's resize handles consume their drags, so they don't turn
            // the page.
            userScrollEnabled = enabled,
            // Keep every page composed: a dragged icon's gesture lives in its source page, so
            // that page must not be disposed when an edge drag turns away from it.
            beyondViewportPageCount = pages.count,
        ) { page ->
            HomeGrid(vm, page, byPage[page].orEmpty(), compact, movedTo, Modifier.fillMaxSize().padding(horizontal = 8.dp))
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

/**
 * One home page: homeColumns x homeRows equal cells (size from settings). Items the reflow
 * preview moves aside ([movedTo]) slide to their new cells.
 */
@Composable
private fun HomeGrid(
    vm: LauncherViewModel,
    page: Int,
    items: List<PlacedTile>,
    compact: Boolean,
    movedTo: (ItemPos) -> ItemPos?,
    modifier: Modifier = Modifier,
) {
    val grid by vm.grid.collectAsStateWithLifecycle()
    val drag = LocalDragController.current
    val target by remember(drag) { derivedStateOf { (drag.target as? DropTarget.Cell)?.pos } }
    val intoFolder by remember(drag) { derivedStateOf { (drag.target as? DropTarget.IntoFolder)?.pos } }
    val widgetUi = LocalWidgetUi.current
    val folderUi = LocalFolderUi.current
    val homeLabels by vm.settings.homeLabels.collectAsStateWithLifecycle()

    BoxWithConstraints(modifier) {
        val cellW = maxWidth / grid.homeColumns
        val cellH = maxHeight / grid.homeRows
        // Icons shrink, then lose their labels, to fit their cells (#109); the cells themselves
        // (and so what widgets are told below) don't change. With app names hidden (#113)
        // there are no labels, and icons fit their cells alone.
        val density = LocalDensity.current
        val label = labelHeight(density)
        // Up to the icon size setting (#125): it changes the icons, not the cells.
        val maxIcon = LocalIconSize.current
        val icon = fitIcon(cellW, cellH, label, minLabelled = if (compact) maxIcon else MinLabelledIconSize, labels = homeLabels, maxSize = maxIcon)
        // An icon sits above its cell's centre by half its label (the gap and one line).
        val iconOffsetY = if (icon.showLabel) -with(density) { label.toPx() } / 2 else 0f
        SideEffect { drag.iconOffsetYPx = iconOffsetY }
        // Recorded for each orientation (compact is landscape): widgets are told their size in
        // both. New widgets' spans are worked out from the portrait cells (and when the grid
        // shrinks), so a widget added in landscape, whose cells are wide and short, gets the
        // same span as in portrait.
        val configuration = LocalConfiguration.current // the cell is recorded with the display size
        LaunchedEffect(grid, cellW, cellH, compact, configuration) {
            vm.onCellSize(grid, CellSize(cellW.value, cellH.value), landscape = compact)
        }

        target?.takeIf { it.container == Container.Home && it.page == page }?.let { pos ->
            val widgetSpan = drag.session?.takeIf { it.isWidget }?.span
            if (widgetSpan != null) {
                WidgetDropOutline(Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW * widgetSpan.x, cellH * widgetSpan.y).padding(WidgetInset))
            } else {
                Box(Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW, cellH), contentAlignment = Alignment.Center) {
                    DropOutline(showLabel = icon.showLabel, iconSize = icon.size)
                }
            }
        }
        // Behind the icon it's held over.
        intoFolder?.takeIf { it.container == Container.Home && it.page == page }?.let { pos ->
            Box(Modifier.offset(cellW * pos.x, cellH * pos.y).size(cellW, cellH), contentAlignment = Alignment.Center) {
                FolderDropPreview(showLabel = icon.showLabel, iconSize = icon.size)
            }
        }

        items.forEach { (tile, pos, span) ->
            key(pos, tile.itemKey) {
                // Widgets fill their block (a widget being resized, its proposed block); a
                // placeholder for a multi-cell item is centred in it (within the grid).
                val slideTo by remember(pos, movedTo) { derivedStateOf { movedTo(pos) } }
                val shift = rememberReflowShift(pos, slideTo, cellW, cellH)
                Box(
                    Modifier
                        .homeTile(widgetUi, (tile as? Tile.Widget)?.item?.appWidgetId, pos, span, grid, cellW, cellH)
                        // Read here, so the slide only redraws.
                        .graphicsLayer {
                            translationX = shift.value.x
                            translationY = shift.value.y
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val remove = listOf(IconMenuAction(R.string.remove) { vm.remove(pos) })
                    when (tile) {
                        is Tile.Widget -> Box(Modifier.fillMaxSize().padding(WidgetInset)) {
                            WidgetTile(tile, pos, span, CellSize(cellW.value, cellH.value), vm, hidden = drag.isDragSource(pos))
                        }
                        is Tile.App -> AppIcon(
                            app = tile.app,
                            vm = vm,
                            a11yActions = placedItemActions(vm, WorkspaceItem.App(tile.app.key), pos),
                            onWallpaper = true,
                            showLabel = icon.showLabel,
                            iconSize = icon.size,
                            dragSource = DragSource.Placed(pos),
                            hidden = drag.isDragSource(pos),
                            menuActions = remove,
                        )
                        is Tile.Shortcut -> ShortcutIcon(
                            shortcut = tile.shortcut,
                            dragSource = DragSource.Placed(pos),
                            vm = vm,
                            a11yActions = placedItemActions(vm, WorkspaceItem.Shortcut(tile.shortcut.key), pos),
                            showLabel = icon.showLabel,
                            iconSize = icon.size,
                            hidden = drag.isDragSource(pos),
                            menuActions = remove,
                        )
                        is Tile.Unavailable -> if (tile.reason == UnavailableReason.RestoredWidget) {
                            RestoredWidget(tile, pos, menuActions = remove, modifier = Modifier.padding(WidgetInset))
                        } else {
                            UnavailableIcon(
                                tile = tile,
                                vm = vm,
                                showLabel = icon.showLabel,
                                iconSize = icon.size,
                                menuActions = remove,
                            )
                        }
                        is Tile.Folder -> FolderIcon(
                            tile = tile,
                            pos = pos,
                            vm = vm,
                            onOpen = { anchor -> folderUi.open(tile.folder.id, anchor) },
                            showLabel = icon.showLabel,
                            iconSize = icon.size,
                            hidden = drag.isDragSource(pos),
                            menuActions = remove,
                        )
                    }
                }
            }
        }

        // The selected widget's handles and menu, above everything on the page.
        // Only a widget can match: comparing nullable ids would also match every app or
        // shortcut tile (null == null) when nothing is selected.
        val selected = widgetUi.selection as? WidgetSelection.Selected
        if (selected != null) items.firstNotNullOfOrNull { placed ->
            (placed.tile as? Tile.Widget)?.takeIf { it.item.appWidgetId == selected.appWidgetId }?.let { placed to it }
        }?.let { (placed, tile) ->
            WidgetSelectionFrame(
                appWidgetId = tile.item.appWidgetId,
                info = tile.info,
                pos = placed.pos,
                span = placed.span,
                menu = selected.menu,
                grid = grid,
                cellW = cellW,
                cellH = cellH,
                vm = vm,
                // Over the widget, which is drawn over its neighbours while it's resized.
                modifier = Modifier.zIndex(2f),
            )
        }
    }
}

/** The dock: pinned items (apps, shortcuts, folders) in their slots, empty slots filled with suggestions. */
@Composable
private fun Dock(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    val slots by vm.dock.collectAsStateWithLifecycle()
    val drag = LocalDragController.current
    val target by remember(drag) { derivedStateOf { (drag.target as? DropTarget.Cell)?.pos } }
    val intoFolder by remember(drag) { derivedStateOf { (drag.target as? DropTarget.IntoFolder)?.pos } }

    // Unlabelled, and as tall as its icons: only the slots' width limits them, not home's rows.
    BoxWithConstraints(modifier) {
        val iconSize = fitDockIcon(maxWidth / slots.size.coerceAtLeast(1), LocalIconSize.current)
        Row(Modifier.fillMaxWidth()) {
            slots.forEach { slot ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // Behind the icon it's held over.
                    if (intoFolder == slot.pos) FolderDropPreview(showLabel = false, iconSize = iconSize)
                    DockIcon(vm, slot, iconSize, hidden = drag.isDragSource(slot.pos))
                    if (target == slot.pos) DropOutline(showLabel = false, iconSize = iconSize)
                }
            }
        }
    }
}

@Composable
private fun DockIcon(vm: LauncherViewModel, slot: DockSlot, iconSize: Dp, hidden: Boolean) {
    val app = when (val tile = slot.tile) {
        // Widgets never go in the dock; an empty slot just in case.
        null, is Tile.Widget -> {
            Spacer(Modifier.padding(vertical = IconPadding).size(iconSize))
            return
        }
        is Tile.Shortcut -> {
            val actions = listOf(IconMenuAction(R.string.remove_from_dock) { vm.remove(slot.pos) })
            ShortcutIcon(
                shortcut = tile.shortcut,
                dragSource = DragSource.Placed(slot.pos),
                vm = vm,
                a11yActions = placedItemActions(vm, WorkspaceItem.Shortcut(tile.shortcut.key), slot.pos),
                showLabel = false,
                iconSize = iconSize,
                hidden = hidden,
                menuActions = actions,
            )
            return
        }
        is Tile.Unavailable -> {
            UnavailableIcon(
                tile = tile,
                vm = vm,
                showLabel = false,
                iconSize = iconSize,
                menuActions = listOf(IconMenuAction(R.string.remove_from_dock) { vm.remove(slot.pos) }),
            )
            return
        }
        is Tile.Folder -> {
            val folderUi = LocalFolderUi.current
            FolderIcon(
                tile = tile,
                pos = slot.pos,
                vm = vm,
                onOpen = { anchor -> folderUi.open(tile.folder.id, anchor) },
                showLabel = false,
                iconSize = iconSize,
                hidden = hidden,
                menuActions = listOf(IconMenuAction(R.string.remove_from_dock) { vm.remove(slot.pos) }),
            )
            return
        }
        is Tile.App -> tile.app
    }
    val menuActions = if (slot.pinned) {
        listOf(IconMenuAction(R.string.remove_from_dock) { vm.remove(slot.pos) })
    } else {
        listOf(
            IconMenuAction(R.string.pin_to_dock) { vm.drop(WorkspaceItem.App(app.key), ItemOrigin.New, slot.pos) },
            IconMenuAction(R.string.add_to_home_screen) { vm.addToHome(app.key) },
            IconMenuAction(R.string.dont_suggest_app) { vm.dontSuggest(app) },
        )
    }
    AppIcon(
        app = app,
        vm = vm,
        a11yActions = if (slot.pinned) placedItemActions(vm, WorkspaceItem.App(app.key), slot.pos) else emptyList(),
        onWallpaper = true,
        showLabel = false,
        iconSize = iconSize,
        // Dragging a suggestion pins a new placement; a pinned app moves.
        dragSource = if (slot.pinned) DragSource.Placed(slot.pos) else DragSource.New,
        hidden = hidden,
        menuActions = menuActions,
    )
}

/**
 * Top of the home screen: At a Glance normally; long-pressing its text opens the home menu
 * ([onLongPress]), like the background. With At a Glance switched off in settings, just a
 * strip for the drop targets. While something is dragged, the date fades out and
 * drop targets take its place, as on Pixel ([topTargets]): *Remove* (or *Cancel* for a new
 * placement), and for an app *App info* and, if it can be uninstalled, *Uninstall*. Each
 * takes an equal share of the area; the one under the finger is highlighted, with a tick.
 */
@Composable
private fun TopArea(vm: LauncherViewModel, onLongPress: () -> Unit, modifier: Modifier = Modifier) {
    val drag = LocalDragController.current
    val haptics = rememberLauncherHaptics()
    // Only changes as a drag starts or ends.
    val session = drag.session
    val app = session?.item as? WorkspaceItem.App
    // Asked off the main thread; no Uninstall target until it's known.
    var canUninstall by remember(app) { mutableStateOf(false) }
    LaunchedEffect(app) {
        if (app != null) canUninstall = withContext(Dispatchers.IO) { runCatching { vm.canUninstall(app) }.getOrDefault(false) }
    }
    // The last drag's targets stay while they fade out.
    val shown = remember { arrayOf(emptyList<TopTarget>()) }
    val targets = session?.let { topTargets(it.item, it.source, canUninstall) }?.also { shown[0] = it } ?: shown[0]
    val hovered by remember(drag) {
        derivedStateOf { drag.target.takeIf { it == DropTarget.Remove || it == DropTarget.AppInfo || it == DropTarget.Uninstall } }
    }
    val targetsAlpha by animateFloatAsState(if (session != null) 1f else 0f, tween(150), label = "targetsAlpha")

    LaunchedEffect(hovered) {
        if (hovered != null) haptics.perform(HapticEvent.TargetHover)
    }

    val context = LocalContext.current
    val glance = remember(context) { GlanceSettings(context) }
    val glanceOn by glance.enabled.collectAsStateWithLifecycle()

    Box(modifier) {
        if (glanceOn) {
            AtAGlance(
                onLongPress = onLongPress,
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 24.dp)
                    .graphicsLayer { alpha = 1f - targetsAlpha },
            )
        } else {
            // At a Glance off: the grid gets its space, all but a strip for the drop targets.
            // (Kept rather than appearing with a drag, which would move the grid under the finger.)
            Spacer(Modifier.fillMaxWidth().height(GLANCE_OFF_HEIGHT))
        }
        if (targetsAlpha > 0f) {
            Row(
                Modifier
                    .matchParentSize()
                    .padding(horizontal = 8.dp)
                    .graphicsLayer { alpha = targetsAlpha },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                targets.forEach { target ->
                    key(target) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .onGloballyPositioned { c ->
                                    when (target.dropTarget) {
                                        DropTarget.AppInfo -> drag.appInfoArea = c
                                        DropTarget.Uninstall -> drag.uninstallArea = c
                                        else -> drag.removeArea = c
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            TargetPill(target, hovered = hovered == target.dropTarget, compact = targets.size > 1)
                        }
                    }
                }
            }
        }
    }
}

/** One drop target at the top: an icon and label, tinted while the dragged item is over it. */
@Composable
private fun TargetPill(target: TopTarget, hovered: Boolean, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    val (hoverBg, hoverFg) = when (target) {
        TopTarget.Remove, TopTarget.Uninstall -> colors.errorContainer to colors.onErrorContainer
        TopTarget.Cancel, TopTarget.AppInfo -> colors.secondaryContainer to colors.onSecondaryContainer
    }
    val (icon, label) = when (target) {
        TopTarget.Remove -> R.drawable.ic_close to R.string.remove
        TopTarget.Cancel -> R.drawable.ic_close to R.string.cancel
        TopTarget.AppInfo -> R.drawable.ic_info to R.string.app_info
        TopTarget.Uninstall -> R.drawable.ic_delete to R.string.uninstall
    }
    val container by animateColorAsState(if (hovered) hoverBg else colors.surfaceContainerHigh, label = "targetBg")
    val content by animateColorAsState(if (hovered) hoverFg else colors.onSurface, label = "targetFg")
    val scale by animateFloatAsState(if (hovered) 1.08f else 1f, label = "targetScale")
    Row(
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(container)
            .padding(start = if (compact) 12.dp else 16.dp, end = if (compact) 14.dp else 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(if (compact) 6.dp else 8.dp))
        Text(
            stringResource(label),
            color = content,
            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The icon under the finger while dragging. */
@Composable
private fun DragOverlay(drag: DragController) {
    val session = drag.session ?: return
    val icon = session.icon
    if (icon == null && session.content == null) return
    if (session.isWidget && icon != null) {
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
    val iconSize = LocalIconSize.current
    val half = with(LocalDensity.current) { (iconSize / 2).roundToPx() }
    val iconModifier = Modifier
        .offset {
            val p = session.pointer
            if (p.isSpecified) IntOffset(p.x.roundToInt() - half, p.y.roundToInt() - half) else IntOffset.Zero
        }
        .size(iconSize)
        .graphicsLayer {
            scaleX = DRAG_SCALE
            scaleY = DRAG_SCALE
            shadowElevation = 12.dp.toPx()
            shape = CircleShape
            clip = false
        }
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = iconModifier)
    } else {
        // A folder: its preview, drawn live.
        session.content?.let { Box(iconModifier) { it() } }
    }
}
