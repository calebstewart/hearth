package art.calebstew.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.ItemPos
import kotlinx.coroutines.flow.first
import kotlin.math.ceil
import kotlin.math.floor

/** Which folder is open, shared by the folder icons (which open it) and its panel. */
class FolderUi {
    /** The open folder's id, or null if none is open. */
    var openId by mutableStateOf<Long?>(null)
        private set

    /**
     * True once an item dragged from the open folder has left its panel: the panel is out of
     * sight, but stays composed until the drag ends, as the drag's gesture lives in it.
     */
    var hiddenForDrag by mutableStateOf(false)
        private set

    /** Whether a folder's panel is showing. */
    val isShowing: Boolean get() = openId != null && !hiddenForDrag

    fun open(id: Long) {
        openId = id
        hiddenForDrag = false
    }

    fun close() {
        openId = null
        hiddenForDrag = false
    }

    fun hideForDrag() {
        hiddenForDrag = true
    }
}

val LocalFolderUi = staticCompositionLocalOf<FolderUi> { error("No FolderUi provided") }

/**
 * The open folder, over home with a scrim (tap it, Back or Home to close): its name, which
 * can be edited (saved when the keyboard's Done is pressed or the folder closes), and a grid
 * of its items.
 *
 *  - Tap an item to launch it (the folder closes).
 *  - Long-press for its menu, which includes *Remove*.
 *  - Long-press and drag to reorder; drag out of the panel to move the item out of the
 *    folder (onto home, the dock, another folder or *Remove*): the panel then closes.
 *
 * Screen readers get it as a pane titled with the folder's name; home behind it is hidden.
 */
@Composable
fun FolderPanel(vm: LauncherViewModel, ui: FolderUi) {
    val id = ui.openId ?: return
    val folders by vm.folders.collectAsStateWithLifecycle()
    val placed = folders[id]
    val tile = placed?.tile as? Tile.Folder
    if (placed == null || tile == null) {
        // Gone: removed, collapsed into its last item, its page removed...
        LaunchedEffect(id) { ui.close() }
        return
    }
    val drag = LocalDragController.current
    val hidden = ui.hiddenForDrag
    val currentUi by rememberUpdatedState(ui)

    // A drag from this folder leaving the panel: hide it, and close it once the drag ends.
    val card = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LaunchedEffect(drag, id) {
        snapshotFlow {
            val s = drag.session
            val p = s?.pointer
            s != null && (s.source as? DragSource.InFolder)?.folderId == id && p != null && p.isSpecified &&
                card[0]?.takeIf { it.isAttached }?.boundsInRoot()?.contains(p) == false
        }.first { it }
        currentUi.hideForDrag()
    }
    if (hidden) {
        LaunchedEffect(drag) {
            snapshotFlow { drag.session == null }.first { it }
            currentUi.close()
        }
    }

    val count = tile.children.size
    val columns = when {
        count <= 4 -> 2
        count <= 9 -> 3
        else -> 4
    }
    val rows = ceil(count / columns.toFloat()).toInt().coerceAtLeast(1)
    val density = LocalDensity.current
    val grid = remember { arrayOfNulls<LayoutCoordinates>(1) }

    // The panel as a drop zone, while it shows: a drop on it reorders the folder.
    DisposableEffect(drag, id, hidden, columns, count) {
        val zone = FolderDropZone(
            folderId = id,
            coords = { card[0] },
            slotAt = { p -> slotAt(p, grid[0], columns, rows, count, density) },
        )
        if (!hidden) drag.folderZone = zone
        onDispose { if (drag.folderZone === zone) drag.folderZone = null }
    }

    // Live reordering: the dragged item takes the slot it's held over, the others close up.
    val dragged = (drag.session?.source as? DragSource.InFolder)?.takeIf { it.folderId == id }?.index
    val slotState = remember(drag) { derivedStateOf { (drag.target as? DropTarget.FolderSlot)?.index } }
    val slot = slotState.value
    val order = remember(count, dragged, slot) {
        val indices = (0 until count).toMutableList()
        if (dragged != null && dragged < count && slot != null) indices.add(slot.coerceIn(0, count - 1), indices.removeAt(dragged))
        indices
    }
    // Stable keys for the items however they're ordered (an item could be in the folder twice).
    val keys = remember(tile.items) { tile.items.mapIndexed { i, item -> item to tile.items.take(i).count { it == item } } }

    val name = folderLabel(tile)
    val closeLabel = stringResource(R.string.close_folder)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .hiddenFromAccessibility(hidden),
    ) {
        // The scrim: dims home, and a tap on it closes the folder.
        Box(
            Modifier
                .fillMaxSize()
                .background(SCRIM)
                .pointerInput(ui) { detectTapGestures { ui.close() } }
                .semantics { onClick(label = closeLabel) { ui.close(); true } },
        )
        Column(
            Modifier
                .align(Alignment.Center)
                .imePadding()
                .onGloballyPositioned { card[0] = it }
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                // Taps between items mustn't reach the scrim.
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = name }
                .padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FolderName(vm, tile, Modifier.width(CELL_WIDTH * columns))
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .heightIn(max = CELL_HEIGHT * MAX_VISIBLE_ROWS)
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(Modifier.size(CELL_WIDTH * columns, CELL_HEIGHT * rows).onGloballyPositioned { grid[0] = it }) {
                    order.forEachIndexed { shownAt, index ->
                        key(keys[index]) {
                            Box(
                                Modifier
                                    .offset(CELL_WIDTH * (shownAt % columns), CELL_HEIGHT * (shownAt / columns))
                                    .size(CELL_WIDTH, CELL_HEIGHT),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                FolderItem(vm, ui, tile, placed.pos, index)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Item [index] of [tile], the folder at [pos], in the open folder's grid. */
@Composable
private fun FolderItem(vm: LauncherViewModel, ui: FolderUi, tile: Tile.Folder, pos: ItemPos, index: Int) {
    val drag = LocalDragController.current
    val child = tile.children[index]
    val item = tile.items[index]
    val source = DragSource.InFolder(pos, tile.folder.id, index)
    val hidden = drag.isDragSource(tile.folder.id, index)
    val remove = listOf(IconMenuAction(R.string.remove) { vm.removeFromFolder(pos, index, item) })
    when (child) {
        is Tile.App -> AppIcon(
            app = child.app,
            vm = vm,
            onWallpaper = false,
            dragSource = source,
            hidden = hidden,
            menuActions = remove,
            onLaunched = { ui.close() },
        )
        is Tile.Shortcut -> ShortcutIcon(
            shortcut = child.shortcut,
            dragSource = source,
            vm = vm,
            hidden = hidden,
            menuActions = remove,
            onWallpaper = false,
            onLaunched = { ui.close() },
        )
        is Tile.Unavailable -> UnavailableIcon(tile = child, vm = vm, menuActions = remove, onWallpaper = false)
        // Never in a folder.
        is Tile.Folder, is Tile.Widget -> Unit
    }
}

/**
 * The folder's name, editable in place. Unnamed shows "Folder" as a hint. Saved when the
 * keyboard's Done is pressed, when it loses focus, and when the folder closes.
 */
@Composable
private fun FolderName(vm: LauncherViewModel, tile: Tile.Folder, modifier: Modifier = Modifier) {
    val id = tile.folder.id
    val focus = LocalFocusManager.current
    var text by remember(id) { mutableStateOf(TextFieldValue(tile.folder.name)) }
    val latest by rememberUpdatedState(text.text)
    DisposableEffect(id) { onDispose { vm.renameFolder(id, latest) } }
    val label = stringResource(R.string.folder_name)
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleLarge.copy(color = colors.onSurface, textAlign = TextAlign.Center)
    BasicTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = modifier
            .onFocusChanged { if (!it.isFocused) vm.renameFolder(id, latest) }
            .semantics { contentDescription = label },
        decorationBox = { field ->
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                if (text.text.isEmpty()) {
                    Text(stringResource(R.string.folder_default_name), style = style.copy(color = colors.onSurfaceVariant))
                }
                field()
            }
        },
    )
}

/** The position in a folder of [count] items laid out in [columns] that point [p] (root coordinates) is over. */
private fun slotAt(p: Offset, grid: LayoutCoordinates?, columns: Int, rows: Int, count: Int, density: androidx.compose.ui.unit.Density): Int? {
    val coords = grid?.takeIf { it.isAttached } ?: return null
    if (count == 0) return null
    val local = p - coords.positionInRoot()
    val cellW = with(density) { CELL_WIDTH.toPx() }
    val cellH = with(density) { CELL_HEIGHT.toPx() }
    val col = floor(local.x / cellW).toInt().coerceIn(0, columns - 1)
    val row = floor(local.y / cellH).toInt().coerceIn(0, rows - 1)
    return (row * columns + col).coerceIn(0, count - 1)
}

private val SCRIM = Color.Black.copy(alpha = 0.32f)
private val CELL_WIDTH = 80.dp
private val CELL_HEIGHT = 100.dp
private const val MAX_VISIBLE_ROWS = 4
