package art.calebstew.launcher.data

/*
 * Undo for *Remove* (#128): what a removal took out of the layout, and how to put it back
 * where it was. Generic in the key, like the rest of the workspace rules, so it can be
 * unit-tested without Android types.
 */

/**
 * What a removal took out, to put back with [restoreRemoval].
 *
 * @param placed the item as it was placed (for an item taken out of a folder, that folder as
 *   it was, with the item still in it).
 * @param index for an item taken out of a folder, its index there; null for a placed item.
 * @param pageEmptied whether the removal left its home page empty, so the page went
 *   ([Workspace.removeEmptyPages]) and the pages after it moved down one.
 */
data class Removal<K>(val placed: PlacedItem<K>, val index: Int? = null, val pageEmptied: Boolean = false)

/**
 * What removing the item whose top-left is [pos] takes out ([Workspace.remove]), or null if
 * there's nothing there.
 */
fun <K> Workspace<K>.removalAt(pos: ItemPos): Removal<K>? {
    val placed = items.firstOrNull { it.pos == pos } ?: return null
    val emptied = pos.container == Container.Home && pos.page > 0 &&
        items.none { it !== placed && it.pos.container == Container.Home && it.pos.page == pos.page }
    return Removal(placed, pageEmptied = emptied)
}

/**
 * What taking item [origin] ([key]) out of its folder takes out ([removeFromFolder]), or null
 * if that folder doesn't hold [key] there.
 */
fun <K> Workspace<K>.removalFromFolder(origin: ItemOrigin.InFolder, key: K, folders: FolderRules<K>): Removal<K>? {
    val folder = folderAt(origin.folderPos, folders) ?: return null
    if (folders.childrenOf(folder.key)?.getOrNull(origin.index) != key) return null
    return Removal(folder, index = origin.index)
}

/** The keys [removal] would put back: the item, or for a folder, each of its items. */
fun <K> Removal<K>.restoredKeys(folders: FolderRules<K>): List<K> = when (index) {
    null -> folders.childrenOf(placed.key) ?: listOf(placed.key)
    else -> listOfNotNull(folders.childrenOf(placed.key)?.getOrNull(index))
}

/**
 * The layout with [removal] put back as it was, as far as the layout allows now:
 *  - a placed item goes back to its own area (its page made again first, if the removal
 *    took the page away). If that area has been taken since, it goes to the nearest free
 *    area on that page or dock; failing that, a home item goes to the first free area (a new
 *    page if need be) and a dock item isn't put back;
 *  - an item taken out of a folder goes back into that folder (found by id, wherever it is
 *    now) at its old index. If the folder was left with one item and turned back into it
 *    ([collapseFolders]), and that item is still where the folder was, the folder comes back
 *    as it was. Otherwise it isn't put back.
 *
 * Null if it can't be put back. The caller still checks the result is allowed (a second copy
 * of something in the dock, say).
 */
fun <K> Workspace<K>.restoreRemoval(removal: Removal<K>, size: GridSize, folders: FolderRules<K>): Workspace<K>? {
    val placed = removal.placed
    val index = removal.index
    if (index != null) {
        val children = folders.childrenOf(placed.key) ?: return null
        val key = children.getOrNull(index) ?: return null
        val folderId = folders.folderId(placed.key)
        val folder = folderId?.let { folderWithId(it, folders) }
        if (folder != null) {
            val now = folders.childrenOf(folder.key) ?: return null
            if (now.any { folders.isSame(it, key) }) return null
            val back = now.toMutableList().apply { add(index.coerceIn(0, now.size), key) }
            return Workspace(items.map { if (it === folder) it.copy(key = folders.withChildren(folder.key, back)) else it })
        }
        // Collapsed: the one item left is where the folder was.
        val left = children.filterIndexed { i, _ -> i != index }.singleOrNull() ?: return null
        val single = items.firstOrNull { it.pos == placed.pos && it.key == left } ?: return null
        return Workspace(items.map { if (it === single) placed else it })
    }

    val pos = placed.pos
    val span = placed.footprint
    // The page the removal took away comes back: later pages move up one again. Only if
    // something now sits on that page number (otherwise there's nothing to make room for).
    val base = if (removal.pageEmptied && items.any { it.pos.container == Container.Home && it.pos.page == pos.page }) {
        Workspace(items.map { if (it.pos.container == Container.Home && it.pos.page >= pos.page) it.copy(pos = it.pos.copy(page = it.pos.page + 1)) else it })
    } else {
        this
    }
    val home = pos.container == Container.Home
    val at = pos.takeIf { base.isFree(it, span, size) }
        ?: base.nearestEmpty(pos.copy(page = if (home) pos.page.coerceIn(0, base.pageCount) else 0), size, span)
        ?: (if (home) base.firstFree(Container.Home, size, span) else null)
        ?: return null
    return Workspace(base.items + placed.copy(pos = at))
}

/**
 * [removal][this] without [dropped], items that can't go back (shortcuts that couldn't be
 * pinned again, #164). A removed folder keeps its other items, in order, with its id and
 * name; left with one, it turns back into that item as any folder does ([collapseFolders]).
 * Null if nothing would be left: the item itself is dropped, or every item of the folder.
 */
fun <K> Removal<K>.without(dropped: Set<K>, folders: FolderRules<K>): Removal<K>? {
    if (dropped.isEmpty()) return this
    val children = folders.childrenOf(placed.key)
    if (index != null || children == null) return takeIf { restoredKeys(folders).none { it in dropped } }
    val kept = children.filterNot { it in dropped }
    if (kept.isEmpty()) return null
    return if (kept.size == children.size) this else copy(placed = placed.copy(key = folders.withChildren(placed.key, kept)))
}
