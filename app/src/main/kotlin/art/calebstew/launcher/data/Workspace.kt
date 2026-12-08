package art.calebstew.launcher.data

import kotlin.math.abs

/** Where an item lives: a cell in the home grid or a slot in the dock (y is always 0). */
enum class Container { Home, Dock }

data class ItemPos(val container: Container, val x: Int, val y: Int = 0)

data class PlacedItem<K>(val key: K, val pos: ItemPos)

data class GridSize(val homeColumns: Int, val homeRows: Int, val dockSlots: Int) {
    fun contains(pos: ItemPos): Boolean = when (pos.container) {
        Container.Home -> pos.x in 0 until homeColumns && pos.y in 0 until homeRows
        Container.Dock -> pos.x in 0 until dockSlots && pos.y == 0
    }

    fun positions(container: Container): List<ItemPos> = when (container) {
        Container.Home -> (0 until homeRows).flatMap { y -> (0 until homeColumns).map { x -> ItemPos(container, x, y) } }
        Container.Dock -> (0 until dockSlots).map { ItemPos(container, it) }
    }
}

/**
 * Immutable layout of the home grid and dock: one item per position. Generic in the key
 * so the placement rules can be unit-tested without Android types.
 */
data class Workspace<K>(val items: List<PlacedItem<K>> = emptyList()) {

    fun at(pos: ItemPos): PlacedItem<K>? = items.firstOrNull { it.pos == pos }

    fun inContainer(container: Container): List<PlacedItem<K>> = items.filter { it.pos.container == container }

    /**
     * Drop [key] at [to].
     *
     * @param from where the item was dragged from, or null if it is new (from the drawer or a
     *   suggestion).
     * @return the new layout, or null if there's nowhere to put it.
     *
     * Rules, simplified from Pixel:
     *  - empty target: the item moves (or is added) there;
     *  - occupied target, item came from another position: the two swap;
     *  - occupied target, new item: it goes in the nearest empty position in that container.
     */
    fun drop(key: K, from: ItemPos?, to: ItemPos, size: GridSize): Workspace<K>? {
        if (!size.contains(to)) return null
        if (from == to) return this
        val occupant = at(to)
        val source = from?.let(::at)?.takeIf { it.key == key }

        return when {
            occupant == null -> Workspace(items.filterNot { it === source } + PlacedItem(key, to))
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

    /** Add [key] to the first free position in [container] (reading order). */
    fun add(key: K, container: Container, size: GridSize): Workspace<K>? =
        size.positions(container).firstOrNull { at(it) == null }?.let { Workspace(items + PlacedItem(key, it)) }

    fun remove(pos: ItemPos): Workspace<K> = Workspace(items.filterNot { it.pos == pos })

    fun removeAll(predicate: (K) -> Boolean): Workspace<K> = Workspace(items.filterNot { predicate(it.key) })

    /**
     * Adapt the layout to a new grid size. Items that still fit stay put. Items now out of
     * bounds move to the free position nearest their old spot, clamped into the new grid,
     * processed in reading order. Items with no room left are dropped.
     */
    fun fitTo(size: GridSize): Workspace<K> {
        val (inside, outside) = items.partition { size.contains(it.pos) }
        if (outside.isEmpty()) return this
        var ws = Workspace(inside)
        outside
            .sortedWith(compareBy({ it.pos.container }, { it.pos.y }, { it.pos.x }))
            .forEach { item ->
                val clamped = item.pos.copy(
                    x = item.pos.x.coerceAtMost(maxX(item.pos.container, size)),
                    y = item.pos.y.coerceAtMost(maxY(item.pos.container, size)),
                )
                ws.nearestEmpty(clamped, size)?.let { ws = Workspace(ws.items + PlacedItem(item.key, it)) }
            }
        return ws
    }

    private fun maxX(container: Container, size: GridSize) =
        if (container == Container.Home) size.homeColumns - 1 else size.dockSlots - 1

    private fun maxY(container: Container, size: GridSize) =
        if (container == Container.Home) size.homeRows - 1 else 0

    /** Nearest free position to [target] within the same container (Manhattan distance). */
    fun nearestEmpty(target: ItemPos, size: GridSize): ItemPos? =
        size.positions(target.container)
            .filter { at(it) == null }
            .minWithOrNull(compareBy<ItemPos>({ abs(it.x - target.x) + abs(it.y - target.y) }, { it.y }, { it.x }))
}
