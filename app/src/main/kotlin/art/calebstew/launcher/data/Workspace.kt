package art.calebstew.launcher.data

import kotlin.math.abs

/** Where an item lives: a cell on a home page or a slot in the dock (y is always 0). */
enum class Container { Home, Dock }

/**
 * A position in the workspace. [page] is the home page index; the dock is shared by all
 * pages, so dock positions always use page 0. For an item spanning several cells this is
 * its top-left cell.
 */
data class ItemPos(val container: Container, val x: Int, val y: Int = 0, val page: Int = 0)

/** How many cells an item covers, across ([x]) and down ([y]). Apps and shortcuts are 1×1. */
data class Span(val x: Int, val y: Int) {
    override fun toString() = "${x}×$y"

    companion object {
        val ONE = Span(1, 1)
    }
}

/**
 * A key that knows its own footprint: [spanX] columns by [spanY] rows. Used by entries this
 * build can't read (`WorkspaceItem.Unresolved`, `StoredItem.Opaque`), whose span comes from
 * the stored line; it is the default [PlacedItem.span] for such a key.
 */
interface Spanned {
    val spanX: Int
    val spanY: Int
}

/** The span a key brings with it: its own for a [Spanned] key, otherwise one cell. */
fun spanOf(key: Any?): Span =
    (key as? Spanned)?.let { Span(it.spanX.coerceAtLeast(1), it.spanY.coerceAtLeast(1)) } ?: Span.ONE

/**
 * An item at [pos] (its top-left cell) covering [span] cells of a home page. In the dock
 * every item takes one slot, whatever its span.
 */
data class PlacedItem<K>(val key: K, val pos: ItemPos, val span: Span = spanOf(key)) {
    /** Cells actually taken: [span] on a home page, one slot in the dock. */
    val footprint: Span get() = if (pos.container == Container.Home) span else Span.ONE

    /** Whether this item takes more than one cell. */
    val isMultiCell: Boolean get() = footprint != Span.ONE

    /** Whether this item's rectangle includes the cell [cell]. */
    fun covers(cell: ItemPos): Boolean = overlaps(cell, Span.ONE)

    /** Whether this item's rectangle overlaps the [span] rectangle at [at]. */
    fun overlaps(at: ItemPos, span: Span): Boolean {
        if (pos.container != at.container || pos.page != at.page) return false
        val own = footprint
        // Long arithmetic: stored positions can be anywhere in Int range.
        return pos.x.toLong() < at.x.toLong() + span.x && at.x.toLong() < pos.x.toLong() + own.x &&
            pos.y.toLong() < at.y.toLong() + span.y && at.y.toLong() < pos.y.toLong() + own.y
    }
}

data class GridSize(val homeColumns: Int, val homeRows: Int, val dockSlots: Int) {
    fun contains(pos: ItemPos): Boolean = contains(pos, Span.ONE)

    /**
     * Whether the [span] rectangle with its top-left at [pos] lies inside the grid. The dock
     * only takes single cells.
     */
    fun contains(pos: ItemPos, span: Span): Boolean = span.x >= 1 && span.y >= 1 && when (pos.container) {
        Container.Home -> pos.page >= 0 && pos.x >= 0 && pos.y >= 0 &&
            pos.x <= homeColumns - span.x && pos.y <= homeRows - span.y
        Container.Dock -> span == Span.ONE && pos.page == 0 && pos.x in 0 until dockSlots && pos.y == 0
    }

    /** Every position in [container] (on home page [page]), in reading order. */
    fun positions(container: Container, page: Int = 0): List<ItemPos> = when (container) {
        Container.Home -> (0 until homeRows).flatMap { y -> (0 until homeColumns).map { x -> ItemPos(container, x, y, page) } }
        Container.Dock -> (0 until dockSlots).map { ItemPos(container, it) }
    }

    /** The largest span no bigger than [span] that fits on a home page. */
    fun clamp(span: Span): Span = Span(span.x.coerceIn(1, homeColumns), span.y.coerceIn(1, homeRows))
}

/**
 * Immutable layout of the home pages and dock. Generic in the key so the placement rules
 * can be unit-tested without Android types.
 *
 * Items are rectangles: apps and shortcuts cover one cell, widgets several ([Span]). No two
 * items overlap, and every operation here keeps it that way. The dock only takes 1×1 items.
 *
 * Home pages are numbered from 0. Operations here may leave a page empty;
 * [removeEmptyPages] tidies that up (the persisted layout always applies it).
 */
data class Workspace<K>(val items: List<PlacedItem<K>> = emptyList()) {

    /** The item covering [pos], if any (for a widget, any of its cells). */
    fun at(pos: ItemPos): PlacedItem<K>? = items.firstOrNull { it.covers(pos) }

    fun inContainer(container: Container): List<PlacedItem<K>> = items.filter { it.pos.container == container }

    /** Number of home pages: always at least one, even when it is empty. */
    val pageCount: Int get() = (items.filter { it.pos.container == Container.Home }.maxOfOrNull { it.pos.page } ?: 0) + 1

    /**
     * Whether a [span] item fits with its top-left at [pos]: inside the grid, and not
     * overlapping any item other than [ignoring].
     */
    fun isFree(pos: ItemPos, span: Span, size: GridSize, ignoring: PlacedItem<K>? = null): Boolean =
        size.contains(pos, span) && items.none { it !== ignoring && it.overlaps(pos, span) }

    /**
     * Drop [key] with its top-left cell at [to].
     *
     * @param from where the item was dragged from (its top-left cell), or null if it is new
     *   (from the drawer, a suggestion or the widget picker).
     * @param span the item's size if it is new; a moved item keeps its own span.
     * @param reflow whether items in the way on a home page may move aside ([Workspace.reflow]).
     * @param mayDock whether an item may be in the dock (false for widgets): [key] isn't
     *   dropped there, and an item in the way isn't swapped into the dock slot [key] came from.
     * @return the new layout, or null if there's nowhere to put it.
     *
     * Rules (with [reflow], as on Pixel; without it, simplified):
     *  - free target area: the item moves (or is added) there. This includes a page past the
     *    last one, which is how a new page gets created. A moved item's own old area counts
     *    as free, so a widget can shift by one cell;
     *  - with [reflow], on a home page: the items in the way move to the nearest free areas
     *    on that page, if they all can ([Workspace.reflow]);
     *  - the area is taken by exactly one item of the same size at exactly that position,
     *    and the item came from somewhere else: the two swap. For apps and shortcuts this is
     *    the usual swap; two widgets of the same size swap too. Not if that would put the
     *    item in the way in the dock and it may not go there ([mayDock]: a 1×1 widget);
     *  - otherwise (an icon dropped on a widget, a widget dropped on icons, a new item on an
     *    occupied cell): the item goes to the nearest free area on the same page (or in the
     *    dock), or the drop is rejected if there is none.
     */
    fun drop(
        key: K,
        from: ItemPos?,
        to: ItemPos,
        size: GridSize,
        span: Span = Span.ONE,
        reflow: Boolean = false,
        mayDock: (K) -> Boolean = { true },
    ): Workspace<K>? {
        if (to.container == Container.Dock && !mayDock(key)) return null
        val source = from?.let { f -> items.firstOrNull { it.pos == f && it.key == key } }
        val itemSpan = source?.span ?: span
        if (!size.contains(to, itemSpan)) return null
        if (source != null && source.pos == to) return this
        val others = items.filterNot { it === source }
        val occupants = others.filter { it.overlaps(to, itemSpan) }

        fun placeAt(pos: ItemPos) = Workspace(others + PlacedItem(key, pos, itemSpan))

        val occupant = occupants.singleOrNull()
        if (reflow && occupants.isNotEmpty()) this.reflow(key, from, to, size, itemSpan)?.let { return it.layout }
        return when {
            occupants.isEmpty() -> placeAt(to)
            source != null && occupant != null && occupant.pos == to && occupant.span == itemSpan &&
                size.contains(source.pos, occupant.span) &&
                (source.pos.container != Container.Dock || mayDock(occupant.key)) -> Workspace(
                items.map {
                    when {
                        it === source -> PlacedItem(key, to, itemSpan)
                        it === occupant -> occupant.copy(pos = source.pos)
                        else -> it
                    }
                },
            )
            else -> nearestEmpty(to, size, itemSpan, ignoring = source)?.let(::placeAt)
        }
    }

    /**
     * Add [key] at the first free area for [span] in [container] (reading order of the
     * top-left cell). For home, pages are tried in order, and a new page is added after the
     * last if none has room. Null if [span] can't fit at all (bigger than a page, or not 1×1
     * for the dock).
     */
    fun add(key: K, container: Container, size: GridSize, span: Span = Span.ONE): Workspace<K>? =
        firstFree(container, size, span)?.let { Workspace(items + PlacedItem(key, it, span)) }

    /**
     * Add a new [span] item [key] to home as close as it can to [target] (its top-left), for
     * a widget dragged out of the picker and placed once it is bound and set up. The layout
     * may have changed meanwhile, so: at [target] if that area is free (pulled back inside
     * the grid if the grid shrank, and onto at most the page after the last); otherwise the
     * nearest free area on that page; otherwise the first free area from that page on (a new
     * page if need be). With [reflow], items in the way at [target] first move aside if they
     * all can ([Workspace.reflow], worked out again against the layout as it is now).
     * [span] is clamped to the grid. Null only if it can't fit at all.
     */
    fun addNear(key: K, target: ItemPos, size: GridSize, span: Span, reflow: Boolean = false): Workspace<K>? {
        if (size.homeColumns < 1 || size.homeRows < 1) return null
        val fit = size.clamp(span)
        val at = ItemPos(Container.Home, target.x, target.y, target.page.coerceIn(0, pageCount)).clampedInto(size, fit)
        if (reflow) this.reflow(key, null, at, size, fit)?.let { return it.layout }
        val pos = at.takeIf { isFree(it, fit, size) }
            ?: nearestEmpty(at, size, fit)
            ?: firstFree(Container.Home, size, fit, fromPage = at.page)
        return pos?.let { Workspace(items + PlacedItem(key, it, fit)) }
    }

    /**
     * Add [key] to home, on page [page] if it has room (its first free area, in reading
     * order), otherwise as [add] does: the first free area from the first page on, a new page
     * if none has room. For *Add to home screen*, which puts the app on the page last shown
     * (#128). A [page] that doesn't exist (yet) isn't preferred. Null only if [span] can't fit.
     */
    fun addOnPage(key: K, page: Int, size: GridSize, span: Span = Span.ONE): Workspace<K>? {
        val onPage = page.takeIf { it in 0 until pageCount }
            ?.let { p -> size.positions(Container.Home, p).firstOrNull { isFree(it, span, size) } }
        return onPage?.let { Workspace(items + PlacedItem(key, it, span)) } ?: add(key, Container.Home, size, span)
    }

    /**
     * Move the home item whose top-left is [from] to home page [page]: to its first free
     * area there (reading order), or with [page] one past the last, to the top-left of a new
     * page. For the *Move to page* accessibility actions (#128), instead of dragging it to the
     * edge. Null if there's no home item at [from], [page] is its own page or doesn't exist,
     * or the item doesn't fit there.
     */
    fun moveToPage(from: ItemPos, page: Int, size: GridSize): Workspace<K>? {
        if (from.container != Container.Home || page == from.page || page !in 0..pageCount) return null
        val item = items.firstOrNull { it.pos == from } ?: return null
        val span = item.span
        val to = size.positions(Container.Home, page).firstOrNull { isFree(it, span, size) } ?: return null
        return Workspace(items.map { if (it === item) it.copy(pos = to) else it })
    }

    /** Where [add] would put a [span] item, or null if it can't fit. */
    fun firstFree(container: Container, size: GridSize, span: Span = Span.ONE, fromPage: Int = 0): ItemPos? {
        val candidates = when (container) {
            Container.Dock -> size.positions(Container.Dock).asSequence()
            Container.Home -> (fromPage.coerceAtLeast(0)..maxOf(pageCount, fromPage)).asSequence()
                .flatMap { size.positions(Container.Home, it) }
        }
        return candidates.firstOrNull { isFree(it, span, size) }
    }

    /**
     * Move and/or resize the item whose top-left is [from] so it covers [span] at [to]
     * (resizing from the left or top edge moves the top-left). Null if there is no item at
     * [from], or the new area is outside the grid or overlaps another item.
     */
    fun resize(from: ItemPos, to: ItemPos, span: Span, size: GridSize): Workspace<K>? {
        val item = items.firstOrNull { it.pos == from } ?: return null
        if (to.container != from.container || to.page != from.page) return null
        if (!isFree(to, span, size, ignoring = item)) return null
        return Workspace(items.map { if (it === item) it.copy(pos = to, span = span) else it })
    }

    /** Remove the item whose top-left is [pos]. */
    fun remove(pos: ItemPos): Workspace<K> = Workspace(items.filterNot { it.pos == pos })

    fun removeAll(predicate: (K) -> Boolean): Workspace<K> = Workspace(items.filterNot { predicate(it.key) })

    /** The same layout with every key converted; items whose key converts to null are dropped. */
    fun <R> mapKeysNotNull(transform: (K) -> R?): Workspace<R> =
        Workspace(items.mapNotNull { item -> transform(item.key)?.let { PlacedItem(it, item.pos, item.span) } })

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
     * Adapt the layout to a new grid size. Items that still fit (inside the grid, not
     * overlapping an earlier item) stay put. The rest are placed again, in page and reading
     * order:
     *  - an item keeps its span if that still fits on a page, otherwise it shrinks to fit,
     *    though not below [minSpan] (a widget's smallest size; 1×1 for icons). A widget whose
     *    smallest size is still bigger than a page is squeezed to the whole page rather than
     *    lost;
     *  - it goes to the free area nearest its old spot on the same page (clamped into the
     *    new grid); failing that, a widget tries its smallest size there; failing that, the
     *    first page from its own onwards with room for the first size (a new page if need be);
     *  - a dock item goes to the free slot nearest its old one; if the dock is full, it moves
     *    to the first free home area (a new page if need be), after the home items.
     *
     * Nothing is dropped: entries that can't be read or resolved right now, and widgets whose
     * ids would be freed with them, must survive a smaller grid.
     */
    fun fitTo(size: GridSize, minSpan: (PlacedItem<K>) -> Span = { Span.ONE }): Workspace<K> {
        val kept = ArrayList<PlacedItem<K>>(items.size)
        val outside = ArrayList<PlacedItem<K>>()
        for (item in items) {
            val fits = size.contains(item.pos, item.footprint) && kept.none { it.overlaps(item.pos, item.footprint) }
            if (fits) kept += item else outside += item
        }
        if (outside.isEmpty()) return this
        var ws = Workspace<K>(kept)
        outside
            .sortedWith(compareBy({ it.pos.container }, { it.pos.page }, { it.pos.y }, { it.pos.x }))
            .forEach { item ->
                val pos = item.pos
                if (pos.container == Container.Dock) {
                    // One slot each in the dock; the item keeps its span for if it moves home.
                    val slot = ws.nearestEmpty(pos.copy(page = 0).clampedInto(size, Span.ONE), size)
                    // No slot left: the first home area with room, at its own size as far as
                    // the grid allows (a new page always has room for that).
                    val placed = slot?.let { item.copy(pos = it) }
                        ?: size.clamp(item.span).let { span ->
                            ws.firstFree(Container.Home, size, span)?.let { PlacedItem(item.key, it, span) }
                        }
                    if (placed != null) ws = Workspace(ws.items + placed)
                    return@forEach
                }
                val min = minSpan(item).let { Span(minOf(it.x, item.span.x), minOf(it.y, item.span.y)) }
                // As big as it was, as far as the grid allows, but not below its minimum…
                val shrunk = Span(maxOf(minOf(item.span.x, size.homeColumns), min.x), maxOf(minOf(item.span.y, size.homeRows), min.y))
                // …unless even the minimum is bigger than a page.
                val spans = listOf(size.clamp(shrunk), size.clamp(min)).distinct()
                val clamped = pos.copy(page = pos.page.coerceAtLeast(0))
                val placed = spans.firstNotNullOfOrNull { span ->
                    ws.nearestEmpty(clamped.clampedInto(size, span), size, span)?.let { PlacedItem(item.key, it, span) }
                } ?: spans.firstNotNullOfOrNull { span ->
                    ws.firstFree(Container.Home, size, span, fromPage = clamped.page)?.let { PlacedItem(item.key, it, span) }
                }
                // Always found: a new page has room for a span clamped to the grid.
                if (placed != null) ws = Workspace(ws.items + placed)
            }
        return ws
    }

    private fun ItemPos.clampedInto(size: GridSize, span: Span): ItemPos = when (container) {
        Container.Home -> copy(x = x.coerceIn(0, size.homeColumns - span.x), y = y.coerceIn(0, size.homeRows - span.y))
        Container.Dock -> copy(x = x.coerceIn(0, size.dockSlots - 1), y = 0)
    }

    /**
     * Nearest top-left position to [target] where a [span] item fits, within the same
     * container, and for home the same page (Manhattan distance between top-left cells).
     * [ignoring] is treated as already gone (the item being moved).
     */
    fun nearestEmpty(target: ItemPos, size: GridSize, span: Span = Span.ONE, ignoring: PlacedItem<K>? = null): ItemPos? =
        size.positions(target.container, target.page)
            .filter { isFree(it, span, size, ignoring) }
            .minWithOrNull(compareBy<ItemPos>({ abs(it.x - target.x) + abs(it.y - target.y) }, { it.y }, { it.x }))
}
