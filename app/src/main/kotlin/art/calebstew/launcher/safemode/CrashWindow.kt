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
 * normal start in safe mode. A normal start that lasts [HEALTHY_AFTER_MS] without crashing
 * clears the history, which is what leaves safe mode.
 */
object CrashWindow {
    const val STARTUP_WINDOW_MS = 60_000L
    const val HEALTHY_AFTER_MS = 30_000L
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

    /** [history] with a crash at [at] added, keeping the newest [MAX_RECORDED]. */
    fun record(history: List<Long>, at: Long): List<Long> = (history + at).takeLast(MAX_RECORDED)

    /**
     * Whether home should start in safe mode, given the start-up crashes since the last
     * healthy start. [tryOnce] is the user's "Try again" from safe mode: one normal start
     * regardless (if that crashes too, the history is still long enough to come back).
     */
    fun shouldStartInSafeMode(history: List<Long>, tryOnce: Boolean): Boolean =
        !tryOnce && history.size >= CRASHES_FOR_SAFE_MODE

    /** Stored form of a history: comma-separated wall-clock milliseconds. */
    fun encode(history: List<Long>): String = history.joinToString(",")

    /** Read [encode]'s form back; anything unreadable is skipped, never thrown. */
    fun decode(text: String?): List<Long> =
        text.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.takeLast(MAX_RECORDED)
}
