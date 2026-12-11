package art.calebstew.launcher.ui

import android.graphics.Rect
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import art.calebstew.launcher.R
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.data.PinnedShortcut
import art.calebstew.launcher.data.WorkspaceItem

/** Disabled shortcuts and unavailable items are drawn in greyscale, faded, as on Pixel. */
internal val Greyscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
internal const val DISABLED_ALPHA = 0.6f

/**
 * A pinned shortcut placed on the home grid, in the dock or in a folder ([dragSource]).
 *
 *  - Tap launches it. A disabled one shows the app's reason instead.
 *  - Long-press shows [menuActions] (Remove). There's no App info or Uninstall: the
 *    shortcut isn't an app.
 *  - Long-press then move drags it, like an app icon.
 *  - A screen reader stops on it once ([iconSemantics]), with [a11yActions] and [menuActions]
 *    as actions.
 *
 * No notification dot: dots belong to the app's own icon.
 */
@Composable
fun ShortcutIcon(
    shortcut: PinnedShortcut,
    dragSource: DragSource,
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    iconSize: Dp = LocalIconSize.current,
    menuActions: List<IconMenuAction> = emptyList(),
    hidden: Boolean = false,
    onWallpaper: Boolean = true,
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
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val current by rememberUpdatedState(shortcut)
    val currentSource by rememberUpdatedState(dragSource)

    val bitmap by produceState<ImageBitmap?>(vm.icons.peekPinned(shortcut.info, iconPx, style), shortcut.info, iconPx, style) {
        value = vm.icons.pinned(shortcut.info, iconPx, style)
    }

    val launch = {
        val failure = vm.launch(current, view, bounds)
        if (failure == null) {
            onLaunched()
        } else {
            val message = failure.appMessage ?: view.context.getString(R.string.shortcut_unavailable)
            Toast.makeText(view.context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val description = if (shortcut.enabled) shortcut.label else stringResource(R.string.unavailable_description, shortcut.label)

    Column(
        modifier = modifier
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .onGloballyPositioned { coords[0] = it }
            .iconSemantics(
                description = description,
                clickLabel = stringResource(R.string.icon_open),
                click = launch,
                longClickLabel = stringResource(R.string.icon_show_options),
                longClick = { menuOpen = true },
                actions = a11yActions + menuAccessibilityActions(menuActions),
            )
            .iconGestures(
                key = shortcut.key,
                draggable = true,
                onTap = launch,
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                    menuOpen = true
                },
                onDragStart = { local ->
                    menuOpen = false
                    val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@iconGestures
                    drag.start(
                        WorkspaceItem.Shortcut(current.key),
                        currentSource,
                        vm.icons.peekPinned(current.info, iconPx, style),
                        root,
                    )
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
        Box(
            Modifier
                .size(iconSize)
                .onGloballyPositioned { c ->
                    val r = c.boundsInWindow()
                    bounds = Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                },
        ) {
            bitmap?.let {
                Image(
                    it,
                    contentDescription = null,
                    colorFilter = if (shortcut.enabled) null else Greyscale,
                    alpha = if (shortcut.enabled) 1f else DISABLED_ALPHA,
                    modifier = Modifier.size(iconSize),
                )
            }
            if (menuOpen) {
                DismissOnHome { menuOpen = false }
                DropdownMenu(expanded = true, onDismissRequest = { menuOpen = false }) {
                    menuActions.forEach { action ->
                        DropdownMenuItem(text = { Text(stringResource(action.label)) }, onClick = { menuOpen = false; action.onClick() })
                    }
                }
            }
        }
        if (showLabel) IconLabel(shortcut.label, onWallpaper)
    }
}
