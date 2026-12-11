package art.calebstew.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.notifications.PackageUser
import art.calebstew.launcher.notifications.folderDotCount

/** The label of a folder: its name, or "Folder" if it has none. */
@Composable
fun folderLabel(tile: Tile.Folder): String = tile.folder.name.ifBlank { stringResource(R.string.folder_default_name) }

/** A folder's background: a light surface over the wallpaper, as on Pixel. */
@Composable
internal fun folderBackground(): Color = MaterialTheme.colorScheme.surfaceContainerHigh

/**
 * A folder on the home grid or in the dock, at [pos].
 *
 *  - Tap opens it ([onOpen], given the icon's bounds in root coordinates for the panel to grow out of).
 *  - Long-press shows [menuActions] (Remove); long-press then move drags it, like an app.
 *  - Its apps' notification dots show as one dot, counted together.
 *  - A screen reader hears its name, how many items it holds and how many notifications;
 *    activating it opens it, and its actions include *Open folder* and [menuActions].
 */
@Composable
fun FolderIcon(
    tile: Tile.Folder,
    pos: ItemPos,
    vm: LauncherViewModel,
    onOpen: (anchor: Rect?) -> Unit,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    iconSize: Dp = LocalIconSize.current,
    menuActions: List<IconMenuAction> = emptyList(),
    hidden: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val drag = LocalDragController.current
    var menuOpen by remember { mutableStateOf(false) }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val current by rememberUpdatedState(tile)
    val currentPos by rememberUpdatedState(pos)
    val openWith by rememberUpdatedState(onOpen)
    val iconCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val open = { openWith(iconCoords[0]?.takeIf { it.isAttached }?.let { runCatching { it.boundsInRoot() }.getOrNull() }) }

    val dots = vm.notificationDots.collectAsStateWithLifecycle()
    val owners = remember(tile.children) {
        tile.children.mapNotNull { (it as? Tile.App)?.app?.let { app -> PackageUser(app.packageName, app.key.user) } }
    }
    val dotCount by remember(dots, owners) { derivedStateOf { folderDotCount(owners, dots.value) } }

    val label = folderLabel(tile)
    val described = pluralStringResource(R.plurals.folder_description, tile.children.size, label, tile.children.size)
    val description = if (dotCount > 0) {
        stringResource(R.string.description_with_notifications, described, pluralStringResource(R.plurals.notification_count, dotCount, dotCount))
    } else {
        described
    }
    val openLabel = stringResource(R.string.open_folder)
    val showOptionsLabel = stringResource(R.string.icon_show_options)
    val menuA11yActions = menuAccessibilityActions(menuActions)
    val dotColor = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .onGloballyPositioned { coords[0] = it }
            .clearAndSetSemantics {
                contentDescription = description
                onClick(label = openLabel) { open(); true }
                onLongClick(label = showOptionsLabel) { menuOpen = true; true }
                customActions = listOf(CustomAccessibilityAction(openLabel) { open(); true }) + menuA11yActions
            }
            .iconGestures(
                key = tile.itemKey,
                draggable = true,
                onTap = { open() },
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                    menuOpen = true
                },
                onDragStart = { local ->
                    menuOpen = false
                    val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@iconGestures
                    val dragged = current
                    drag.start(dragged.folder, DragSource.Placed(currentPos), icon = null, pointer = root) {
                        FolderPreview(dragged, vm, LocalIconSize.current)
                    }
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
        Box(Modifier.size(iconSize).onGloballyPositioned { iconCoords[0] = it }) {
            FolderPreview(tile, vm, iconSize)
            NotificationDot(dotCount > 0, { dotColor }, Modifier.size(iconSize))
            if (menuOpen) {
                DismissOnHome { menuOpen = false }
                DropdownMenu(expanded = true, onDismissRequest = { menuOpen = false }) {
                    menuActions.forEach { action ->
                        DropdownMenuItem(text = { Text(stringResource(action.label)) }, onClick = { menuOpen = false; action.onClick() })
                    }
                }
            }
        }
        if (showLabel) IconLabel(label, onWallpaper = true)
    }
}

/**
 * A folder's icon: its first four items, small, on a tinted shape matching the icon shape
 * setting, as on Pixel. Two items sit side by side, a third goes centred below them.
 */
@Composable
fun FolderPreview(tile: Tile.Folder, vm: LauncherViewModel, size: Dp, modifier: Modifier = Modifier) {
    val style = LocalIconStyle.current
    val shape = remember(style.shape) { style.shape.toComposeShape() }
    val shown = tile.children.take(4)
    val margin = size * PREVIEW_MARGIN
    val gap = size * PREVIEW_GAP
    val mini = (size - margin * 2 - gap) / 2
    Box(modifier.size(size).background(folderBackground(), shape)) {
        shown.forEachIndexed { i, child ->
            val row = i / 2
            val inRow = if (row == 0) minOf(shown.size, 2) else shown.size - 2
            val col = i % 2
            // A row with one icon is centred; with only one row, it's centred vertically.
            val x = if (inRow == 1) (size - mini) / 2 else margin + (mini + gap) * col
            val y = if (shown.size <= 2) (size - mini) / 2 else margin + (mini + gap) * row
            TileImage(child, vm, mini, Modifier.offset(x, y))
        }
    }
}

/** Just the icon of an app, shortcut or placeholder tile, at [size]. Nothing for other tiles. */
@Composable
internal fun TileImage(tile: Tile, vm: LauncherViewModel, size: Dp, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val style = LocalIconStyle.current
    when (tile) {
        is Tile.App -> {
            val bitmap by produceState(vm.icons.peek(tile.app, px, style), tile.app.key, px, style) {
                value = vm.icons.icon(tile.app, px, style)
            }
            bitmap?.let { Image(it, contentDescription = null, modifier = modifier.size(size)) }
        }
        is Tile.Shortcut -> {
            val info = tile.shortcut.info
            val bitmap by produceState<ImageBitmap?>(vm.icons.peekPinned(info, px, style), info, px, style) {
                value = vm.icons.pinned(info, px, style)
            }
            val enabled = tile.shortcut.enabled
            bitmap?.let {
                Image(
                    it,
                    contentDescription = null,
                    colorFilter = if (enabled) null else Greyscale,
                    alpha = if (enabled) 1f else DISABLED_ALPHA,
                    modifier = modifier.size(size),
                )
            }
        }
        is Tile.Unavailable -> Box(modifier.size(size)) {
            val bitmap = lastKnownIcon(tile, vm, size)
            if (bitmap != null) {
                Image(bitmap, contentDescription = null, colorFilter = Greyscale, alpha = DISABLED_ALPHA, modifier = Modifier.size(size))
            } else {
                GenericIcon(tile.reason, size = size)
            }
        }
        is Tile.Folder, is Tile.Widget -> Unit
    }
}

/**
 * Where a dragged icon will go into a folder: the folder shape, a little bigger than an icon,
 * growing in behind the icon it's held over (as Pixel does). Laid out like [DropOutline], so
 * it lines up with the icon in that cell.
 */
@Composable
fun FolderDropPreview(showLabel: Boolean, modifier: Modifier = Modifier, iconSize: Dp = LocalIconSize.current) {
    val style = LocalIconStyle.current
    val shape = remember(style.shape) { style.shape.toComposeShape() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(Unit) { scale.animateTo(FOLDER_DROP_SCALE) }
    val color = folderBackground().copy(alpha = 0.9f)
    Column(modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(iconSize)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .background(color, shape),
        )
        if (showLabel) {
            Spacer(Modifier.height(IconLabelGap))
            // Same text metrics as the real label, so the shape sits at the icon's height.
            Text(" ", style = MaterialTheme.typography.bodySmall.copy(fontSize = IconLabelFontSize, lineHeight = IconLabelLineHeight), maxLines = 1)
        }
    }
}

/** How much bigger than an icon the folder shape grows while an icon is held over another. */
private const val FOLDER_DROP_SCALE = 1.3f

/** Space around and between the small icons in a folder's icon, as fractions of its size. */
private const val PREVIEW_MARGIN = 0.15f
private const val PREVIEW_GAP = 0.06f
