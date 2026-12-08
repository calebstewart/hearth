package art.calebstew.launcher.data

import kotlin.math.abs

/** Where an item lives: a cell on a home page or a slot in the dock (y is always 0). */
enum class Container { Home, Dock }

/**
 * A position in the workspace. [page] is the home page index; the dock is shared by all
 * pages, so dock positions always use page 0.
 */
data class ItemPos(val container: Container, val x: Int, val y: Int = 0, val page: Int = 0)

data class PlacedItem<K>(val key: K, val pos: ItemPos) {
    /**
     * Whether this item occupies [cell]: its own position, or for a [Spanned] key on a home
     * page, any cell of the [Spanned.spanX] by [Spanned.spanY] block it anchors (top-left).
     * In the dock every item takes one slot.
     */
    fun covers(cell: ItemPos): Boolean {
        val span = key as? Spanned
        if (span == null || pos.container != Container.Home) return pos == cell
        if (cell.container != Container.Home || cell.page != pos.page) return false
        // Long arithmetic: stored positions can be anywhere in Int range.
        return cell.x.toLong() - pos.x in 0 until span.spanX && cell.y.toLong() - pos.y in 0 until span.spanY
    }

    /** Whether this item takes more than one cell. */
    val isMultiCell: Boolean
        get() = pos.container == Container.Home && (key as? Spanned)?.let { it.spanX > 1 || it.spanY > 1 } == true
}

/**
 * A key that can cover more than one cell on a home page: [spanX] columns by [spanY] rows,
 * with its position as the top-left cell. Keys that aren't [Spanned] take one cell.
 */
interface Spanned {
    val spanX: Int
    val spanY: Int
}

data class GridSize(val homeColumns: Int, val homeRows: Int, val dockSlots: Int) {
    fun contains(pos: ItemPos): Boolean = when (pos.container) {
        Container.Home -> pos.page >= 0 && pos.x in 0 until homeColumns && pos.y in 0 until homeRows
        Container.Dock -> pos.page == 0 && pos.x in 0 until dockSlots && pos.y == 0
    }

    /** Every position in [container] (on home page [page]), in reading order. */
    fun positions(container: Container, page: Int = 0): List<ItemPos> = when (container) {
        Container.Home -> (0 until homeRows).flatMap { y -> (0 until homeColumns).map { x -> ItemPos(container, x, y, page) } }
        Container.Dock -> (0 until dockSlots).map { ItemPos(container, it) }
    }
}

/**
 * Immutable layout of the home pages and dock: one item per position (an item may cover
 * several cells, see [Spanned]). Generic in the key so the placement rules can be
 * unit-tested without Android types.
 *
 * Home pages are numbered from 0. Operations here may leave a page empty;
 * [removeEmptyPages] tidies that up (the persisted layout always applies it).
 */
data class Workspace<K>(val items: List<PlacedItem<K>> = emptyList()) {

    /** The item occupying [pos], whether placed there or covering it ([PlacedItem.covers]). */
    fun at(pos: ItemPos): PlacedItem<K>? = items.firstOrNull { it.covers(pos) }

    fun inContainer(container: Container): List<PlacedItem<K>> = items.filter { it.pos.container == container }

    /** Number of home pages: always at least one, even when it is empty. */
    val pageCount: Int get() = (items.filter { it.pos.container == Container.Home }.maxOfOrNull { it.pos.page } ?: 0) + 1

    /**
     * Drop [key] at [to].
     *
     * @param from where the item was dragged from, or null if it is new (from the drawer or a
     *   suggestion).
     * @return the new layout, or null if there's nowhere to put it.
     *
     * Rules, simplified from Pixel:
     *  - empty target: the item moves (or is added) there. This includes a page past the
     *    last one, which is how a new page gets created;
     *  - occupied target, item came from another position: the two swap, unless the
     *    occupant covers several cells and can't fit in one: then the drop is refused;
     *  - occupied target, new item: it goes in the nearest empty position on the same page
     *    (or in the dock).
     */
    fun drop(key: K, from: ItemPos?, to: ItemPos, size: GridSize): Workspace<K>? {
        if (!size.contains(to)) return null
        if (from == to) return this
        val occupant = at(to)
        val source = from?.let(::at)?.takeIf { it.key == key }

        return when {
            occupant == null -> Workspace(items.filterNot { it === source } + PlacedItem(key, to))
            source != null && occupant.isMultiCell -> null
            source != null -> Workspace(
                items.map {
                    when {
                        it === source -> PlacedItem(key, to)
                        it === occupant -> PlacedItem(occupant.key, source.pos)
                        else -> it
                    }
                },
            )
            else -> nearestEmpty(to, size)?.let { Workspace(items + PlacedItem(key, it)) }
        }
    }

    /**
     * Add [key] to the first free position in [container] (reading order). For home, pages
     * are tried in order, and a new page is added after the last if they are all full.
     */
    fun add(key: K, container: Container, size: GridSize): Workspace<K>? {
        val candidates = when (container) {
            Container.Dock -> size.positions(Container.Dock).asSequence()
            Container.Home -> (0..pageCount).asSequence().flatMap { size.positions(Container.Home, it) }
        }
        return candidates.firstOrNull { at(it) == null }?.let { Workspace(items + PlacedItem(key, it)) }
    }

    fun remove(pos: ItemPos): Workspace<K> = Workspace(items.filterNot { it.pos == pos })

    fun removeAll(predicate: (K) -> Boolean): Workspace<K> = Workspace(items.filterNot { predicate(it.key) })

    /** The same layout with every key converted; items whose key converts to null are dropped. */
    fun <R> mapKeysNotNull(transform: (K) -> R?): Workspace<R> =
        Workspace(items.mapNotNull { item -> transform(item.key)?.let { PlacedItem(it, item.pos) } })

    /** Whether home page [page] has nothing on it. */
    fun isPageEmpty(page: Int): Boolean = items.none { it.pos.container == Container.Home && it.pos.page == page }

    /**
     * Remove empty home pages, moving later pages down to close the gaps. Page 0 always
     * stays, even when it is empty.
     */
    fun removeEmptyPages(): Workspace<K> {
        val used = usedPages()
        if (used.all { it == pageAfterRemovingEmpty(it) }) return this
        val renumber = used.associateWith(::pageAfterRemovingEmpty)
        return Workspace(
            items.map { item ->
                if (item.pos.container != Container.Home) item
                else item.copy(pos = item.pos.copy(page = renumber.getValue(item.pos.page)))
            },
        )
    }

    /** Where home page [page] ends up after [removeEmptyPages]. */
    fun pageAfterRemovingEmpty(page: Int): Int = if (page <= 0) 0 else 1 + usedPages().count { it in 1 until page }

    // Counts used pages rather than looping over page numbers: a stored layout can hold any
    // page index, and looping up to a huge one would hang on load.
    private fun usedPages(): Set<Int> =
        items.filter { it.pos.container == Container.Home }.mapTo(sortedSetOf()) { it.pos.page }

    /**
     * Adapt the layout to a new grid size. Items that still fit stay put. Items now out of
     * bounds move to the free position nearest their old spot on the same page, clamped
     * into the new grid, processed in page and reading order. Home items with no room left
     * on their page go to the first free cell on any page (a new page if need be); dock
     * items with no room are dropped.
     *
     * Only an item's top-left cell counts as in or out of bounds, and an item that moves is
     * placed by that cell alone. That's enough while the only multi-cell items are ones
     * this build can't read (kept where they are unless the grid shrinks past them).
     */
    fun fitTo(size: GridSize): Workspace<K> {
        val (inside, outside) = items.partition { size.contains(it.pos) }
        if (outside.isEmpty()) return this
        var ws = Workspace(inside)
        outside
            .sortedWith(compareBy({ it.pos.container }, { it.pos.page }, { it.pos.y }, { it.pos.x }))
            .forEach { item ->
                val pos = item.pos
                val clamped = pos.copy(
                    x = pos.x.coerceIn(0, maxX(pos.container, size)),
                    y = pos.y.coerceIn(0, maxY(pos.container, size)),
                    page = if (pos.container == Container.Home) pos.page.coerceAtLeast(0) else 0,
                )
                val placed = ws.nearestEmpty(clamped, size)?.let { Workspace(ws.items + PlacedItem(item.key, it)) }
                    ?: if (pos.container == Container.Home) ws.add(item.key, Container.Home, size) else null
                if (placed != null) ws = placed
            }
        return ws
    }

    private fun maxX(container: Container, size: GridSize) =
        if (container == Container.Home) size.homeColumns - 1 else size.dockSlots - 1

    private fun maxY(container: Container, size: GridSize) =
        if (container == Container.Home) size.homeRows - 1 else 0

    /**
     * Nearest free position to [target] within the same container, and for home the same
     * page (Manhattan distance).
     */
    fun nearestEmpty(target: ItemPos, size: GridSize): ItemPos? =
        size.positions(target.container, target.page)
            .filter { at(it) == null }
            .minWithOrNull(compareBy<ItemPos>({ abs(it.x - target.x) + abs(it.y - target.y) }, { it.y }, { it.x }))
}
