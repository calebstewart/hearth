package art.calebstew.launcher.ui

import android.content.pm.ShortcutInfo
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.annotation.StringRes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import art.calebstew.launcher.data.ProfileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import art.calebstew.launcher.R
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.notifications.NotificationDot
import art.calebstew.launcher.notifications.PackageUser
import kotlin.math.abs

/** The default icon size (Medium); the icon size setting is [LocalIconSize]. */
val IconSize = 56.dp

/** Extra long-press menu entries that depend on where the icon is shown. */
data class IconMenuAction(@StringRes val label: Int, val onClick: () -> Unit)

/**
 * An app icon with label.
 *
 *  - Tap launches the app with a scale-up animation from the icon's bounds.
 *  - Long-press shows shortcuts plus [menuActions], *Widgets* when the app has widgets to
 *    place ([LauncherViewModel.hasWidgets]; [LocalShowAppWidgets] opens them), App info
 *    and Uninstall.
 *  - Long-press then move (when [dragSource] is set) closes the menu and drags the icon,
 *    as Pixel does.
 *  - A screen reader stops on it once ([iconSemantics]): its name, profile and notification
 *    count; activating it launches, long-pressing opens the menu, and the menu's entries
 *    are actions, after [a11yActions] (what dragging does where it's placed).
 *
 * While this icon's own placement is being dragged, it stays composed but invisible, so the
 * gesture that started on it keeps receiving events.
 */
@Composable
fun AppIcon(
    app: AppEntry,
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
    onWallpaper: Boolean = false,
    showLabel: Boolean = true,
    iconSize: Dp = LocalIconSize.current,
    menuActions: List<IconMenuAction> = emptyList(),
    dragSource: DragSource? = null,
    hidden: Boolean = false,
    a11yActions: List<CustomAccessibilityAction> = emptyList(),
    onLaunched: () -> Unit = {},
) {
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val drag = LocalDragController.current
    val style = LocalIconStyle.current
    val iconPx = with(LocalDensity.current) { iconSize.roundToPx() }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    // While a shortcut is dragged out of the menu: the menu stays (the drag's gesture lives
    // in it) but is invisible, and closes when the finger lifts.
    var menuHidden by remember { mutableStateOf(false) }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentApp by rememberUpdatedState(app)
    val currentSource by rememberUpdatedState(dragSource)
    // The map is only read inside derivedStateOf, so a notification for one app recomposes
    // that app's icon rather than every icon on screen.
    val dots = vm.notificationDots.collectAsStateWithLifecycle()
    val owner = PackageUser(app.packageName, app.key.user)
    val dot by remember(dots, owner) { derivedStateOf { dots.value[owner] } }
    // Likewise: only this app's answer recomposes it.
    val withWidgets = vm.appsWithWidgets.collectAsStateWithLifecycle()
    val hasWidgets by remember(withWidgets, app) { derivedStateOf { vm.hasWidgets(app, withWidgets.value) } }
    // The *Widgets* entry (#115): the picker showing only this app's widgets.
    val showWidgets = LocalShowAppWidgets.current
    val actionsInMenu = if (hasWidgets && showWidgets != null) {
        menuActions + IconMenuAction(R.string.widgets) { showWidgets(currentApp) }
    } else {
        menuActions
    }
    // An archived app is restored by launching it; its icon has the system's cloud badge.
    val archived = if (app.isArchived) stringResource(R.string.app_archived_state) else null
    val launch = {
        vm.launch(currentApp, view, bounds)
        onLaunched()
    }

    // For a screen reader: the long-press menu's entries as actions. The shortcuts are only
    // looked up while one is on (the menu looks them up as it opens).
    val a11yOn = LocalAccessibilityOn.current
    val a11yShortcuts by produceState(emptyList<ShortcutInfo>(), app.key, a11yOn) {
        value = if (a11yOn) withContext(Dispatchers.IO) { vm.actions.shortcuts(app) } else emptyList()
    }
    val description = appDescription(app, dot?.count ?: 0)
    val actions = buildList {
        addAll(a11yActions)
        a11yShortcuts.forEach { s ->
            add(CustomAccessibilityAction(shortcutLabel(s)) { vm.actions.launchShortcut(s, bounds).also { if (it) onLaunched() } })
        }
        addAll(menuAccessibilityActions(actionsInMenu))
        add(CustomAccessibilityAction(stringResource(R.string.app_info)) { vm.actions.appInfo(currentApp.key, bounds) })
        add(CustomAccessibilityAction(stringResource(R.string.uninstall)) { vm.actions.uninstall(currentApp.packageName, currentApp.key.user) })
    }

    Column(
        modifier = modifier
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .then(if (archived != null) Modifier.semantics { stateDescription = archived } else Modifier)
            .onGloballyPositioned { coords[0] = it }
            .iconSemantics(
                description = description,
                clickLabel = stringResource(R.string.icon_open),
                click = launch,
                longClickLabel = stringResource(R.string.icon_show_options),
                longClick = { menuOpen = true },
                actions = actions,
            )
            .iconGestures(
                key = app.key,
                draggable = dragSource != null,
                onTap = launch,
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                    menuOpen = true
                },
                onDragStart = { local ->
                    val source = currentSource ?: return@iconGestures
                    menuOpen = false
                    val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@iconGestures
                    drag.start(WorkspaceItem.App(currentApp.key), source, vm.icons.peek(currentApp, iconPx, style), root)
                },
                onDrag = { local ->
                    coords[0]?.takeIf { it.isAttached }?.let { drag.move(it.localToRoot(local)) }
                },
                onDragEnd = { drag.end() },
                onGestureEnd = { cancelled ->
                    drag.iconHeld = false
                    if (cancelled) drag.cancel()
                },
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            IconImage(
                app, vm, iconSize,
                showDot = dot != null,
                modifier = Modifier.onGloballyPositioned { c ->
                    val r = c.boundsInWindow()
                    bounds = Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                },
            )
            if (menuOpen) {
                // Home closes it, also mid-drag: the drag was cancelled just before.
                DismissOnHome {
                    menuOpen = false
                    menuHidden = false
                }
                // Positions from the menu (its own window) are on screen; drags are tracked
                // in this window's root coordinates.
                fun toRoot(screen: Offset): Offset? =
                    coords[0]?.takeIf { it.isAttached }?.findRootCoordinates()?.let { root -> runCatching { root.screenToLocal(screen) }.getOrNull() }
                val shortcutDrag = if (dragSource == null) null else MenuShortcutDrag(
                    onStart = { shortcut, icon, screen ->
                        val root = toRoot(screen) ?: return@MenuShortcutDrag
                        menuHidden = true
                        drag.start(WorkspaceItem.Shortcut(ShortcutKey(shortcut.`package`, shortcut.id, shortcut.userHandle)), DragSource.New, icon, root)
                    },
                    onMove = { screen -> toRoot(screen)?.let(drag::move) },
                    onEnd = { drag.end() },
                    onFinish = { cancelled ->
                        if (cancelled) drag.cancel()
                        menuOpen = false
                        menuHidden = false
                    },
                )
                AppMenu(
                    app, vm, bounds, dot, actionsInMenu,
                    hidden = menuHidden,
                    shortcutDrag = shortcutDrag,
                    onDismiss = {
                        menuOpen = false
                        menuHidden = false
                    },
                    onLaunched = onLaunched,
                )
            }
        }
        if (showLabel) IconLabel(app.label, onWallpaper)
    }
}

/** What a screen reader says for [app]'s icon: its name, its profile unless personal, and [notifications]. */
@Composable
private fun appDescription(app: AppEntry, notifications: Int): String {
    val named = when (app.profile) {
        ProfileKind.Personal -> app.label
        ProfileKind.Work -> stringResource(R.string.icon_description_work, app.label)
        ProfileKind.Private -> stringResource(R.string.icon_description_private, app.label)
    }
    if (notifications <= 0) return named
    return stringResource(R.string.description_with_notifications, named, pluralStringResource(R.plurals.notification_count, notifications, notifications))
}

/** An app shortcut's name, in its menu and actions. */
private fun shortcutLabel(shortcut: ShortcutInfo): String = shortcut.shortLabel?.toString() ?: shortcut.id

/** The one-line label under an icon. */
@Composable
internal fun IconLabel(text: String, onWallpaper: Boolean) {
    Spacer(Modifier.height(IconLabelGap))
    val base = MaterialTheme.typography.bodySmall.copy(fontSize = IconLabelFontSize, lineHeight = IconLabelLineHeight, textAlign = TextAlign.Center)
    Text(
        text = text,
        style = if (onWallpaper) base.onWallpaper() else base.copy(color = MaterialTheme.colorScheme.onSurface),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
    )
}

private enum class PressResult { Tap, Cancelled, LongPress }

/**
 * Tap / long-press / long-press-drag detection in one gesture loop. Separate detectors
 * would fight over the same events.
 *
 * Before the long-press timeout, moving past touch slop or losing the events to a parent
 * cancels quietly. That's how a swipe starting on an icon still opens the drawer or
 * scrolls the list. After a long-press, this icon owns the gesture until the finger lifts.
 * Positions passed to callbacks are local to this node.
 *
 * The gesture loop only restarts when [key] or [draggable] change, but it always calls the
 * latest callbacks: callers' lambdas capture values (a widget's provider, an icon's size and
 * style) that change while the key stays the same (#103).
 */
@Composable
internal fun Modifier.iconGestures(
    key: Any,
    draggable: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val longPress by rememberUpdatedState(onLongPress)
    val dragStart by rememberUpdatedState(onDragStart)
    val dragMove by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val gestureEnd by rememberUpdatedState(onGestureEnd)
    return iconGestureInput(
        key, draggable,
        onTap = { tap() },
        onLongPress = { longPress() },
        onDragStart = { dragStart(it) },
        onDrag = { dragMove(it) },
        onDragEnd = { dragEnd() },
        onGestureEnd = { gestureEnd(it) },
    )
}

/** [iconGestures]' loop. Its callbacks are fixed until a key changes. */
private fun Modifier.iconGestureInput(
    key: Any,
    draggable: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
): Modifier = pointerInput(key, draggable) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume() // keep the home background's long-press menu out of it
        val slop = viewConfiguration.touchSlop

        val press = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var result: PressResult? = null
            while (result == null) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                result = when {
                    change == null || change.isConsumed -> PressResult.Cancelled
                    !change.pressed -> PressResult.Tap.also { change.consume() }
                    (change.position - down.position).getDistance() > slop -> PressResult.Cancelled
                    else -> null
                }
            }
            result
        } ?: PressResult.LongPress

        when (press) {
            PressResult.Tap -> onTap()
            PressResult.Cancelled -> Unit
            PressResult.LongPress -> trackAfterLongPress(down.id, down.position, slop, draggable, onLongPress, onDragStart, onDrag, onDragEnd, onGestureEnd)
        }
    }
}

internal suspend fun AwaitPointerEventScope.trackAfterLongPress(
    id: PointerId,
    start: Offset,
    slop: Float,
    draggable: Boolean,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
    // Widgets track in the Initial pass, so their views (which see events in a later pass)
    // only get a cancel.
    pass: PointerEventPass = PointerEventPass.Main,
) {
    onLongPress()
    var dragging = false
    var finished = false
    try {
        while (true) {
            val event = awaitPointerEvent(pass)
            val change = event.changes.firstOrNull { it.id == id } ?: break
            // Cancelled by the system, not lifted: no drop (abandoned below, #170).
            if (event.isCancel(change)) break
            change.consume()
            if (!change.pressed) {
                if (dragging) onDragEnd()
                finished = true
                break
            }
            if (!dragging && draggable && (change.position - start).getDistance() > slop) {
                dragging = true
                onDragStart(change.position)
            }
            if (dragging) onDrag(change.position)
        }
    } finally {
        // Lifted normally -> keep the menu (if not dragging). Anything else (pointer lost,
        // node detached, gesture cancelled) -> abandon the drag.
        onGestureEnd(!finished)
    }
}

/**
 * Dragging an item out of a menu: moving sideways past touch slop starts a drag straight
 * away; after holding the item ([onArmed], also called as a drag starts without one), moving
 * any way does, and letting go doesn't click it. Moving up or down without holding first is
 * left to the menu, so a menu taller than the screen scrolls from any row (#110). A tap is
 * left to the item's own click.
 *
 * Events are read in the Initial pass, before the item's click and the menu's scrolling,
 * and consumed once the drag starts (or the item is held), so neither acts on them.
 * Positions are local to this node. [onGestureEnd] only follows a drag.
 *
 * Like [iconGestures], the loop always calls the latest callbacks, though it's keyed only
 * on the shortcut.
 */
@Composable
internal fun Modifier.dragOutOfMenu(
    key: Any,
    onArmed: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
): Modifier {
    val armed by rememberUpdatedState(onArmed)
    val dragStart by rememberUpdatedState(onDragStart)
    val dragMove by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val gestureEnd by rememberUpdatedState(onGestureEnd)
    return dragOutOfMenuInput(
        key,
        onArmed = { armed() },
        onDragStart = { dragStart(it) },
        onDrag = { dragMove(it) },
        onDragEnd = { dragEnd() },
        onGestureEnd = { gestureEnd(it) },
    )
}

private fun Modifier.dragOutOfMenuInput(
    key: Any,
    onArmed: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onGestureEnd: (cancelled: Boolean) -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val slop = viewConfiguration.touchSlop
        var start: Offset? = null
        // True: moved past slop. False: lifted (a tap) or lost. Null: held (long-press).
        val moved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var result: Boolean? = null
            while (result == null) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                result = when {
                    change == null || !change.pressed -> false
                    (change.position - down.position).getDistance() > slop -> {
                        val moved = change.position - down.position
                        // Mostly up or down: left unconsumed, so the menu scrolls (#110).
                        if (abs(moved.y) >= abs(moved.x)) return@withTimeoutOrNull false
                        change.consume()
                        start = change.position
                        true
                    }
                    else -> null
                }
            }
            result
        }
        if (moved == false) return@awaitEachGesture
        onArmed()
        var dragging = false
        var finished = false
        try {
            start?.let {
                dragging = true
                onDragStart(it)
            }
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                // Cancelled by the system, not lifted: no drop (abandoned below, #170).
                if (event.isCancel(change)) break
                change.consume()
                if (!change.pressed) {
                    if (dragging) onDragEnd()
                    finished = true
                    break
                }
                if (!dragging && (change.position - down.position).getDistance() > slop) {
                    dragging = true
                    onDragStart(change.position)
                }
                if (dragging) onDrag(change.position)
            }
        } finally {
            if (dragging) onGestureEnd(!finished)
        }
    }
}

@Composable
private fun IconImage(app: AppEntry, vm: LauncherViewModel, size: Dp, showDot: Boolean, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val style = LocalIconStyle.current
    val bitmap by produceState(vm.icons.peek(app, px, style), app.key, px, style) {
        value = vm.icons.icon(app, px, style)
    }
    Box(modifier.size(size)) {
        bitmap?.let {
            Image(it, contentDescription = null, modifier = Modifier.size(size))
            NotificationDot(showDot, it, Modifier.size(size))
        }
    }
}

/**
 * Dragging a shortcut out of an app's menu onto home, the dock or a folder, as on Pixel.
 * Positions are on screen: the menu is a window of its own.
 */
private class MenuShortcutDrag(
    /** The drag started, with the shortcut's home icon (if loaded) under the finger at the given position. */
    val onStart: (ShortcutInfo, ImageBitmap?, Offset) -> Unit,
    val onMove: (Offset) -> Unit,
    /** Let go: drop it. */
    val onEnd: () -> Unit,
    /** After the drag, however it ended (cancelled: the gesture was lost). */
    val onFinish: (cancelled: Boolean) -> Unit,
)

/**
 * The long-press menu. With [shortcutDrag], its shortcuts can be dragged out (press and move
 * sideways, or long-press and move any way; [dragOutOfMenu]); while one is ([hidden]), the
 * menu is invisible but stays open, as the drag's gesture is in its window.
 */
@Composable
private fun AppMenu(
    app: AppEntry,
    vm: LauncherViewModel,
    bounds: Rect?,
    notifications: NotificationDot?,
    extra: List<IconMenuAction>,
    hidden: Boolean,
    shortcutDrag: MenuShortcutDrag?,
    onDismiss: () -> Unit,
    onLaunched: () -> Unit,
) {
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val style = LocalIconStyle.current
    val dragIconPx = with(LocalDensity.current) { LocalIconSize.current.roundToPx() }
    // A system call, so off the main thread; the menu's other entries show meanwhile.
    val shortcuts by produceState(emptyList<ShortcutInfo>(), app.key) {
        value = withContext(Dispatchers.IO) { vm.actions.shortcuts(app) }
    }
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        modifier = Modifier.graphicsLayer { alpha = if (hidden) 0f else 1f },
        containerColor = if (hidden) Color.Transparent else MenuDefaults.containerColor,
        tonalElevation = if (hidden) 0.dp else MenuDefaults.TonalElevation,
        shadowElevation = if (hidden) 0.dp else MenuDefaults.ShadowElevation,
    ) {
        MenuNotifications(notifications, app, vm, bounds, onDismissMenu = onDismiss, onLaunched = onLaunched)
        shortcuts.forEach { s ->
            // Loaded ahead, so a drag can start with it straight away.
            val dragIcon by produceState<ImageBitmap?>(null, s, dragIconPx, style) {
                value = runCatching { vm.icons.pinned(s, dragIconPx, style) }.getOrNull()
            }
            val rowCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
            fun toScreen(local: Offset): Offset? =
                rowCoords[0]?.takeIf { it.isAttached }?.let { c -> runCatching { c.localToScreen(local) }.getOrNull() }
            DropdownMenuItem(
                modifier = if (shortcutDrag == null) Modifier else Modifier
                    .onGloballyPositioned { rowCoords[0] = it }
                    .dragOutOfMenu(
                        key = s.id,
                        onArmed = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                        onDragStart = { local -> toScreen(local)?.let { shortcutDrag.onStart(s, dragIcon, it) } },
                        onDrag = { local -> toScreen(local)?.let(shortcutDrag.onMove) },
                        onDragEnd = shortcutDrag.onEnd,
                        onGestureEnd = shortcutDrag.onFinish,
                    ),
                text = { Text(shortcutLabel(s), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { ShortcutIcon(s, vm) },
                onClick = {
                    onDismiss()
                    vm.actions.launchShortcut(s, bounds)
                    onLaunched()
                },
            )
        }
        if (shortcuts.isNotEmpty()) HorizontalDivider()
        extra.forEach { action ->
            DropdownMenuItem(text = { Text(stringResource(action.label)) }, onClick = { onDismiss(); action.onClick() })
        }
        DropdownMenuItem(text = { Text(stringResource(R.string.app_info)) }, onClick = { onDismiss(); vm.actions.appInfo(app, bounds) })
        DropdownMenuItem(text = { Text(stringResource(R.string.uninstall)) }, onClick = { onDismiss(); vm.actions.uninstall(app) })
    }
}

@Composable
private fun ShortcutIcon(shortcut: ShortcutInfo, vm: LauncherViewModel) {
    val px = with(LocalDensity.current) { 24.dp.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(null, shortcut.id) { value = vm.icons.shortcutIcon(shortcut, px) }
    Box(Modifier.size(24.dp)) { bitmap?.let { Image(it, null, Modifier.size(24.dp)) } }
}
