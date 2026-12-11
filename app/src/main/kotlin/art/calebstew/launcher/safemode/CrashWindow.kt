package art.calebstew.launcher.safemode

/**
 * When repeated crashes put home in safe mode. Pure, so it can be unit-tested; [CrashGuard]
 * applies it.
 *
 * Only *home start-up* crashes count: an uncaught exception, on any thread, within
 * [STARTUP_WINDOW_MS] of `MainActivity` starting normally in the same process. A crash in a
 * process where home never started (the pin-shortcut sheet or the notification listener
 * started on their own), or long after home started, doesn't count: those don't leave the
 * phone without a home screen, and safe mode wouldn't help.
 *
 * Every such crash is added to the history; [CRASHES_FOR_SAFE_MODE] of them puts the next
 * normal start in safe mode. A normal start that gets through the whole window without
 * crashing ([isHealthy]) clears the history, which is what leaves safe mode. (Clearing any
 * earlier would let a crash late in the window land on an empty history every time, so a
 * loop of such crashes could never reach safe mode.)
 *
 * If safe mode itself keeps crashing, home shows an even plainer fallback ([useFallback]).
 */
object CrashWindow {
    const val STARTUP_WINDOW_MS = 60_000L

    /** After the window ends, with a margin so a crash right at its end is counted, not cleared. */
    const val HEALTHY_AFTER_MS = STARTUP_WINDOW_MS + 1_000L
    const val CRASHES_FOR_SAFE_MODE = 3

    /** Crash times kept; only the count up to [CRASHES_FOR_SAFE_MODE] matters. */
    const val MAX_RECORDED = 10

    /**
     * Whether a crash at [crashAt] is a home start-up crash, given when home last started
     * normally in this process ([homeStartedAt], null if it didn't). Both are on the same
     * monotonic clock (elapsed realtime), so changing the wall clock doesn't matter.
     */
    fun isStartupCrash(homeStartedAt: Long?, crashAt: Long): Boolean =
        homeStartedAt != null && crashAt - homeStartedAt in 0..STARTUP_WINDOW_MS

    /**
     * Whether a normal start at [homeStartedAt] that hasn't crashed by [now] is healthy: past
     * the end of the window, so no later crash could count. Same clock as [isStartupCrash].
     */
    fun isHealthy(homeStartedAt: Long, now: Long): Boolean = now - homeStartedAt >= HEALTHY_AFTER_MS

    /** [history] with a crash at [at] added, keeping the newest [MAX_RECORDED]. */
    fun record(history: List<Long>, at: Long): List<Long> = (history + at).takeLast(MAX_RECORDED)

    /**
     * Whether home should start in safe mode, given the start-up crashes since the last
     * healthy start. [tryOnceFor] is the user's "Try again" from safe mode: the history it was
     * tapped with. That history gets one normal start regardless; if that start crashes, the
     * history has grown, no longer matches, and home is back in safe mode. So "Try again"
     * can't keep safe mode away even if clearing it after use fails.
     */
    fun shouldStartInSafeMode(history: List<Long>, tryOnceFor: List<Long>?): Boolean =
        history.size >= CRASHES_FOR_SAFE_MODE && history != tryOnceFor

    /**
     * Whether safe mode has crashed often enough ([safeModeCrashes], since the last healthy
     * normal start) that home should show the plain fallback instead.
     */
    fun useFallback(safeModeCrashes: List<Long>): Boolean = safeModeCrashes.size >= CRASHES_FOR_SAFE_MODE

    /** Stored form of a history: comma-separated wall-clock milliseconds. */
    fun encode(history: List<Long>): String = history.joinToString(",")

    /** Read [encode]'s form back; anything unreadable is skipped, never thrown. */
    fun decode(text: String?): List<Long> =
        text.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.takeLast(MAX_RECORDED)
}
