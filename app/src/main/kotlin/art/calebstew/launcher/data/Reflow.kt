package art.calebstew.launcher.data

import java.util.IdentityHashMap
import kotlin.math.abs

/*
 * Reflow, as on Pixel: an item dropped on a home page lands where it was dropped, and the
 * items it would cover move aside to the nearest free areas on that page.
 *
 * The solver is pure and bounded, so it can run while a drag hovers. Only the items the
 * dropped item covers move ("occupants"); everything else on the page stays put. Each
 * occupant keeps its own span and goes to an area of the page that is free once the dropped
 * item is in place (the dragged item's own old area counts as free, as do the occupants'
 * old areas outside the drop). Among the placements found, the one with the least total
 * movement wins (Manhattan distance between old and new top-left cells, summed).
 *
 * Any item may move, whatever it is (apps, shortcuts, folders, widgets, and entries this
 * build can't read, which keep their stored footprint). An occupant that doesn't lie wholly
 * inside the grid (left over from a bigger grid, or corrupted data) can't be moved, so there
 * is no reflow. Items overlapping each other (corrupted data) don't make it throw.
 */

/**
 * A reflow found by [reflow]: the new [layout], and where each moved item went ([moves]:
 * old top-left cell to new top-left cell). The dropped item itself isn't in [moves].
 */
data class Reflow<K>(val layout: Workspace<K>, val moves: Map<ItemPos, ItemPos>)

/** At most this many covered items are moved; a bigger drop isn't reflowed. */
internal const val MAX_REFLOW_ITEMS = 16

/** Grids bigger than this many cells aren't reflowed (the settings allow at most 5×6). */
internal const val MAX_REFLOW_CELLS = 400

/** Search steps (placements tried) before the best placement found so far is taken. */
internal const val MAX_REFLOW_STEPS = 20_000

/**
 * Drop [key] with its top-left cell at [to] on a home page, moving the items it would cover
 * aside (see the top of this file).
 *
 * @param from where the item was dragged from (its top-left cell), or null if it is new.
 *   Only an item at [from] with key [key] counts as the dragged item.
 * @param span the item's size if it is new; a moved item keeps its own span.
 * @return the reflow, or null if there is nothing to move (the area is free), the drop isn't
 *   on a home page or doesn't fit the grid, or the covered items can't all be moved aside.
 */
fun <K> Workspace<K>.reflow(key: K, from: ItemPos?, to: ItemPos, size: GridSize, span: Span = Span.ONE): Reflow<K>? {
    if (to.container != Container.Home) return null
    val cols = size.homeColumns
    val rows = size.homeRows
    if (cols < 1 || rows < 1 || cols.toLong() * rows > MAX_REFLOW_CELLS) return null
    val source = from?.let { f -> items.firstOrNull { it.pos == f && it.key == key } }
    val itemSpan = source?.span ?: span
    if (!size.contains(to, itemSpan)) return null
    val others = items.filterNot { it === source }
    val onPage = others.filter { it.pos.container == Container.Home && it.pos.page == to.page }
    val occupants = onPage.filter { it.overlaps(to, itemSpan) }
    if (occupants.isEmpty() || occupants.size > MAX_REFLOW_ITEMS) return null
    if (occupants.any { !size.contains(it.pos, it.footprint) }) return null

    // Cells taken by what stays: the items not covered, and the dropped item.
    val taken = BooleanArray(cols * rows)
    fun mark(x: Int, y: Int, w: Int, h: Int, value: Boolean) {
        // Clipped to the grid: an item partly outside it only takes the cells inside.
        for (cy in maxOf(y, 0) until minOf(y.toLong() + h, rows.toLong()).toInt()) {
            for (cx in maxOf(x, 0) until minOf(x.toLong() + w, cols.toLong()).toInt()) taken[cy * cols + cx] = value
        }
    }
    onPage.filter { o -> occupants.none { it === o } }.forEach { mark(it.pos.x, it.pos.y, it.footprint.x, it.footprint.y, true) }
    mark(to.x, to.y, itemSpan.x, itemSpan.y, true)

    fun free(x: Int, y: Int, w: Int, h: Int): Boolean {
        for (cy in y until y + h) for (cx in x until x + w) if (taken[cy * cols + cx]) return false
        return true
    }

    // Biggest first (hardest to place), then reading order, so the result is deterministic.
    val movers = occupants.sortedWith(
        compareByDescending<PlacedItem<K>> { it.footprint.x * it.footprint.y }.thenBy { it.pos.y }.thenBy { it.pos.x },
    )
    // Each mover's candidate top-left cells, nearest first. Free of what stays; the movers
    // are checked against each other during the search.
    val candidates = movers.map { m ->
        val w = m.footprint.x
        val h = m.footprint.y
        buildList {
            for (y in 0..rows - h) for (x in 0..cols - w) if (free(x, y, w, h)) add(Cand(x, y, abs(x - m.pos.x) + abs(y - m.pos.y)))
        }.sortedWith(compareBy<Cand>({ it.cost }, { it.y }, { it.x }))
    }
    if (candidates.any { it.isEmpty() }) return null
    // Lower bound on the cost of placing movers i.. : each at its nearest candidate.
    val bound = IntArray(movers.size + 1)
    for (i in movers.indices.reversed()) bound[i] = bound[i + 1] + candidates[i].first().cost

    val chosen = arrayOfNulls<Cand>(movers.size)
    var best: Array<Cand?>? = null
    var bestCost = Int.MAX_VALUE
    var steps = 0

    // Depth-first branch and bound, at most MAX_REFLOW_ITEMS deep.
    fun search(i: Int, cost: Int) {
        if (i == movers.size) {
            if (cost < bestCost) {
                bestCost = cost
                best = chosen.copyOf()
            }
            return
        }
        val m = movers[i]
        val w = m.footprint.x
        val h = m.footprint.y
        for (c in candidates[i]) {
            if (steps >= MAX_REFLOW_STEPS) return
            // Sorted by cost: nothing further on can beat the best.
            if (cost + c.cost + bound[i + 1] >= bestCost) return
            steps++
            if (!free(c.x, c.y, w, h)) continue
            mark(c.x, c.y, w, h, true)
            chosen[i] = c
            search(i + 1, cost + c.cost)
            mark(c.x, c.y, w, h, false)
        }
    }
    search(0, 0)
    val placed = best ?: return null

    // By identity: equal items (corrupted duplicates) are still separate movers.
    val moved = IdentityHashMap<PlacedItem<K>, ItemPos>()
    movers.forEachIndexed { i, m ->
        val c = placed[i] ?: return null
        moved[m] = m.pos.copy(x = c.x, y = c.y)
    }
    val layout = Workspace(others.map { o -> moved[o]?.let { o.copy(pos = it) } ?: o } + PlacedItem(key, to, itemSpan))
    return Reflow(layout, movers.associate { it.pos to moved.getValue(it) })
}

private data class Cand(val x: Int, val y: Int, val cost: Int)
