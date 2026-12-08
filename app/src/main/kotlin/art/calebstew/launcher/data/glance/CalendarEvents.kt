package art.calebstew.launcher.data.glance

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import art.calebstew.launcher.R

private const val TAG = "CalendarEvents"

/** One occurrence of a calendar event (a row of CalendarContract.Instances). */
data class EventInstance(
    val eventId: Long,
    val title: String,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean = false,
    val declined: Boolean = false,
    val cancelled: Boolean = false,
)

/** Which event At a Glance shows, and how its time is described. Pure, for testing. */
object EventSelection {
    /** Show events starting within this long. */
    const val LOOKAHEAD_MS = 3 * 60 * 60_000L

    /** Keep showing an event for this long after it starts ("now"), then move on. */
    const val GRACE_MS = 10 * 60_000L

    /** Under this long to go, the time reads "in N min" rather than a clock time. */
    const val COUNTDOWN_MS = 60 * 60_000L

    /** The query window covering every instance [pick] could choose. */
    fun window(nowMillis: Long): LongRange = (nowMillis - GRACE_MS)..(nowMillis + LOOKAHEAD_MS)

    /**
     * The next timed event that starts within [LOOKAHEAD_MS], or started less than [GRACE_MS]
     * ago and hasn't ended. All-day, declined and cancelled events are skipped: Pixel doesn't
     * surface all-day events here either, and they would otherwise hide the next meeting.
     */
    fun pick(instances: List<EventInstance>, nowMillis: Long): EventInstance? =
        instances
            .asSequence()
            .filter { !it.allDay && !it.declined && !it.cancelled }
            .filter { it.endMillis > nowMillis && it.beginMillis in window(nowMillis) }
            .minWithOrNull(compareBy({ it.beginMillis }, { it.endMillis }, { it.title }))

    sealed interface When {
        data object Now : When
        data class InMinutes(val minutes: Int) : When
        data class At(val beginMillis: Long) : When
    }

    fun describe(event: EventInstance, nowMillis: Long): When {
        val until = event.beginMillis - nowMillis
        return when {
            until <= 0 -> When.Now
            until < COUNTDOWN_MS -> When.InMinutes(((until + 59_999) / 60_000).toInt()) // round up
            else -> When.At(event.beginMillis)
        }
    }

    /** Millis to the next whole minute: re-check then, which keeps "in N min" and the event choice current. */
    fun nextUpdateDelay(nowMillis: Long): Long = 60_000L - nowMillis % 60_000L
}

/**
 * The event line ("Standup in 5 min") is one translatable format string, so a translation can
 * put the time before the title. The title is laid out on its own, though, so that it alone
 * gives way (ellipsis) when the line is too long. To find where it goes, the string is formatted
 * with [TITLE_MARKER] in place of the title and then split around it.
 */
object EventLineText {
    /** Stands in for the title when formatting: a private-use character no translation contains. */
    const val TITLE_MARKER = "\uE000"

    /** The text before and after the title. */
    data class Parts(val before: String, val after: String)

    /**
     * Splits [formatted] (formatted with [TITLE_MARKER] as the title) around the title. Null if
     * the marker is missing, i.e. a translation dropped the title. Should a translation repeat
     * it, the later copies are filled in with [title] as plain text.
     */
    fun split(formatted: String, title: String): Parts? {
        val at = formatted.indexOf(TITLE_MARKER)
        if (at < 0) return null
        return Parts(
            before = formatted.substring(0, at),
            after = formatted.substring(at + TITLE_MARKER.length).replace(TITLE_MARKER, title),
        )
    }
}

/** Reads upcoming events from the system calendar provider (needs READ_CALENDAR). */
class CalendarEvents(context: Context) {
    private val appContext = context.applicationContext

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** The event to show now, or null if there's none or calendar access isn't granted. */
    fun next(nowMillis: Long = System.currentTimeMillis()): EventInstance? {
        if (!hasPermission()) return null
        return runCatching { EventSelection.pick(query(EventSelection.window(nowMillis)), nowMillis) }
            .onFailure { Log.w(TAG, "calendar query failed", it) }
            .getOrNull()
    }

    private fun query(window: LongRange): List<EventInstance> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .also { ContentUris.appendId(it, window.first) }
            .also { ContentUris.appendId(it, window.last) }
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.STATUS,
        )
        val noTitle = appContext.getString(R.string.event_no_title)
        val out = ArrayList<EventInstance>()
        appContext.contentResolver.query(
            uri,
            projection,
            "${CalendarContract.Instances.VISIBLE} = 1",
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                out += EventInstance(
                    eventId = c.getLong(0),
                    title = c.getString(1)?.takeIf { it.isNotBlank() } ?: noTitle,
                    beginMillis = c.getLong(2),
                    endMillis = c.getLong(3),
                    allDay = c.getInt(4) != 0,
                    declined = c.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                    cancelled = !c.isNull(6) && c.getInt(6) == CalendarContract.Events.STATUS_CANCELED,
                )
            }
        }
        return out
    }
}

/** Calendar intents for At a Glance taps. Both quietly do nothing without a calendar app. */
object CalendarIntents {
    /** The calendar app, at today (the date was tapped). */
    fun openCalendar(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
            .also { ContentUris.appendId(it, nowMillis) }
            .build()
        val atToday = Intent(Intent.ACTION_VIEW, uri)
        val anyCalendar = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
        if (!start(context, atToday)) start(context, anyCalendar)
    }

    fun openEvent(context: Context, event: EventInstance) {
        val intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.eventId))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.beginMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endMillis)
        if (!start(context, intent)) openCalendar(context, event.beginMillis)
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.i(TAG, "no activity for $intent: ${e.message}")
        false
    }
}
