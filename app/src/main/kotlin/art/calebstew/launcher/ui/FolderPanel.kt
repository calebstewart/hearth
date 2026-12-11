package art.calebstew.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.ItemPos
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Which folder is open, shared by the folder icons (which open it) and its panel. */
class FolderUi {
    /** The open folder's id, or null if none is open. */
    var openId by mutableStateOf<Long?>(null)
        private set

    /** Where the open folder's icon is (root coordinates), for the panel to open from; null if not known. */
    var anchor by mutableStateOf<Rect?>(null)
        private set

    /**
     * True once an item dragged from the open folder has left its panel: the panel is out of
     * sight, but stays composed until the drag ends, as the drag's gesture lives in it.
     */
    var hiddenForDrag by mutableStateOf(false)
        private set

    /** True while the panel shrinks back into its icon ([animateClose]); it closes after. */
    var closing by mutableStateOf(false)
        private set

    /** An accessibility action's list of folders or neighbours to choose from, while it shows. */
    var choosing by mutableStateOf<FolderChoiceRequest?>(null)
        private set

    /** Whether a folder's panel is showing. */
    val isShowing: Boolean get() = openId != null && !hiddenForDrag

    /** Open folder [id], its panel growing out of [anchor] (its icon's bounds in root coordinates) if given. */
    fun open(id: Long, anchor: Rect? = null) {
        openId = id
        this.anchor = anchor
        hiddenForDrag = false
        closing = false
    }

    /** Close the open folder (and any list to choose a folder from) at once: launching an app, leaving home, ... */
    fun close() {
        openId = null
        choosing = null
        anchor = null
        hiddenForDrag = false
        closing = false
    }

    /** Close the open folder, its panel shrinking back into its icon (tap outside, Back). */
    fun animateClose() {
        if (openId != null && !hiddenForDrag) closing = true else close()
    }

    /** The panel of [id] has finished shrinking away. */
    internal fun finishClose(id: Long) {
        if (openId == id && closing) close()
    }

    fun hideForDrag() {
        hiddenForDrag = true
    }

    /** Show the list for [request] (null: hide it). */
    fun choose(request: FolderChoiceRequest?) {
        choosing = request
    }
}

val LocalFolderUi = staticCompositionLocalOf<FolderUi> { error("No FolderUi provided") }

/**
 * The open folder, over home with a scrim (tap it, Back or Home to close): its name, which
 * can be edited (saved when the keyboard's Done is pressed or the folder closes), and a grid
 * of its items. It opens next to its icon, growing out of it, and shrinks back into it when
 * closed, as on Pixel. A folder of more than [PAGE_SIZE] items (or fewer, where the screen
 * has no room for them: see [folderLayout]) is split into pages, swiped sideways, with dots
 * below.
 *
 *  - Tap an item to launch it (the folder closes).
 *  - Long-press for its menu, which includes *Remove*.
 *  - Long-press and drag to reorder (hold it at the panel's side to turn the page); drag out
 *    of the panel to move the item out of the folder (onto home, the dock, another folder or
 *    *Remove*): the panel then closes.
 *
 * Screen readers get it as a pane titled with the folder's name; home behind it is hidden.
 * Each item has *Move earlier*, *Move later*, *Move to home screen* and *Remove* actions.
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

    // Grows out of its icon on opening, and shrinks back into it on closing.
    val progress = remember(id) { Animatable(0f) }
    val closing = ui.closing
    LaunchedEffect(id, closing) {
        if (!closing) {
            progress.animateTo(1f, tween(OPEN_MS, easing = FastOutSlowInEasing))
        } else {
            try {
                progress.animateTo(0f, tween(CLOSE_MS, easing = FastOutSlowInEasing))
            } finally {
                currentUi.finishClose(id)
            }
        }
    }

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
    val density = LocalDensity.current
    val grid = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val nameHeight = folderNameHeight(density)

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
    val anchor = ui.anchor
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
                .graphicsLayer { alpha = progress.value }
                .background(SCRIM)
                .pointerInput(ui) { detectTapGestures { ui.animateClose() } }
                .semantics { onClick(label = closeLabel) { ui.animateClose(); true } },
        )
        AnchoredPanel(anchor, progress) { maxWidth, maxHeight ->
            // The grid fits the space the panel has (#105): narrow screens, landscape, large
            // display and font sizes get smaller cells, fewer columns or rows, or more pages.
            val layout = folderLayout(count, maxWidth, maxHeight, nameHeight, density)
            val pager = rememberPagerState { layout.pages }

            // The panel as a drop zone, while it shows: a drop on it reorders the folder.
            DisposableEffect(drag, id, hidden, layout, count) {
                val zone = FolderDropZone(
                    folderId = id,
                    coords = { card[0] },
                    slotAt = { p -> slotAt(p, grid[0], layout, pager.currentPage, count, density) },
                )
                if (!hidden) drag.folderZone = zone
                onDispose { if (drag.folderZone === zone) drag.folderZone = null }
            }
            TurnPagesWhileHeld(drag, id, pager, grid, density)

            Column(
                Modifier
                    .onGloballyPositioned { card[0] = it }
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    // Taps between items mustn't reach the scrim.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = name }
                    .padding(horizontal = PANEL_PADDING_X, vertical = PANEL_PADDING_Y),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FolderName(vm, tile, Modifier.width(layout.cellWidth * layout.columns))
                Spacer(Modifier.height(GRID_GAP))
                HorizontalPager(
                    state = pager,
                    modifier = Modifier
                        .size(layout.cellWidth * layout.columns, layout.cellHeight * layout.rows)
                        .onGloballyPositioned { grid[0] = it },
                    // Every page stays composed: a dragged item's gesture lives in its page.
                    beyondViewportPageCount = layout.pages,
                ) { page ->
                    Box(Modifier.fillMaxSize()) {
                        order.forEachIndexed { shownAt, index ->
                            // The dragged item (unseen) stays on its own page, where its
                            // gesture is; the others go where they're shown.
                            val onPage = if (index == dragged) index / layout.perPage else shownAt / layout.perPage
                            if (onPage != page) return@forEachIndexed
                            val cell = if (shownAt / layout.perPage == page) shownAt % layout.perPage else index % layout.perPage
                            key(keys[index]) {
                                Box(
                                    Modifier
                                        .offset(layout.cellWidth * (cell % layout.columns), layout.cellHeight * (cell / layout.columns))
                                        .size(layout.cellWidth, layout.cellHeight),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    FolderItem(vm, ui, tile, placed.pos, index, layout.icon)
                                }
                            }
                        }
                    }
                }
                if (layout.pages > 1) {
                    Spacer(Modifier.height(GRID_GAP))
                    FolderPageDots(pager)
                }
            }
        }
    }
}

/**
 * Lays out the panel ([content]) centred on [anchor] (the folder icon's bounds in root
 * coordinates; the middle of the screen if null), kept clear of the system bars and the
 * keyboard. While [progress] goes from 0 to 1 it grows out of the icon; back to 0, it
 * shrinks into it. [content] is given the most room it has, to fit itself in.
 */
@Composable
private fun AnchoredPanel(anchor: Rect?, progress: Animatable<Float, *>, content: @Composable (maxWidth: Dp, maxHeight: Dp) -> Unit) {
    val bars = WindowInsets.systemBars
    val ime = WindowInsets.ime
    Layout({ BoxWithConstraints { content(maxWidth, maxHeight) } }, Modifier.fillMaxSize()) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val margin = PANEL_MARGIN.roundToPx()
        val left = bars.getLeft(this, layoutDirection) + margin
        val right = width - bars.getRight(this, layoutDirection) - margin
        val top = bars.getTop(this) + margin
        val bottom = height - max(bars.getBottom(this), ime.getBottom(this)) - margin
        // Sized clear of the system bars, but not of the keyboard (which comes and goes while
        // the name is edited): the grid shouldn't reflow for it. Over it, the panel's top wins.
        val panel = measurables.firstOrNull()?.measure(
            Constraints(maxWidth = max(0, right - left), maxHeight = max(0, height - bars.getBottom(this) - margin - top)),
        )
        layout(width, height) {
            panel ?: return@layout
            // The anchor is in root coordinates; this layout fills the screen, normally at the root's origin.
            val origin = runCatching { coordinates?.positionInRoot() }.getOrNull() ?: Offset.Zero
            val icon = anchor?.translate(-origin)
            val cx = icon?.center?.x ?: (width / 2f)
            val cy = icon?.center?.y ?: (height / 2f)
            // Kept on screen: the bottom limit first, so the top (its name) wins if it can't all fit.
            val x = (cx - panel.width / 2f).roundToInt().coerceAtMost(right - panel.width).coerceAtLeast(left)
            val y = (cy - panel.height / 2f).roundToInt().coerceAtMost(bottom - panel.height).coerceAtLeast(top)
            val w = panel.width.coerceAtLeast(1).toFloat()
            val h = panel.height.coerceAtLeast(1).toFloat()
            val startX = icon?.let { (it.width / w).coerceIn(0f, 1f) } ?: OPEN_SCALE
            val startY = icon?.let { (it.height / h).coerceIn(0f, 1f) } ?: OPEN_SCALE
            val dx = cx - (x + w / 2f)
            val dy = cy - (y + h / 2f)
            panel.placeWithLayer(x, y) {
                val t = progress.value
                scaleX = startX + (1f - startX) * t
                scaleY = startY + (1f - startY) * t
                translationX = if (icon != null) dx * (1f - t) else 0f
                translationY = if (icon != null) dy * (1f - t) else 0f
                alpha = (t * 2f).coerceAtMost(1f)
            }
        }
    }
}

/** The open folder's page dots: the current page highlighted. */
@Composable
private fun FolderPageDots(pager: PagerState) {
    val description = stringResource(R.string.folder_page, pager.currentPage + 1, pager.pageCount)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val colors = MaterialTheme.colorScheme
        repeat(pager.pageCount) { page ->
            val selected = page == pager.currentPage
            Box(
                Modifier
                    .size(if (selected) 8.dp else 6.dp)
                    .background(if (selected) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f), CircleShape),
            )
        }
    }
}

/**
 * While an item of folder [id] is dragged and held near the left or right side of its grid
 * ([grid]), turn the page that way every so often, as home does at its edges.
 */
@Composable
private fun TurnPagesWhileHeld(drag: DragController, id: Long, pager: PagerState, grid: Array<LayoutCoordinates?>, density: Density) {
    val edge = with(density) { PAGE_EDGE.toPx() }
    LaunchedEffect(drag, id, pager) {
        snapshotFlow {
            val s = drag.session
            val p = s?.pointer
            if (s == null || (s.source as? DragSource.InFolder)?.folderId != id || p == null || !p.isSpecified) return@snapshotFlow 0
            val bounds = grid[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: return@snapshotFlow 0
            when {
                p.y !in bounds.top..bounds.bottom -> 0
                p.x in bounds.left..(bounds.left + edge) -> -1
                p.x in (bounds.right - edge)..bounds.right -> 1
                else -> 0
            }
        }.distinctUntilChanged().collectLatest { direction ->
            while (direction != 0) {
                delay(PAGE_TURN_MS)
                val next = pager.currentPage + direction
                if (next !in 0 until pager.pageCount) break
                pager.animateScrollToPage(next)
            }
        }
    }
}

/** Item [index] of [tile], the folder at [pos], in the open folder's grid. */
@Composable
private fun FolderItem(vm: LauncherViewModel, ui: FolderUi, tile: Tile.Folder, pos: ItemPos, index: Int, icon: IconFit) {
    val drag = LocalDragController.current
    val child = tile.children[index]
    val item = tile.items[index]
    val source = DragSource.InFolder(pos, tile.folder.id, index)
    val hidden = drag.isDragSource(tile.folder.id, index)
    val remove = listOf(IconMenuAction(R.string.remove) { vm.removeFromFolder(pos, index, item) })

    // For screen readers, instead of dragging.
    val count = tile.children.size
    val earlier = stringResource(R.string.move_earlier)
    val later = stringResource(R.string.move_later)
    val toHome = stringResource(R.string.move_to_home_screen)
    val removeLabel = stringResource(R.string.remove)
    val actions = Modifier.semantics(mergeDescendants = true) {
        customActions = buildList {
            if (index > 0) add(CustomAccessibilityAction(earlier) { vm.moveInFolder(pos, index, index - 1, item) })
            if (index < count - 1) add(CustomAccessibilityAction(later) { vm.moveInFolder(pos, index, index + 1, item) })
            add(CustomAccessibilityAction(toHome) { vm.moveOutOfFolder(pos, index, item) != null })
            add(CustomAccessibilityAction(removeLabel) { vm.removeFromFolder(pos, index, item) })
        }
    }
    when (child) {
        is Tile.App -> AppIcon(
            app = child.app,
            vm = vm,
            modifier = actions,
            onWallpaper = false,
            showLabel = icon.showLabel,
            iconSize = icon.size,
            dragSource = source,
            hidden = hidden,
            menuActions = remove,
            onLaunched = { ui.close() },
        )
        is Tile.Shortcut -> ShortcutIcon(
            shortcut = child.shortcut,
            dragSource = source,
            vm = vm,
            modifier = actions,
            showLabel = icon.showLabel,
            iconSize = icon.size,
            hidden = hidden,
            menuActions = remove,
            onWallpaper = false,
            onLaunched = { ui.close() },
        )
        is Tile.Unavailable -> UnavailableIcon(
            tile = child,
            vm = vm,
            modifier = actions,
            showLabel = icon.showLabel,
            iconSize = icon.size,
            menuActions = remove,
            onWallpaper = false,
        )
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
    val state = remember(id) { TextFieldState(tile.folder.name) }
    DisposableEffect(id) { onDispose { vm.renameFolder(id, state.text.toString()) } }
    val label = stringResource(R.string.folder_name)
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleLarge.copy(color = colors.onSurface, textAlign = TextAlign.Center)
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style,
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        onKeyboardAction = { focus.clearFocus() },
        modifier = modifier
            .onFocusChanged { if (!it.isFocused) vm.renameFolder(id, state.text.toString()) }
            .semantics { contentDescription = label },
        decorator = { field ->
            Box(Modifier.fillMaxWidth().padding(vertical = NAME_PADDING), contentAlignment = Alignment.Center) {
                if (state.text.isEmpty()) {
                    Text(stringResource(R.string.folder_default_name), style = style.copy(color = colors.onSurfaceVariant))
                }
                field()
            }
        },
    )
}

/** The height of the folder's name ([FolderName]), at the current font size. */
@Composable
private fun folderNameHeight(density: Density): Dp {
    val style = MaterialTheme.typography.titleLarge
    val line = when {
        style.lineHeight.isSp -> style.lineHeight
        style.fontSize.isSp -> style.fontSize * 1.3f
        else -> 28.sp
    }
    return with(density) { line.toDp() } + NAME_PADDING * 2 + NAME_SLACK
}

/**
 * How a folder is laid out: [columns] by [rows] cells of [cellWidth] by [cellHeight] a
 * page, over [pages], its items drawn as [icon].
 */
private data class FolderLayout(val columns: Int, val rows: Int, val pages: Int, val cellWidth: Dp, val cellHeight: Dp, val icon: IconFit) {
    val perPage: Int get() = columns * rows
}

/**
 * The layout of a folder of [count] items in a panel of at most [maxWidth] by [maxHeight],
 * its name [nameHeight] tall. Where there's room: up to 4 items in 2 columns, 9 in 3, then
 * 4 columns; past [PAGE_SIZE], pages of 4×4. Where there isn't (a narrow screen, landscape,
 * a large display or font size), cells shrink to what an icon and its label need, then
 * there are fewer rows or columns, and more pages; short rows (landscape) get more columns,
 * up to about [PAGE_SIZE] items a page. The grid is never bigger than the panel.
 */
private fun folderLayout(count: Int, maxWidth: Dp, maxHeight: Dp, nameHeight: Dp, density: Density): FolderLayout {
    val label = IconLabelGap + with(density) { IconLabelLineHeight.toDp() }
    val minCellWidth = IconSize + IconPadding * 2 + CELL_SLACK
    val minCellHeight = IconSize + IconPadding * 2 + label
    val gridWidth = (maxWidth - PANEL_PADDING_X * 2).coerceAtLeast(0.dp)
    val chrome = PANEL_PADDING_Y * 2 + nameHeight + GRID_GAP
    val preferred = when {
        count <= 4 -> 2
        count <= 9 -> 3
        else -> PAGE_COLUMNS
    }
    fun rowsFor(columns: Int) = ceil(count / columns.toFloat()).toInt().coerceAtLeast(1)

    fun fit(available: Dp): FolderLayout {
        val gridHeight = available.coerceAtLeast(0.dp)
        val maxRows = (gridHeight / minCellHeight).toInt().coerceIn(1, PAGE_ROWS)
        val maxColumns = (gridWidth / minCellWidth).toInt().coerceIn(1, max(PAGE_COLUMNS, ceil(PAGE_SIZE / maxRows.toFloat()).toInt()))
        var columns = preferred.coerceAtMost(maxColumns)
        while (columns < maxColumns && rowsFor(columns) > maxRows) columns++
        val onePage = count <= PAGE_SIZE && rowsFor(columns) <= maxRows
        val cols = if (onePage) columns else maxColumns
        val rows = if (onePage) rowsFor(columns) else maxRows
        val pages = if (onePage) 1 else ceil(count / (cols * rows).toFloat()).toInt()
        val cellWidth = minOf(CELL_WIDTH, gridWidth / cols)
        val cellHeight = minOf(maxOf(CELL_HEIGHT, minCellHeight), gridHeight / rows)
        // Only smaller than an icon and its label if not even one row or column fits.
        val labelled = cellHeight >= minCellHeight
        val iconSize = minOf(IconSize, cellHeight - IconPadding * 2 - (if (labelled) label else 0.dp), cellWidth - IconPadding * 2)
        return FolderLayout(cols, rows, pages, cellWidth, cellHeight, IconFit(iconSize.coerceAtLeast(MinIconSize), labelled))
    }
    val layout = fit(maxHeight - chrome)
    // Pages have dots below.
    return if (layout.pages > 1) fit(maxHeight - chrome - GRID_GAP - DOTS_HEIGHT) else layout
}

/** The position in a folder of [count] items, shown on [page] of [layout], that point [p] (root coordinates) is over. */
private fun slotAt(p: Offset, grid: LayoutCoordinates?, layout: FolderLayout, page: Int, count: Int, density: Density): Int? {
    val coords = grid?.takeIf { it.isAttached } ?: return null
    if (count == 0) return null
    val local = p - coords.positionInRoot()
    val cellW = with(density) { layout.cellWidth.toPx() }.coerceAtLeast(1f)
    val cellH = with(density) { layout.cellHeight.toPx() }.coerceAtLeast(1f)
    val col = floor(local.x / cellW).toInt().coerceIn(0, layout.columns - 1)
    val row = floor(local.y / cellH).toInt().coerceIn(0, layout.rows - 1)
    return (page * layout.perPage + row * layout.columns + col).coerceIn(0, count - 1)
}

private val SCRIM = Color.Black.copy(alpha = 0.32f)

/** A cell's size where there's room; smaller ones still fit an icon and its label. */
private val CELL_WIDTH = 80.dp
private val CELL_HEIGHT = 100.dp

/** Room beside an icon (and its padding) in the narrowest cell, for its label. */
private val CELL_SLACK = 4.dp

/** The panel's padding around its name and grid, the gap between them (and the page dots). */
private val PANEL_PADDING_X = 12.dp
private val PANEL_PADDING_Y = 16.dp
private val GRID_GAP = 8.dp

/** Padding above and below the name, and room for its text's height being a little off. */
private val NAME_PADDING = 8.dp
private val NAME_SLACK = 4.dp

/** The page dots' height ([FolderPageDots]: the current page's dot). */
private val DOTS_HEIGHT = 8.dp

private const val PAGE_COLUMNS = 4
private const val PAGE_ROWS = 4

/** Items on one page of a folder; a bigger folder has pages. */
private const val PAGE_SIZE = PAGE_COLUMNS * PAGE_ROWS

/** Space kept between the panel and the screen's edges (and the keyboard). */
private val PANEL_MARGIN = 16.dp

/** How near the grid's side a dragged item turns the page, and how long it's held there first. */
private val PAGE_EDGE = 24.dp
private const val PAGE_TURN_MS = 500L

private const val OPEN_MS = 250
private const val CLOSE_MS = 200

/** How big the panel starts (and ends) when it has no icon to grow out of. */
private const val OPEN_SCALE = 0.9f
