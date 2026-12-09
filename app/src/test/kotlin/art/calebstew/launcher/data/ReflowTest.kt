package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class ReflowTest {
    private val size = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 3)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)

    private fun Workspace<String>.posOf(key: String) = items.single { it.key == key }.pos

    private fun assertNoOverlaps(ws: Workspace<String>) {
        val items = ws.items
        items.forEachIndexed { i, a ->
            items.drop(i + 1).forEach { b -> assertFalse("$a overlaps $b", a.overlaps(b.pos, b.footprint)) }
        }
    }

    /** A full row of icons a..d at y, and the rest of the grid empty unless given. */
    private fun row(y: Int, vararg keys: String) = keys.mapIndexed { x, k -> PlacedItem(k, home(x, y)) }

    @Test
    fun `an icon dropped on another moves it to the nearest free cell`() {
        val ws = Workspace(row(0, "a", "b", "c", "d") + PlacedItem("n", home(3, 3)))
        val r = ws.reflow("n", home(3, 3), home(1, 0), size)!!
        assertEquals(home(1, 0), r.layout.posOf("n"))
        // b goes down one: the nearest free cell.
        assertEquals(home(1, 1), r.layout.posOf("b"))
        assertEquals(mapOf(home(1, 0) to home(1, 1)), r.moves)
        assertEquals(5, r.layout.items.size)
        assertNoOverlaps(r.layout)
    }

    @Test
    fun `the dragged item's old cell counts as free`() {
        // Every cell taken but a's; a dropped on b: b goes where a was.
        val ws = Workspace((0 until 4).flatMap { y -> (0 until 4).map { x -> PlacedItem("$x$y", home(x, y)) } })
        val r = ws.reflow("00", home(0, 0), home(2, 0), size)!!
        assertEquals(home(2, 0), r.layout.posOf("00"))
        assertEquals(home(0, 0), r.layout.posOf("20"))
        assertNoOverlaps(r.layout)
    }

    @Test
    fun `a widget dropped on icons moves them all, with the least total movement`() {
        val ws = Workspace(row(0, "a", "b", "c", "d") + row(1, "e", "f"))
        val r = ws.reflow("w", null, home(0, 0), size, Span(2, 2))!!
        assertEquals(home(0, 0), r.layout.posOf("w"))
        assertEquals(setOf(home(0, 0), home(1, 0), home(0, 1), home(1, 1)), r.moves.keys)
        // E.g. e and f down a row, b down two and a down three: 7 cells of movement in all.
        assertEquals(7, r.moves.entries.sumOf { (from, to) -> abs(from.x - to.x) + abs(from.y - to.y) })
        // Items not in the way stay.
        assertEquals(home(2, 0), r.layout.posOf("c"))
        assertNoOverlaps(r.layout)
    }

    @Test
    fun `a widget in the way moves as a whole`() {
        val ws = Workspace(listOf(PlacedItem("w", home(0, 0), Span(2, 2)), PlacedItem("a", home(3, 3))))
        val r = ws.reflow("a", home(3, 3), home(1, 1), size)!!
        assertEquals(home(1, 1), r.layout.posOf("a"))
        val w = r.layout.items.single { it.key == "w" }
        assertEquals(Span(2, 2), w.span)
        assertFalse(w.overlaps(home(1, 1), Span.ONE))
        assertEquals(1, r.moves.size)
        assertNoOverlaps(r.layout)
    }

    @Test
    fun `a moved widget may cover its own old area`() {
        val ws = Workspace(listOf(PlacedItem("w", home(0, 0), Span(4, 2))) + row(3, "a", "b", "c", "d"))
        // An icon dropped on the widget's top-left: the widget shifts down one row.
        val r = ws.reflow("n", null, home(0, 0), size)!!
        assertEquals(home(0, 1), r.layout.posOf("w"))
        assertNoOverlaps(r.layout)
    }

    @Test
    fun `no room for what is in the way means no reflow`() {
        val full = Workspace((0 until 4).flatMap { y -> (0 until 4).map { x -> PlacedItem("$x$y", home(x, y)) } })
        assertNull(full.reflow("n", null, home(1, 1), size))
        // A widget needs a whole free area of its size.
        val ws = Workspace(listOf(PlacedItem("w", home(0, 0), Span(3, 3))) + listOf(home(3, 0), home(0, 3), home(3, 3)).map { PlacedItem("$it", it) })
        assertNull(ws.reflow("n", null, home(0, 0), size))
    }

    @Test
    fun `nothing to reflow on a free area, in the dock, or outside the grid`() {
        val ws = Workspace(row(0, "a", "b") + PlacedItem("d", dock(0)))
        assertNull(ws.reflow("n", null, home(2, 2), size))
        assertNull(ws.reflow("n", null, dock(0), size))
        assertNull(ws.reflow("n", null, home(3, 0), size, Span(2, 1)))
        assertNull(ws.reflow("n", null, home(-1, 0), size))
        assertNull(ws.reflow("n", null, home(0, 0), GridSize(0, 0, 0)))
    }

    @Test
    fun `items on other pages and in the dock never move`() {
        val ws = Workspace(row(0, "a") + PlacedItem("p1", home(0, 1, page = 1)) + PlacedItem("d", dock(0)))
        val r = ws.reflow("d", dock(0), home(0, 0), size)!!
        assertEquals(home(0, 0), r.layout.posOf("d"))
        assertEquals(home(0, 1, page = 1), r.layout.posOf("p1"))
        assertEquals(home(1, 0), r.layout.posOf("a"))
    }

    @Test
    fun `an item in the way that doesn't fit the grid stops the reflow, without throwing`() {
        // Left over from a bigger grid: x = 5 on a 4-wide grid, covering the drop.
        val ws = Workspace(listOf(PlacedItem("w", home(2, 0), Span(4, 1))))
        assertNull(ws.reflow("n", null, home(3, 0), size))
        // A leftover elsewhere blocks only the cells it covers inside the grid.
        val ws2 = Workspace(listOf(PlacedItem("x", home(3, 3), Span(5, 5)), PlacedItem("a", home(0, 0))))
        val r = ws2.reflow("n", null, home(0, 0), size)!!
        assertEquals(home(1, 0), r.layout.posOf("a"))
    }

    @Test
    fun `overlapping items from corrupted data don't make it throw`() {
        val ws = Workspace(
            listOf(
                PlacedItem("a", home(0, 0)),
                PlacedItem("a2", home(0, 0)),
                PlacedItem("w", home(0, 0), Span(2, 2)),
                PlacedItem("b", home(2, 2), Span(2, 2)),
                PlacedItem("b2", home(3, 3)),
            ),
        )
        val r = ws.reflow("n", null, home(0, 0), size)
        assertNotNull(r)
        assertEquals(6, r!!.layout.items.size)
        // Everything moved is now clear of the dropped item and of each other.
        val moved = r.layout.items.filter { it.key in setOf("a", "a2", "w", "n") }
        moved.forEachIndexed { i, a -> moved.drop(i + 1).forEach { b -> assertFalse(a.overlaps(b.pos, b.footprint)) } }
    }

    @Test
    fun `drop with reflow moves items aside, and falls back to the old rules without a solution`() {
        val ws = Workspace(row(0, "a", "b", "c", "d"))
        // Without reflow: the nearest free cell. With: there, and b moves down.
        assertEquals(home(1, 1), ws.drop("n", null, home(1, 0), size)!!.posOf("n"))
        val out = ws.drop("n", null, home(1, 0), size, reflow = true)!!
        assertEquals(home(1, 0), out.posOf("n"))
        assertEquals(home(1, 1), out.posOf("b"))
        // No room on the page: the swap, as before.
        val full = Workspace((0 until 4).flatMap { y -> (0 until 4).map { x -> PlacedItem("$x$y", home(x, y)) } } + PlacedItem("d", dock(0)))
        val swapped = full.drop("d", dock(0), home(1, 1), size, reflow = true)!!
        assertEquals(home(1, 1), swapped.posOf("d"))
        assertEquals(dock(0), swapped.posOf("11"))
        // The dock keeps swapping.
        val withDock = Workspace(row(0, "a") + PlacedItem("d", dock(0)))
        assertEquals(home(0, 0), withDock.drop("a", home(0, 0), dock(0), size, reflow = true)!!.posOf("d"))
    }

    @Test
    fun `a new widget placed with reflow pushes icons aside at its target`() {
        val ws = Workspace(row(0, "a", "b"))
        val out = ws.addNear("w", home(0, 0), size, Span(2, 1), reflow = true)!!
        assertEquals(home(0, 0), out.posOf("w"))
        assertNoOverlaps(out)
        // Without reflow, the nearest free area, as before.
        assertEquals(home(0, 1), ws.addNear("w", home(0, 0), size, Span(2, 1))!!.posOf("w"))
    }

    @Test
    fun `dropItem reflows an item taken out of a folder`() {
        val rules = object : FolderRules<String> {
            override fun childrenOf(key: String) = if (key.startsWith("F:")) key.removePrefix("F:").split(",").filter { it.isNotEmpty() } else null
            override fun withChildren(folder: String, children: List<String>) = "F:" + children.joinToString(",")
            override fun newFolder(id: Long, children: List<String>) = "F:" + children.joinToString(",")
            override fun folderId(key: String) = if (key.startsWith("F:")) 1L else null
            override fun mayGoInFolder(key: String) = !key.startsWith("F:")
            override fun isSame(a: String, b: String) = a == b
        }
        val ws = Workspace(listOf(PlacedItem("F:x,y,z", home(3, 3)), PlacedItem("a", home(0, 0))))
        val origin = ItemOrigin.InFolder(home(3, 3), 1)
        val preview = ws.reflowFor("y", origin, home(0, 0), size, rules)!!
        assertEquals(mapOf(home(0, 0) to home(1, 0)), preview.moves)
        val out = ws.dropItem("y", origin, home(0, 0), size, rules, reflow = true)!!
        assertEquals(home(0, 0), out.posOf("y"))
        assertEquals(home(1, 0), out.posOf("a"))
        assertEquals("F:x,z", out.items.single { it.pos == home(3, 3) }.key)
    }

    @Test
    fun `random layouts never throw, keep every item and stay apart`() {
        val rnd = Random(74)
        repeat(2_000) {
            val grid = GridSize(rnd.nextInt(1, 6), rnd.nextInt(1, 7), 5)
            val items = (0 until rnd.nextInt(0, 30)).map { i ->
                // Mostly in the grid; some leftovers and overlaps.
                PlacedItem("k$i", home(rnd.nextInt(-1, grid.homeColumns + 1), rnd.nextInt(-1, grid.homeRows + 1)), Span(rnd.nextInt(1, 4), rnd.nextInt(1, 3)))
            }
            val ws = Workspace(items)
            val span = Span(rnd.nextInt(1, 4), rnd.nextInt(1, 4))
            val from = items.randomOrNull(rnd)?.takeIf { rnd.nextBoolean() }
            val to = home(rnd.nextInt(-1, grid.homeColumns + 1), rnd.nextInt(-1, grid.homeRows + 1))
            val key = from?.key ?: "new"
            val r = ws.reflow(key, from?.pos, to, grid, span) ?: return@repeat
            val placedSpan = from?.span ?: span
            assertEquals(items.size + (if (from == null) 1 else 0), r.layout.items.size)
            assertEquals(to, r.layout.items.last().pos)
            // Moved items are inside the grid, clear of the dropped item and of what stayed.
            val others = items.filterNot { from != null && it.pos == from.pos && it.key == from.key }
            val after = others.zip(r.layout.items.dropLast(1)).filter { (old, new) -> old.pos != new.pos }.map { it.second }
            // Items sharing a cell (corrupted data) share one entry in moves.
            assertTrue(r.moves.size <= after.size)
            after.forEach { m ->
                assertTrue(grid.contains(m.pos, m.footprint))
                assertFalse(m.overlaps(to, placedSpan))
                r.layout.items.filter { it !== m && it.pos.page == m.pos.page }.forEach { o -> assertFalse("$m overlaps $o", m.overlaps(o.pos, o.footprint)) }
            }
        }
    }

    @Test
    fun `a big drop on a crowded page is quick`() {
        val big = GridSize(5, 6, 5)
        val ws = Workspace((0 until 6).flatMap { y -> (0 until 5).map { x -> PlacedItem("$x$y", home(x, y)) } }.filterNot { it.pos.y >= 4 })
        val start = System.nanoTime()
        repeat(100) { ws.reflow("w", null, home(0, 0), big, Span(5, 2)) }
        val ms = (System.nanoTime() - start) / 1_000_000 / 100.0
        assertNotNull(ws.reflow("w", null, home(0, 0), big, Span(5, 2)))
        assertTrue("took $ms ms per reflow", ms < 20)
    }

    @Test
    fun `the reflow found moves items the least, by brute force on small grids`() {
        val rnd = Random(7)
        var checked = 0
        repeat(400) {
            val grid = GridSize(rnd.nextInt(2, 5), rnd.nextInt(2, 5), 1)
            var ws = Workspace<String>()
            repeat(rnd.nextInt(1, 10)) { i ->
                val span = Span(rnd.nextInt(1, 3), rnd.nextInt(1, 3))
                val at = home(rnd.nextInt(grid.homeColumns), rnd.nextInt(grid.homeRows))
                if (ws.isFree(at, span, grid)) ws = Workspace(ws.items + PlacedItem("k$i", at, span))
            }
            val span = Span(rnd.nextInt(1, 3), rnd.nextInt(1, 3))
            val to = home(rnd.nextInt(grid.homeColumns), rnd.nextInt(grid.homeRows))
            if (!grid.contains(to, span)) return@repeat
            val occupants = ws.items.filter { it.overlaps(to, span) }
            if (occupants.isEmpty() || occupants.size > 4) return@repeat
            val fixed = ws.items.filterNot { it in occupants }
            // Every assignment of the occupants to areas clear of the drop and of what stays.
            fun best(i: Int, placed: List<PlacedItem<String>>): Int? {
                if (i == occupants.size) return 0
                val m = occupants[i]
                return grid.positions(Container.Home).mapNotNull { p ->
                    val moved = PlacedItem(m.key, p, m.span)
                    val clear = grid.contains(p, m.span) && !moved.overlaps(to, span) &&
                        (fixed + placed).none { it.overlaps(p, m.span) }
                    if (!clear) null else best(i + 1, placed + moved)?.let { it + abs(p.x - m.pos.x) + abs(p.y - m.pos.y) }
                }.minOrNull()
            }
            val expected = best(0, emptyList())
            val r = ws.reflow("n", null, to, grid, span)
            if (expected == null) {
                assertNull(r)
            } else {
                assertNotNull(r)
                assertEquals(expected, r!!.moves.entries.sumOf { (a, b) -> abs(a.x - b.x) + abs(a.y - b.y) })
                checked++
            }
        }
        assertTrue("only $checked cases checked", checked > 50)
    }
}
