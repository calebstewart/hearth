package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which widget ids may be freed, and the bookkeeping of adds in progress (#38). */
class WidgetIdsTest {
    private val now = 1_000_000_000_000L
    private val hour = 60L * 60 * 1000

    // The start-up sweep

    @Test
    fun `the sweep frees only ids nothing refers to`() {
        val sweep = WidgetIds.sweep(held = listOf(1, 2, 3, 4), referenced = setOf(1, 3), inFlight = emptyMap(), now = now)
        assertEquals(setOf(2, 4), sweep.free)
        assertTrue(sweep.forget.isEmpty())
    }

    @Test
    fun `an add in progress keeps its id, even in a new process`() {
        val sweep = WidgetIds.sweep(held = listOf(1, 2), referenced = setOf(1), inFlight = mapOf(2 to now - hour), now = now)
        assertTrue(sweep.free.isEmpty())
        assertTrue(sweep.forget.isEmpty())
    }

    @Test
    fun `an add abandoned long ago is freed and forgotten`() {
        val started = now - InFlightWidgets.MAX_AGE_MS - 1
        val sweep = WidgetIds.sweep(held = listOf(1, 2), referenced = setOf(1), inFlight = mapOf(2 to started), now = now)
        assertEquals(setOf(2), sweep.free)
        assertEquals(setOf(2), sweep.forget)
    }

    @Test
    fun `an old record of an id the layout holds is forgotten, not freed`() {
        // Placed, then the process died before the record was cleared.
        val started = now - InFlightWidgets.MAX_AGE_MS - 1
        val sweep = WidgetIds.sweep(held = listOf(1), referenced = setOf(1), inFlight = mapOf(1 to started), now = now)
        assertTrue(sweep.free.isEmpty())
        assertEquals(setOf(1), sweep.forget)
    }

    @Test
    fun `records of ids the host no longer holds are forgotten`() {
        val sweep = WidgetIds.sweep(held = listOf(1), referenced = setOf(1), inFlight = mapOf(7 to now), now = now)
        assertTrue(sweep.free.isEmpty())
        assertEquals(setOf(7), sweep.forget)
    }

    @Test
    fun `a record dated far in the future counts as abandoned`() {
        assertFalse(InFlightWidgets.isExpired(now + hour, now))
        assertTrue(InFlightWidgets.isExpired(now + InFlightWidgets.MAX_AGE_MS + 1, now))
    }

    // Freeing as the layout changes

    @Test
    fun `ids that leave the layout are freed, unless an add of them is in progress`() {
        assertEquals(setOf(2), WidgetIds.freedByChange(before = setOf(1, 2, 3), after = setOf(1, 3, 4), inFlight = emptySet()))
        assertTrue(WidgetIds.freedByChange(before = setOf(1, 2), after = setOf(1), inFlight = setOf(2)).isEmpty())
        assertTrue(WidgetIds.freedByChange(before = setOf(1), after = setOf(1, 2), inFlight = emptySet()).isEmpty())
    }

    // The stored record

    @Test
    fun `in-flight records round-trip and skip garbage`() {
        val record = mapOf(3 to now, 12 to now - hour)
        assertEquals(record, InFlightWidgets.decode(InFlightWidgets.encode(record)))
        assertEquals(mapOf(5 to 9L), InFlightWidgets.decode("5:9\nnonsense\n0:1\n-2:3\n6:\n:7\n"))
        assertTrue(InFlightWidgets.decode(null).isEmpty())
        assertTrue(InFlightWidgets.decode("").isEmpty())
    }

    // The picker's add, saved with the activity

    @Test
    fun `a saved add is read back only if it is valid`() {
        assertEquals(SavedWidgetAdd(4, "p/.W", 0, Span(2, 1)), SavedWidgetAdd.of(4, "p/.W", 0, 2, 1))
        assertNull(SavedWidgetAdd.of(0, "p/.W", 0, 2, 1)) // none saved: Bundle.getInt gives 0
        assertNull(SavedWidgetAdd.of(4, null, 0, 2, 1))
        assertNull(SavedWidgetAdd.of(4, "nonsense", 0, 2, 1))
        assertNull(SavedWidgetAdd.of(4, "p/.W", -1, 2, 1))
        assertNull(SavedWidgetAdd.of(4, "p/.W", 0, 0, 1))
    }

    @Test
    fun `a recreated activity carries on with its add, from memory or from its saved state`() {
        // Configuration change: the process kept it.
        assertEquals(PendingOnCreate(keep = 1, abandon = null), pendingOnCreate(inMemory = 1, saved = 1, recreated = true))
        // The process was killed: only the saved state has it.
        assertEquals(PendingOnCreate(keep = 1, abandon = null), pendingOnCreate(inMemory = null, saved = 1, recreated = true))
        assertEquals(PendingOnCreate<Int>(keep = null, abandon = null), pendingOnCreate<Int>(inMemory = null, saved = null, recreated = true))
    }

    @Test
    fun `a fresh activity abandons an add its predecessor started`() {
        assertEquals(PendingOnCreate(keep = null, abandon = 1), pendingOnCreate(inMemory = 1, saved = null, recreated = false))
        assertEquals(PendingOnCreate<Int>(keep = null, abandon = null), pendingOnCreate<Int>(inMemory = null, saved = null, recreated = false))
    }
}
