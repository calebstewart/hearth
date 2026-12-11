package art.calebstew.launcher.data

import kotlin.math.abs

/*
 * Folders on the home pages and in the dock. A folder is one cell (one dock slot) holding an
 * ordered list of apps and shortcuts, one level deep. The rules here are generic in the key
 * type (K) and see inside folders through [FolderRules], so they can be unit-tested without
 * Android types, like the rest of the workspace rules.
 *
 * Invariant, restored after every change ([collapseFolders], applied by LauncherPrefs): every
 * folder holds at least two items. One left turns back into that item, in the folder's
 * place; an empty one goes.
 */

/** How the folder rules see keys of type K. */
interface FolderRules<K> {
    /** The items in [key], in order, if it is a folder; null for anything else. */
    fun childrenOf(key: K): List<K>?

    /** [folder] (a folder) holding [children] instead; same id and name. */
    fun withChildren(folder: K, children: List<K>): K

    /** A new, unnamed folder [id] holding [children]. */
    fun newFolder(id: Long, children: List<K>): K

    /** The id of [key] if it is a folder, otherwise null. */
    fun folderId(key: K): Long?

    /**
     * Whether [key] may be put in a folder: an app or shortcut this build understands. Never a
     * folder (one level deep), a widget or an unresolved entry.
     */
    fun mayGoInFolder(key: K): Boolean

    /**
     * Whether [a] and [b] (neither a folder) are the same item, counting an unresolved entry
     * as the item it will turn into ([isSameItem]). Unreadable entries match nothing.
     */
    fun isSame(a: K, b: K): Boolean
}

/** Rules for layouts without folders: no key is a folder, and keys are the same if equal. */
fun <K> noFolders(): FolderRules<K> = object : FolderRules<K> {
    override fun childrenOf(key: K): List<K>? = null
    override fun withChildren(folder: K, children: List<K>): K = error("Not a folder")
    override fun newFolder(id: Long, children: List<K>): K = error("No folders")
    override fun folderId(key: K): Long? = null
    override fun mayGoInFolder(key: K): Boolean = false
    override fun isSame(a: K, b: K): Boolean = a == b
}

/** Where a dragged item comes from. */
sealed interface ItemOrigin {
    /** A new placement: from the drawer, a suggestion or the widget picker. */
    data object New : ItemOrigin

    /** The item placed at [pos] (its top-left cell). */
    data class Placed(val pos: ItemPos) : ItemOrigin

    /** Item [index] of the folder at [folderPos]. */
    data class InFolder(val folderPos: ItemPos, val index: Int) : ItemOrigin
}

/**
 * An item in the layout: placed at [pos] itself, or item [index] of the folder at [pos].
 * Folders themselves are never entries; their items are.
 */
data class LayoutEntry<K>(val key: K, val pos: ItemPos, val index: Int? = null) {
    val container: Container get() = pos.container
}

/** Every item, including those in folders (folders themselves aren't listed), in layout order. */
fun <K> Workspace<K>.entries(folders: FolderRules<K>): List<LayoutEntry<K>> = items.flatMap { placed ->
    folders.childrenOf(placed.key)?.mapIndexed { i, child -> LayoutEntry(child, placed.pos, i) }
        ?: listOf(LayoutEntry(placed.key, placed.pos))
}

/** The folder whose cell is [pos], or null if there's no folder there. */
fun <K> Workspace<K>.folderAt(pos: ItemPos, folders: FolderRules<K>): PlacedItem<K>? =
    items.firstOrNull { it.pos == pos && folders.childrenOf(it.key) != null }

/** The placed folder with id [id], or null. */
fun <K> Workspace<K>.folderWithId(id: Long, folders: FolderRules<K>): PlacedItem<K>? =
    items.firstOrNull { folders.folderId(it.key) == id }

/**
 * Restore the folder invariant: a folder holding one item becomes that item, in its place
 * (one cell); an empty folder is removed. Everything else is unchanged.
 */
fun <K> Workspace<K>.collapseFolders(folders: FolderRules<K>): Workspace<K> {
    if (items.none { (folders.childrenOf(it.key)?.size ?: 2) < 2 }) return this
    return Workspace(
        items.mapNotNull { placed ->
            val children = folders.childrenOf(placed.key) ?: return@mapNotNull placed
            when (children.size) {
                0 -> null
                1 -> PlacedItem(children.single(), placed.pos)
                else -> placed
            }
        },
    )
}

/**
 * The same layout with every item converted, in folders too; items that convert to null
 * are dropped. Folders keep their place and the order of what is left, and are collapsed
 * if one item or none is left ([collapseFolders]). [transform] never sees a folder.
 */
fun <K> Workspace<K>.mapDeep(folders: FolderRules<K>, transform: (K) -> K?): Workspace<K> = Workspace(
    items.mapNotNull { placed ->
        val children = folders.childrenOf(placed.key)
            ?: return@mapNotNull transform(placed.key)?.let { PlacedItem(it, placed.pos, placed.span) }
        val mapped = children.mapNotNull(transform)
        if (mapped == children) placed else placed.copy(key = folders.withChildren(placed.key, mapped))
    },
).collapseFolders(folders)

/** Remove every item (in folders too) for which [predicate] is true. Never sees a folder. */
fun <K> Workspace<K>.removeDeep(folders: FolderRules<K>, predicate: (K) -> Boolean): Workspace<K> =
    mapDeep(folders) { it.takeUnless(predicate) }

/** An id for a new folder: one more than the largest in the layout. */
fun <K> Workspace<K>.nextFolderId(folders: FolderRules<K>): Long =
    (items.mapNotNull { folders.folderId(it.key) }.maxOrNull() ?: 0L) + 1

/**
 * The layout with item [origin] taken out of its folder, which may be left with one item
 * (call [collapseFolders] after the item has gone where it's going). Null if that folder
 * doesn't hold [key] at that index any more (the layout changed during the drag).
 */
fun <K> Workspace<K>.takeFromFolder(origin: ItemOrigin.InFolder, key: K, folders: FolderRules<K>): Workspace<K>? {
    val folder = folderAt(origin.folderPos, folders) ?: return null
    val children = folders.childrenOf(folder.key) ?: return null
    if (children.getOrNull(origin.index) != key) return null
    val left = children.filterIndexed { i, _ -> i != origin.index }
    return Workspace(items.map { if (it === folder) it.copy(key = folders.withChildren(folder.key, left)) else it })
}

/** Remove item [origin] (which must be [key]) from its folder and the layout. Null if it isn't there. */
fun <K> Workspace<K>.removeFromFolder(origin: ItemOrigin.InFolder, key: K, folders: FolderRules<K>): Workspace<K>? =
    takeFromFolder(origin, key, folders)?.collapseFolders(folders)

/**
 * Move item [from] (which must be [key]) of the folder at [folderPos] to index [to] (clamped
 * to the folder), the others closing up behind it. Null if it isn't there.
 */
fun <K> Workspace<K>.moveInFolder(folderPos: ItemPos, from: Int, to: Int, key: K, folders: FolderRules<K>): Workspace<K>? {
    val folder = folderAt(folderPos, folders) ?: return null
    val children = folders.childrenOf(folder.key) ?: return null
    if (children.getOrNull(from) != key) return null
    val moved = children.toMutableList().apply { add(to.coerceIn(0, lastIndex), removeAt(from)) }
    if (moved == children) return this
    return Workspace(items.map { if (it === folder) it.copy(key = folders.withChildren(folder.key, moved)) else it })
}

/**
 * Drop [key], dragged from [origin], at [to].
 *
 * Normally this is [Workspace.drop] ([span] for a new item; with [reflow], items in the way
 * on a home page may move aside). An item taken out of a folder is dropped as a new item
 * (it has no cell to swap into). With [intoFolder] (the user held it over the icon at [to]
 * long enough), it goes into a folder there instead:
 *  - onto a folder: added at its end, unless the folder already holds that item;
 *  - onto an app or shortcut (not the same item): the two become a new folder, in that cell,
 *    the target first;
 *  - onto anything else (a widget, a placeholder, an empty cell, itself): refused.
 * Only apps and shortcuts go into folders ([FolderRules.mayGoInFolder]): a folder dropped on
 * anything is moved as usual, never nested.
 *
 * A drag origin that no longer holds [key] (the layout changed meanwhile) counts as a new
 * item, as in [Workspace.drop], except for a folder, which is refused rather than copied.
 * Folders left with one item are collapsed ([collapseFolders]).
 *
 * Items for which [mayDock] is false (widgets) never end up in the dock: not dropped there,
 * and not swapped into the dock slot [key] came from ([Workspace.drop]).
 *
 * @return the new layout, or null if the drop is refused.
 */
fun <K> Workspace<K>.dropItem(
    key: K,
    origin: ItemOrigin,
    to: ItemPos,
    size: GridSize,
    folders: FolderRules<K>,
    intoFolder: Boolean = false,
    span: Span = Span.ONE,
    reflow: Boolean = false,
    mayDock: (K) -> Boolean = { true },
): Workspace<K>? {
    val (base, from) = resolveOrigin(key, origin, folders)
    if (folders.folderId(key) != null && from == null) return null
    val out = if (intoFolder) base.putInFolder(key, from, to, folders) else base.drop(key, from, to, size, span, reflow, mayDock)
    return out?.collapseFolders(folders)
}

/**
 * [dropItem], as the launcher does it: refused (null) if the result would put a second copy
 * of something in the dock ([addsDockDuplicate]) or an item that may not be there (a widget,
 * [mayDock]) in the dock ([putsUndockableInDock]). The outcome is checked as well as the
 * rules [dropItem] follows, so no way of getting there is missed.
 */
fun <K> Workspace<K>.checkedDrop(
    key: K,
    origin: ItemOrigin,
    to: ItemPos,
    size: GridSize,
    folders: FolderRules<K>,
    intoFolder: Boolean = false,
    span: Span = Span.ONE,
    reflow: Boolean = false,
    mayDock: (K) -> Boolean = { true },
): Workspace<K>? =
    dropItem(key, origin, to, size, folders, intoFolder, span, reflow, mayDock)
        ?.takeUnless { addsDockDuplicate(it, folders) || putsUndockableInDock(it, mayDock) }

/**
 * Whether going from this layout to [after] puts an item that may not be in the dock
 * ([mayDock] false: a widget) there. One that already was in the dock (stored that way by
 * something else) doesn't count, so it can still be moved within the dock or out of it.
 */
fun <K> Workspace<K>.putsUndockableInDock(after: Workspace<K>, mayDock: (K) -> Boolean): Boolean {
    val docked = after.inContainer(Container.Dock).filterNot { mayDock(it.key) }
    if (docked.isEmpty()) return false
    val before = inContainer(Container.Dock).mapTo(HashSet()) { it.key }
    return docked.any { it.key !in before }
}

/**
 * The category to name a new folder after: the one more than half of its items share
 * ([categories] has one per item, null for an item without one). Null if none is that common.
 */
fun <C : Any> suggestedCategory(categories: List<C?>): C? =
    categories.filterNotNull()
        .groupingBy { it }
        .eachCount()
        .entries
        .firstOrNull { it.value * 2 > categories.size }
        ?.key

/**
 * Whether the item at [other] is next to the one at [pos], for making a folder of the two
 * without dragging (an accessibility action): on the same home page one cell away (diagonals
 * too), or the dock slot either side.
 */
fun isNeighbour(pos: ItemPos, other: ItemPos): Boolean = when {
    pos == other || pos.container != other.container -> false
    pos.container == Container.Dock -> abs(pos.x - other.x) == 1
    else -> pos.page == other.page && abs(pos.x - other.x) <= 1 && abs(pos.y - other.y) <= 1
}

/**
 * Whether a folder at [other] is one an item at [pos] may be added to without dragging (an
 * accessibility action): a folder in the dock, or on the item's home page ([homePage], the
 * page showing, for an item in the dock).
 */
fun isFolderInReach(pos: ItemPos, other: ItemPos, homePage: Int): Boolean = when {
    pos == other -> false
    other.container == Container.Dock -> true
    else -> other.page == if (pos.container == Container.Home) pos.page else homePage
}

/**
 * The reflow [dropItem] would do for [key], dragged from [origin], dropped at [to] (not into
 * a folder): which items move aside, and where. Null if there's no reflow (see
 * [Workspace.reflow]). Doesn't check whether the drop is allowed. For the preview while the
 * item hovers; the drop works it out again.
 */
fun <K> Workspace<K>.reflowFor(key: K, origin: ItemOrigin, to: ItemPos, size: GridSize, folders: FolderRules<K>, span: Span = Span.ONE): Reflow<K>? {
    val (base, from) = resolveOrigin(key, origin, folders)
    if (folders.folderId(key) != null && from == null) return null
    return base.reflow(key, from, to, size, span)
}

/**
 * The layout to drop [key] into, and where it was placed (null if it is new, or no longer
 * where the drag started): an item from a folder is taken out of it first.
 */
private fun <K> Workspace<K>.resolveOrigin(key: K, origin: ItemOrigin, folders: FolderRules<K>): Pair<Workspace<K>, ItemPos?> =
    when (origin) {
        ItemOrigin.New -> this to null
        is ItemOrigin.Placed -> this to origin.pos.takeIf { p -> items.any { it.pos == p && it.key == key } }
        is ItemOrigin.InFolder -> (takeFromFolder(origin, key, folders) ?: this) to null
    }

private fun <K> Workspace<K>.putInFolder(key: K, from: ItemPos?, to: ItemPos, folders: FolderRules<K>): Workspace<K>? {
    if (!folders.mayGoInFolder(key) || from == to) return null
    // Exactly at [to]: only one-cell items are targets, and those sit at their own cell.
    val target = items.firstOrNull { it.pos == to }?.takeUnless { it.isMultiCell } ?: return null
    val children = folders.childrenOf(target.key)
    val merged = when {
        children != null -> if (children.any { folders.isSame(it, key) }) return null else folders.withChildren(target.key, children + key)
        folders.mayGoInFolder(target.key) && !folders.isSame(target.key, key) -> folders.newFolder(nextFolderId(folders), listOf(target.key, key))
        else -> return null
    }
    return Workspace(
        items.mapNotNull { placed ->
            when {
                placed === target -> PlacedItem(merged, to)
                placed.pos == from -> null
                else -> placed
            }
        },
    )
}
