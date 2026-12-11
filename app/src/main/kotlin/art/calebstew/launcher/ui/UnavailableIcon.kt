package art.calebstew.launcher.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.annotation.StringRes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.UnavailableReason
import art.calebstew.launcher.data.WorkspaceItem
import kotlinx.coroutines.CancellationException

/**
 * A placed item that can't be shown right now ([Tile.Unavailable]), drawn greyed out so its
 * cell doesn't look empty. With a last known app or shortcut it shows that icon and label;
 * otherwise (private space, an unknown profile or kind, nothing known yet) a generic icon
 * and label that give nothing away.
 *
 *  - Tap explains why it's unavailable. For a paused work profile it offers to unpause.
 *  - Long-press shows [menuActions] (Remove). It can't be dragged.
 *  - A screen reader stops on it once ([iconSemantics]): its name and state, with
 *    [a11yActions] and [menuActions] as actions.
 */
@Composable
fun UnavailableIcon(
    tile: Tile.Unavailable,
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    iconSize: Dp = LocalIconSize.current,
    menuActions: List<IconMenuAction> = emptyList(),
    onWallpaper: Boolean = true,
    a11yActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val drag = LocalDragController.current
    var menuOpen by remember { mutableStateOf(false) }
    var askUnpause by remember { mutableStateOf(false) }
    val label = tile.label ?: stringResource(if (tile.reason == UnavailableReason.WorkPaused) R.string.unavailable_label_paused else R.string.unavailable_label)
    val description = when (tile.reason) {
        UnavailableReason.WorkPaused -> stringResource(R.string.unavailable_description_paused, label)
        else -> if (tile.label != null) stringResource(R.string.unavailable_description, label) else label
    }

    val explain = {
        if (tile.reason == UnavailableReason.WorkPaused) {
            askUnpause = true
        } else {
            Toast.makeText(context, explanation(tile), Toast.LENGTH_LONG).show()
        }
    }

    Column(
        modifier = modifier
            .iconSemantics(
                description = description,
                clickLabel = null,
                click = explain,
                longClickLabel = stringResource(R.string.icon_show_options),
                longClick = { menuOpen = true },
                actions = a11yActions + menuAccessibilityActions(menuActions),
            )
            .iconGestures(
                key = tile.item,
                draggable = false,
                onTap = explain,
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                    menuOpen = true
                },
                onDragStart = {},
                onDrag = {},
                onDragEnd = {},
                onGestureEnd = { drag.iconHeld = false },
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(iconSize)) {
            val bitmap = lastKnownIcon(tile, vm, iconSize)
            if (bitmap != null) {
                Image(bitmap, contentDescription = null, colorFilter = Greyscale, alpha = DISABLED_ALPHA, modifier = Modifier.size(iconSize))
            } else {
                GenericIcon(tile.reason, iconSize)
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
        if (showLabel) IconLabel(label, onWallpaper)
    }

    if (askUnpause) {
        DismissOnHome { askUnpause = false }
        AlertDialog(
            onDismissRequest = { askUnpause = false },
            title = { Text(stringResource(R.string.work_apps_paused)) },
            text = { Text(stringResource(R.string.unpause_to_use_item)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        askUnpause = false
                        if (!vm.setWorkPaused(false)) {
                            Toast.makeText(context, R.string.unpause_work_apps_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text(stringResource(R.string.unpause)) }
            },
            dismissButton = { TextButton(onClick = { askUnpause = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Why [tile] can't be shown, for a tap. Never says anything about private space. */
@StringRes
private fun explanation(tile: Tile.Unavailable): Int = when (tile.reason) {
    UnavailableReason.WorkPaused -> R.string.work_apps_paused
    UnavailableReason.Missing ->
        if (tile.item is WorkspaceItem.Shortcut) R.string.unavailable_shortcut else R.string.unavailable_app
    UnavailableReason.Hidden -> R.string.unavailable_hidden
    UnavailableReason.Unreadable -> R.string.unavailable_unreadable
    // Normally shown as a RestoredWidget instead.
    UnavailableReason.RestoredWidget -> R.string.restored_widget_unavailable
}

/** The last known icon (only set on [tile] when it may be shown), or null. */
@Composable
internal fun lastKnownIcon(tile: Tile.Unavailable, vm: LauncherViewModel, size: Dp): ImageBitmap? {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val style = LocalIconStyle.current
    val app = tile.app
    val shortcut = tile.shortcut
    val initial = when {
        app != null -> vm.icons.peek(app, px, style)
        shortcut != null -> vm.icons.peekPinned(shortcut.info, px, style)
        else -> null
    }
    val bitmap by produceState(initial, app?.key, shortcut?.info, px, style) {
        if (value != null) return@produceState
        // The app's profile may be paused, so loading can fail: keep the generic icon then.
        value = try {
            when {
                app != null -> vm.icons.icon(app, px, style)
                shortcut != null -> vm.icons.pinned(shortcut.info, px, style)
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
    }
    return bitmap
}

/**
 * A grey disc with a glyph: a pause sign for paused work apps, otherwise a "not available"
 * sign. Not described: the icon it's in says what it is.
 */
@Composable
internal fun GenericIcon(reason: UnavailableReason, size: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(size)
            .background(colors.surfaceContainerHighest.copy(alpha = DISABLED_ALPHA), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (reason == UnavailableReason.WorkPaused) R.drawable.ic_pause else R.drawable.ic_block),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(size * 0.45f),
        )
    }
}
