package art.calebstew.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.PlacedTile
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.isFolderInReach
import art.calebstew.launcher.data.isNeighbour

/**
 * An accessibility action that chooses where [item], placed at [pos], goes into a folder:
 * an existing folder ([create] false) or a neighbour to make a new one with ([create] true).
 * [homePage] is the page showing, for an item in the dock.
 */
data class FolderChoiceRequest(val item: WorkspaceItem, val pos: ItemPos, val create: Boolean, val homePage: Int)

/**
 * Accessibility actions for an app or shortcut [item] placed at [pos] on home or in the
 * dock, for its icon's `a11yActions` (which adds its menu's): *Add to folder…* while a
 * folder is in reach ([isFolderInReach]) and *Create folder with…* while an app or shortcut
 * is next to it ([isNeighbour]), the screen reader's way to do what holding one icon over
 * another does. Each opens a list to choose from ([FolderChooser]). On a home page, also
 * *Move to page N* for each other page with room and *Move to new page*
 * ([moveToPageTargets]), instead of dragging it to the screen's edge; the page it went to shows.
 */
@Composable
internal fun placedItemActions(vm: LauncherViewModel, item: WorkspaceItem, pos: ItemPos): List<CustomAccessibilityAction> {
    val ui = LocalFolderUi.current
    val drag = LocalDragController.current
    val folders = vm.folders.collectAsStateWithLifecycle()
    val home = vm.homeItems.collectAsStateWithLifecycle()
    val dock = vm.dock.collectAsStateWithLifecycle()
    val homePage = { runCatching { drag.homePage() }.getOrDefault(0) }
    val canAdd by remember(pos) {
        derivedStateOf { folders.value.values.any { isFolderInReach(pos, it.pos, homePage()) } }
    }
    val canCreate by remember(pos) {
        derivedStateOf {
            val around = if (pos.container == Container.Dock) {
                dock.value.filter { it.pinned }.mapNotNull { slot -> slot.tile?.let { PlacedTile(it, slot.pos) } }
            } else {
                home.value
            }
            around.any { isNeighbour(pos, it.pos) && mayMakeFolder(it.tile) }
        }
    }
    val grid = vm.grid.collectAsStateWithLifecycle()
    val pageCount = vm.homePageCount.collectAsStateWithLifecycle()
    // Home icons only: the dock is on every page.
    val moveTo by remember(pos) {
        derivedStateOf {
            if (pos.container != Container.Home) return@derivedStateOf emptyList()
            val taken = home.value.groupingBy { it.pos.page }.fold(0) { cells, placed -> cells + placed.span.x * placed.span.y }
            moveToPageTargets(pos.page, pageCount.value, taken, grid.value.homeColumns * grid.value.homeRows)
        }
    }
    val addLabel = stringResource(R.string.add_to_folder)
    val createLabel = stringResource(R.string.create_folder_with)
    val resources = LocalContext.current.resources
    val newPageLabel = stringResource(R.string.move_to_new_page)
    return buildList {
        if (canAdd) add(CustomAccessibilityAction(addLabel) { ui.choose(FolderChoiceRequest(item, pos, create = false, homePage())); true })
        if (canCreate) add(CustomAccessibilityAction(createLabel) { ui.choose(FolderChoiceRequest(item, pos, create = true, homePage())); true })
        moveTo.forEach { page ->
            val label = if (page >= pageCount.value) newPageLabel else resources.getString(R.string.move_to_page, page + 1)
            add(
                CustomAccessibilityAction(label) {
                    vm.moveToPage(item, pos, page)?.also(drag.showPage) != null
                },
            )
        }
    }
}

/**
 * The home pages an icon on page [from] may be moved to with *Move to page N* (#128): every
 * other page with a free cell ([taken] cells of [cellsPerPage], by page), then a new page
 * ([pageCount]) unless the icon is alone on the last page (that would change nothing).
 */
internal fun moveToPageTargets(from: Int, pageCount: Int, taken: Map<Int, Int>, cellsPerPage: Int): List<Int> {
    val others = (0 until pageCount).filter { it != from && taken.getOrElse(it) { 0 } < cellsPerPage }
    val aloneOnLast = from == pageCount - 1 && taken.getOrElse(from) { 0 } <= 1
    return if (aloneOnLast) others else others + pageCount
}

/** Whether an item showing as [tile] could make a folder with another. */
private fun mayMakeFolder(tile: Tile): Boolean = when (tile) {
    is Tile.App, is Tile.Shortcut -> true
    is Tile.Unavailable -> tile.item is WorkspaceItem.App || tile.item is WorkspaceItem.Shortcut
    is Tile.Folder, is Tile.Widget -> false
}

/**
 * The list an *Add to folder…* or *Create folder with…* action opens: the folders, or the
 * neighbours, that would take the item ([LauncherViewModel.folderChoices]). Picking one
 * does what dropping the item there after holding it would.
 */
@Composable
fun FolderChooser(vm: LauncherViewModel, ui: FolderUi) {
    val request = ui.choosing ?: return
    val choices = remember(request) {
        runCatching { vm.folderChoices(request.item, request.pos, request.create, request.homePage) }.getOrDefault(emptyList())
    }
    AlertDialog(
        onDismissRequest = { ui.choose(null) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { ui.choose(null) }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(if (request.create) R.string.create_folder_with_title else R.string.add_to_folder_title)) },
        text = {
            if (choices.isEmpty()) {
                Text(stringResource(if (request.create) R.string.create_folder_with_none else R.string.add_to_folder_none))
            } else {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    choices.forEach { choice ->
                        val label = tileLabel(choice.tile)
                        Text(
                            if (choice.pos.container == Container.Dock) stringResource(R.string.folder_choice_in_dock, label) else label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    ui.choose(null)
                                    vm.dropChosenFolder(request.item, request.pos, choice.pos)
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
    )
}

/** What a tile is called, for lists. */
@Composable
private fun tileLabel(tile: Tile): String = when (tile) {
    is Tile.App -> tile.app.label
    is Tile.Shortcut -> tile.shortcut.label
    is Tile.Folder -> folderLabel(tile)
    is Tile.Unavailable -> tile.label ?: stringResource(R.string.unavailable_label)
    is Tile.Widget -> ""
}
