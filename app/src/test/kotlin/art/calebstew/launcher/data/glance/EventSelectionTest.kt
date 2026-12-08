package art.calebstew.launcher.data.glance

import art.calebstew.launcher.data.glance.EventSelection.When
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventSelectionTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min

    private fun event(id: Long, beginIn: Long, length: Long = hour, allDay: Boolean = false, declined: Boolean = false, cancelled: Boolean = false) =
        EventInstance(id, "Event $id", now + beginIn, now + beginIn + length, allDay, declined, cancelled)

    @Test
    fun `picks the soonest upcoming event`() {
        val events = listOf(event(1, 2 * hour), event(2, 30 * min), event(3, 90 * min))
        assertEquals(2L, EventSelection.pick(events, now)?.eventId)
    }

    @Test
    fun `ignores events beyond the lookahead`() {
        assertNull(EventSelection.pick(listOf(event(1, EventSelection.LOOKAHEAD_MS + 1)), now))
        assertEquals(1L, EventSelection.pick(listOf(event(1, EventSelection.LOOKAHEAD_MS)), now)?.eventId)
    }

    @Test
    fun `keeps a just-started event, then moves on`() {
        val started = event(1, -5 * min)
        val next = event(2, 20 * min)
        assertEquals(1L, EventSelection.pick(listOf(started, next), now)?.eventId)

        val startedLongAgo = event(3, -EventSelection.GRACE_MS - 1, length = 2 * hour)
        assertEquals(2L, EventSelection.pick(listOf(startedLongAgo, next), now)?.eventId)
        assertNull(EventSelection.pick(listOf(startedLongAgo), now))
    }

    @Test
    fun `skips ended, all-day, declined and cancelled events`() {
        val events = listOf(
            event(1, -5 * min, length = 4 * min), // already over
            event(2, 10 * min, allDay = true),
            event(3, 15 * min, declined = true),
            event(4, 20 * min, cancelled = true),
            event(5, 40 * min),
        )
        assertEquals(5L, EventSelection.pick(events, now)?.eventId)
        assertNull(EventSelection.pick(events.dropLast(1), now))
    }

    @Test
    fun `same start prefers the shorter event`() {
        val events = listOf(event(1, 30 * min, length = 2 * hour), event(2, 30 * min, length = 30 * min))
        assertEquals(2L, EventSelection.pick(events, now)?.eventId)
    }

    @Test
    fun `describes the start time`() {
        assertEquals(When.Now, EventSelection.describe(event(1, 0), now))
        assertEquals(When.Now, EventSelection.describe(event(1, -3 * min), now))
        assertEquals(When.InMinutes(1), EventSelection.describe(event(1, 1_000), now))
        assertEquals(When.InMinutes(15), EventSelection.describe(event(1, 14 * min + 30_000), now))
        assertEquals(When.InMinutes(59), EventSelection.describe(event(1, 59 * min), now))
        assertEquals(When.At(now + hour), EventSelection.describe(event(1, hour), now))
    }

    @Test
    fun `window covers the grace period and the lookahead`() {
        val w = EventSelection.window(now)
        assertEquals(now - EventSelection.GRACE_MS, w.first)
        assertEquals(now + EventSelection.LOOKAHEAD_MS, w.last)
    }

    @Test
    fun `next update is on the next minute`() {
        assertEquals(60_000L, EventSelection.nextUpdateDelay(now))
        assertEquals(1_000L, EventSelection.nextUpdateDelay(now + 59_000))
    }
}
