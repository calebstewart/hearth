package art.calebstew.launcher.data.glance

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** At a Glance's agenda (all-day events, tomorrow's first event) and battery chip (#128). */
class AgendaBatteryTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    /** An all-day instance as the provider stores it: midnight UTC to midnight UTC. */
    private fun allDay(title: String, first: LocalDate, days: Long = 1, declined: Boolean = false) = EventInstance(
        eventId = title.hashCode().toLong(),
        title = title,
        beginMillis = first.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        endMillis = first.plusDays(days).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        allDay = true,
        declined = declined,
    )

    private fun timed(title: String, begin: Long, cancelled: Boolean = false) =
        EventInstance(title.hashCode().toLong(), title, begin, begin + 60 * 60_000L, cancelled = cancelled)

    private val day = LocalDate.of(2026, 12, 14)

    @Test
    fun `today's all-day events, by their UTC dates, whatever the time zone`() {
        val instances = listOf(
            allDay("Holiday", day),
            allDay("Trip", day.minusDays(1), days = 3),
            allDay("Yesterday", day.minusDays(1)),
            allDay("Tomorrow", day.plusDays(1)),
            allDay("Declined", day, declined = true),
        )
        // Late evening in Los Angeles is already the next day in UTC: still the 14th's.
        listOf(at(2026, 12, 14, 0, 5), at(2026, 12, 14, 12), at(2026, 12, 14, 17, 59)).forEach { now ->
            val agenda = AgendaSelection.pick(instances, now, zone) as Agenda.AllDay
            assertEquals(listOf("Trip", "Holiday"), agenda.events.map { it.title })
        }
        assertNull(AgendaSelection.pick(listOf(allDay("Tomorrow", day.plusDays(1))), at(2026, 12, 14, 12), zone))
        // Ending where it starts: its first day.
        assertTrue(AgendaSelection.allDayCovers(allDay("Odd", day, days = 0), day))
        assertFalse(AgendaSelection.allDayCovers(allDay("Odd", day, days = 0), day.plusDays(1)))
    }

    @Test
    fun `in the evening, tomorrow's first timed event, else today's all-day ones`() {
        val instances = listOf(
            allDay("Holiday", day),
            allDay("Tomorrow's holiday", day.plusDays(1)),
            timed("Gym", at(2026, 12, 15, 7)),
            timed("Standup", at(2026, 12, 15, 9)),
            timed("Cancelled", at(2026, 12, 15, 6), cancelled = true),
            timed("Day after", at(2026, 12, 16, 5)),
        )
        assertEquals(Agenda.Tomorrow(instances[2]), AgendaSelection.pick(instances, at(2026, 12, 14, 18), zone))
        assertEquals(Agenda.Tomorrow(instances[2]), AgendaSelection.pick(instances, at(2026, 12, 14, 23, 59), zone))
        // Before the evening: today's all-day event.
        assertEquals(listOf("Holiday"), (AgendaSelection.pick(instances, at(2026, 12, 14, 17, 59), zone) as Agenda.AllDay).events.map { it.title })
        // Nothing timed tomorrow: still today's all-day event.
        assertEquals(listOf("Holiday"), (AgendaSelection.pick(instances.take(2), at(2026, 12, 14, 20), zone) as Agenda.AllDay).events.map { it.title })
    }

    @Test
    fun `the query window covers yesterday to the day after tomorrow, and the next-event window`() {
        val now = at(2026, 12, 14, 23)
        val window = AgendaSelection.window(now, zone)
        assertEquals(at(2026, 12, 13, 0), window.first)
        assertEquals(at(2026, 12, 17, 0), window.last)
        assertTrue(EventSelection.window(now).first >= window.first && EventSelection.window(now).last <= window.last)
    }

    @Test
    fun `the agenda only takes the headline when nothing else wants it`() {
        val later = EventSelection.When.At(0)
        assertEquals(Headline.Event, Headline.pick(later, hasTimer = false, hasNowPlaying = false, hasAgenda = true))
        assertEquals(Headline.NowPlaying, Headline.pick(null, hasTimer = false, hasNowPlaying = true, hasAgenda = true))
        assertEquals(Headline.Timer, Headline.pick(null, hasTimer = true, hasNowPlaying = false, hasAgenda = true))
        assertEquals(Headline.Agenda, Headline.pick(null, hasTimer = false, hasNowPlaying = false, hasAgenda = true))
        assertNull(Headline.pick(null, hasTimer = false, hasNowPlaying = false))
    }

    @Test
    fun `the battery shows while plugged in, or when low`() {
        assertEquals(BatteryShown.Charging(45, full = false), BatteryRule.pick(BatteryState(45, pluggedIn = true, full = false)))
        assertEquals(BatteryShown.Charging(100, full = true), BatteryRule.pick(BatteryState(100, pluggedIn = true, full = true)))
        assertEquals(BatteryShown.Low(15), BatteryRule.pick(BatteryState(15, pluggedIn = false, full = false)))
        assertNull(BatteryRule.pick(BatteryState(16, pluggedIn = false, full = false)))
        assertNull(BatteryRule.pick(null))
    }

    @Test
    fun `battery extras parse to a whole percentage`() {
        assertEquals(BatteryState(45, pluggedIn = true, full = false), BatteryRule.parse(45, 100, BatteryManager.BATTERY_PLUGGED_USB))
        assertEquals(BatteryState(50, pluggedIn = false, full = false), BatteryRule.parse(1, 2, 0))
        assertEquals(BatteryState(100, pluggedIn = true, full = true), BatteryRule.parse(100, 100, BatteryManager.BATTERY_PLUGGED_AC))
        assertEquals(BatteryState(70, pluggedIn = true, full = false), BatteryRule.parse(70, 100, BatteryManager.BATTERY_PLUGGED_WIRELESS))
        assertEquals(BatteryState(80, pluggedIn = true, full = false), BatteryRule.parse(80, 100, BatteryManager.BATTERY_PLUGGED_DOCK))
        // "Charged" only when plugged in: at 100 % on battery there's no chip.
        assertNull(BatteryRule.pick(BatteryRule.parse(100, 100, 0)))
        assertNull(BatteryRule.parse(-1, 100, 0))
        assertNull(BatteryRule.parse(50, 0, 0))
        assertEquals(100, BatteryRule.parse(150, 100, 0)!!.percent)
    }

    @Test
    fun `all-day events east of UTC, where the morning is still the previous UTC day`() {
        val auckland = ZoneId.of("Pacific/Auckland")
        // 9 AM on the 14th in Auckland is 8 PM on the 13th in UTC.
        val morning = LocalDateTime.of(2026, 12, 14, 9, 0).atZone(auckland).toInstant().toEpochMilli()
        val instances = listOf(allDay("Yesterday", day.minusDays(1)), allDay("Holiday", day))
        assertEquals(listOf("Holiday"), (AgendaSelection.pick(instances, morning, auckland) as Agenda.AllDay).events.map { it.title })
        val window = AgendaSelection.window(morning, auckland)
        assertTrue(instances.all { it.beginMillis in window })
    }
}
