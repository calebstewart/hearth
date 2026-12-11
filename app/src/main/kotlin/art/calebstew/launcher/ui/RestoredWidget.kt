package art.calebstew.launcher.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.ItemPos

/** Starts adding again the widget of the *Re-add widget* placeholder at a home position (the activity binds it). */
val LocalReAddWidget = staticCompositionLocalOf<(ItemPos) -> Unit> { {} }

private val Corner = RoundedCornerShape(16.dp)

/**
 * A widget from a restored or imported layout ([art.calebstew.launcher.data.UnavailableReason.RestoredWidget]),
 * in the widget's own area: its name and *Re-add widget*. A tap adds it again in this place
 * (asking to bind and opening its setup screen as for a new widget). If its app isn't
 * installed (yet: apps are still being restored on a new phone), a tap says so.
 * Long-press shows [menuActions] (Remove). A screen reader gets the same as one button
 * ([iconSemantics]), with [menuActions] as actions.
 */
@Composable
fun RestoredWidget(tile: Tile.Unavailable, pos: ItemPos, menuActions: List<IconMenuAction>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val drag = LocalDragController.current
    val reAdd = LocalReAddWidget.current
    var menuOpen by remember { mutableStateOf(false) }
    val info = tile.widget
    val name = remember(info) { info?.let { runCatching { it.loadLabel(context.packageManager) }.getOrNull() } }
        ?: stringResource(R.string.widget)
    val action = stringResource(if (info != null) R.string.re_add_widget else R.string.restored_widget_missing)
    val colors = MaterialTheme.colorScheme

    val tap = {
        if (info != null) reAdd(pos) else Toast.makeText(context, R.string.restored_widget_unavailable, Toast.LENGTH_LONG).show()
    }

    Box(
        modifier
            .fillMaxSize()
            .background(colors.surfaceContainerHighest.copy(alpha = DISABLED_ALPHA), Corner)
            .border(1.dp, colors.outlineVariant, Corner)
            .iconGestures(
                key = tile.item,
                draggable = false,
                onTap = tap,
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
            .iconSemantics(
                description = "$name, $action",
                clickLabel = null,
                click = tap,
                longClickLabel = stringResource(R.string.icon_show_options),
                longClick = { menuOpen = true },
                actions = menuAccessibilityActions(menuActions),
            )
            .semantics { role = Role.Button }
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(
                painterResource(if (info != null) R.drawable.ic_widgets else R.drawable.ic_block),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Text(name, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Text(action, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        if (menuOpen) {
            DismissOnHome { menuOpen = false }
            DropdownMenu(expanded = true, onDismissRequest = { menuOpen = false }) {
                menuActions.forEach { item ->
                    DropdownMenuItem(text = { Text(stringResource(item.label)) }, onClick = { menuOpen = false; item.onClick() })
                }
            }
        }
    }
}
