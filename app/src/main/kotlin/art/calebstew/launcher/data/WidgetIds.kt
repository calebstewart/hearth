package art.calebstew.launcher.data

/**
 * Which widget ids may be freed, kept free of Android types so the rules can be unit-tested.
 *
 * An id must never be freed while anything still refers to it: an entry of the layout
 * (resolved, unresolved, unreadable or unplaced, see `LauncherPrefs.referencedWidgetIds`) or
 * an add in progress ("in flight": allocated, waiting for the bind permission dialog or the
 * widget's configuration activity). In-flight ids are recorded with the time the add started
 * ([InFlightWidgets]), so the record outlives the process and an add left unfinished for
 * longer than [InFlightWidgets.MAX_AGE_MS] counts as abandoned.
 */
object WidgetIds {
    /** What the start-up sweep does: ids to free, and in-flight records to forget. */
    data class Sweep(val free: Set<Int>, val forget: Set<Int>)

    /**
     * The orphan sweep: of the ids the host [held], free those nothing refers to. In-flight
     * adds protect their id unless abandoned ([InFlightWidgets.isExpired]); records of
     * abandoned adds, and of ids the host no longer holds (freed already), are forgotten.
     */
    fun sweep(held: Collection<Int>, referenced: Set<Int>, inFlight: Map<Int, Long>, now: Long): Sweep {
        val live = inFlight.filter { (id, started) -> id in held && !InFlightWidgets.isExpired(started, now) }.keys
        return Sweep(
            free = held.filterTo(HashSet()) { it !in referenced && it !in live },
            forget = inFlight.keys - live,
        )
    }

    /**
     * Ids to free after the layout changed from referring to [before] to [after]: those it
     * no longer refers to, except any still in flight (an add that hasn't been placed yet
     * isn't the layout's to free).
     */
    fun freedByChange(before: Set<Int>, after: Set<Int>, inFlight: Set<Int>): Set<Int> = before - after - inFlight
}

/**
 * The record of widget adds in progress: id → when it started (ms since the epoch), stored
 * as text (`id:millis` per line). Tolerates garbage: a line it can't read is skipped.
 */
object InFlightWidgets {
    /** An add unfinished for this long is abandoned: no bind dialog or setup screen stays open for a day. */
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** Abandoned: started more than [MAX_AGE_MS] ago (or as far in the future: the clock was changed). */
    fun isExpired(started: Long, now: Long): Boolean = now - started > MAX_AGE_MS || started - now > MAX_AGE_MS

    fun encode(inFlight: Map<Int, Long>): String = inFlight.entries.joinToString("\n") { (id, started) -> "$id:$started" }

    fun decode(text: String?): Map<Int, Long> = text.orEmpty().lineSequence().mapNotNull { line ->
        val id = line.substringBefore(':').toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val started = line.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
        id to started
    }.toMap()
}

/**
 * A widget being added from the picker, as saved with the activity's state so the add can
 * finish after the process was killed while the bind dialog or the widget's setup screen
 * showed (as Launcher3 does): the id, its provider (a flattened `ComponentName`) and
 * profile (as a serial number), the span it is placed at, and the home cell it was dragged
 * to ([target], its top-left; null when it was tapped, which places it in the first free
 * area).
 */
data class SavedWidgetAdd(val appWidgetId: Int, val provider: String, val userSerial: Long, val span: Span, val target: ItemPos? = null) {
    companion object {
        /**
         * Read back from saved values; null if they don't make a valid add (or there was
         * none). A target with a negative page or cell (none saved) is no target.
         */
        fun of(
            appWidgetId: Int,
            provider: String?,
            userSerial: Long,
            spanX: Int,
            spanY: Int,
            targetPage: Int = -1,
            targetX: Int = -1,
            targetY: Int = -1,
        ): SavedWidgetAdd? {
            if (appWidgetId <= 0 || provider == null || '/' !in provider || userSerial < 0 || spanX < 1 || spanY < 1) return null
            val target = ItemPos(Container.Home, targetX, targetY, targetPage)
                .takeIf { targetPage >= 0 && targetX >= 0 && targetY >= 0 }
            return SavedWidgetAdd(appWidgetId, provider, userSerial, Span(spanX, spanY), target)
        }
    }
}

/**
 * Which picker add to carry on with when the home activity is created, given the one this
 * process remembers ([inMemory]) and the one saved with the activity's state ([saved]).
 *
 * The add's result (bind dialog, setup screen) only ever reaches the activity that started
 * it, or that activity recreated with its saved state:
 *  - recreated ([recreated]): continue the add, from memory if the process survived (a
 *    configuration change), otherwise from the saved state (the process was killed);
 *  - created afresh: the activity that started the add is gone and its result will never
 *    arrive, so an add still in memory is abandoned.
 */
data class PendingOnCreate<P>(val keep: P?, val abandon: P?)

fun <P> pendingOnCreate(inMemory: P?, saved: P?, recreated: Boolean): PendingOnCreate<P> =
    if (recreated) PendingOnCreate(keep = inMemory ?: saved, abandon = null) else PendingOnCreate(keep = null, abandon = inMemory)
