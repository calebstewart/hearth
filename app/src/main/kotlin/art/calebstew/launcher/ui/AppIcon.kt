package art.calebstew.launcher.ui

import android.content.pm.ShortcutInfo
import android.graphics.Rect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.data.AppEntry

val IconSize = 56.dp

/** Extra long-press menu entries that depend on where the icon is shown. */
data class IconMenuAction(val label: String, val onClick: () -> Unit)

/**
 * An app icon with label. Tap launches with a scale-up animation from the icon's bounds;
 * long-press shows app shortcuts plus [menuActions], App info and Uninstall.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppIcon(
    app: AppEntry,
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
    onWallpaper: Boolean = false,
    showLabel: Boolean = true,
    iconSize: Dp = IconSize,
    menuActions: List<IconMenuAction> = emptyList(),
    onLaunched: () -> Unit = {},
) {
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .combinedClickable(
                onClick = {
                    vm.launch(app, view, bounds)
                    onLaunched()
                },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                },
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            IconImage(
                app, vm, iconSize,
                Modifier.onGloballyPositioned { c ->
                    val r = c.boundsInWindow()
                    bounds = Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                },
            )
            if (menuOpen) {
                AppMenu(app, vm, bounds, menuActions, onDismiss = { menuOpen = false }, onLaunched = onLaunched)
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(6.dp))
            val base = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, textAlign = TextAlign.Center)
            Text(
                text = app.label,
                style = if (onWallpaper) base.onWallpaper() else base.copy(color = MaterialTheme.colorScheme.onSurface),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            )
        }
    }
}

@Composable
private fun IconImage(app: AppEntry, vm: LauncherViewModel, size: Dp, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bitmap by produceState(vm.icons.peek(app), app.key, px) { value = vm.icons.icon(app, px) }
    Box(modifier.size(size)) {
        bitmap?.let { Image(it, contentDescription = app.label, modifier = Modifier.size(size)) }
    }
}

@Composable
private fun AppMenu(
    app: AppEntry,
    vm: LauncherViewModel,
    bounds: Rect?,
    extra: List<IconMenuAction>,
    onDismiss: () -> Unit,
    onLaunched: () -> Unit,
) {
    val shortcuts by produceState(emptyList<ShortcutInfo>(), app.key) { value = vm.actions.shortcuts(app) }
    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        shortcuts.forEach { s ->
            DropdownMenuItem(
                text = { Text(s.shortLabel?.toString() ?: s.id, maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
            DropdownMenuItem(text = { Text(action.label) }, onClick = { onDismiss(); action.onClick() })
        }
        DropdownMenuItem(text = { Text("App info") }, onClick = { onDismiss(); vm.actions.appInfo(app, bounds) })
        DropdownMenuItem(text = { Text("Uninstall") }, onClick = { onDismiss(); vm.actions.uninstall(app) })
    }
}

@Composable
private fun ShortcutIcon(shortcut: ShortcutInfo, vm: LauncherViewModel) {
    val px = with(LocalDensity.current) { 24.dp.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(null, shortcut.id) { value = vm.icons.shortcutIcon(shortcut, px) }
    Box(Modifier.size(24.dp)) { bitmap?.let { Image(it, null, Modifier.size(24.dp)) } }
}
