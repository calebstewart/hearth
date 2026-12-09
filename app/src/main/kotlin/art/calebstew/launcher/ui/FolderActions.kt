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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.PlacedTile
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemOrigin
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
 * Accessibility for an icon: one node (its icon and label merged) with [menuActions] as
 * custom actions, as its long-press menu is out of a screen reader's reach.
 */
internal fun Modifier.iconActions(menuActions: List<IconMenuAction>, labels: List<String>): Modifier =
    semantics(mergeDescendants = true) {
        customActions = menuActions.zip(labels) { action, label -> CustomAccessibilityAction(label) { action.onClick(); true } }
    }

/**
 * [iconActions] for an app or shortcut [item] placed at [pos] on home or in the dock, with
 * *Add to folder…* while a folder is in reach ([isFolderInReach]) and *Create folder with…*
 * while an app or shortcut is next to it ([isNeighbour]): the screen reader's way to do
 * what holding one icon over another does. Each opens a list to choose from
 * ([FolderChooser]).
 */
@Composable
internal fun Modifier.placedItemActions(
    vm: LauncherViewModel,
    item: WorkspaceItem,
    pos: ItemPos,
    menuActions: List<IconMenuAction>,
): Modifier {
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
    val addLabel = stringResource(R.string.add_to_folder)
    val createLabel = stringResource(R.string.create_folder_with)
    val labels = menuActions.map { stringResource(it.label) }
    return semantics(mergeDescendants = true) {
        customActions = buildList {
            if (canAdd) add(CustomAccessibilityAction(addLabel) { ui.choose(FolderChoiceRequest(item, pos, create = false, homePage())); true })
            if (canCreate) add(CustomAccessibilityAction(createLabel) { ui.choose(FolderChoiceRequest(item, pos, create = true, homePage())); true })
            addAll(menuActions.zip(labels) { action, label -> CustomAccessibilityAction(label) { action.onClick(); true } })
        }
    }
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
                                    vm.drop(request.item, ItemOrigin.Placed(request.pos), choice.pos, intoFolder = true)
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
