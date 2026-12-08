package art.calebstew.launcher.safemode

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import kotlin.system.exitProcess

/**
 * Records home start-up crashes and decides when home starts in safe mode (rules in
 * [CrashWindow]). State lives in its own small prefs file, written with `commit()` so it is
 * on disk before the process dies.
 *
 * Kept free of the rest of the app (no layout, widgets, settings) so that whatever breaks
 * home can't break this too.
 */
object CrashGuard {
    private const val TAG = "CrashGuard"
    private const val PREFS = "crash_guard"
    private const val KEY_CRASHES = "startup_crashes"
    private const val KEY_LAST_CRASH = "last_crash"
    private const val KEY_TRY_ONCE = "try_once"
    private const val MAX_TRACE_CHARS = 32_000

    /**
     * Debug builds only: start `MainActivity` with this boolean extra to crash right after a
     * normal start, which counts as a start-up crash. See the README.
     */
    const val EXTRA_DEBUG_CRASH = "art.calebstew.launcher.DEBUG_CRASH_ON_START"

    @Volatile private var appContext: Context? = null

    /** When home last started normally in this process (elapsed realtime), or null. */
    @Volatile private var homeStartedAt: Long? = null

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val markHealthy = Runnable { clearCrashes() }

    /**
     * Install the crash recorder ahead of the current default handler, which it always
     * passes the crash on to. Call as early as possible (Application.attachBaseContext).
     */
    fun install(context: Context) {
        try {
            appContext = context
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    onCrash(thread, error)
                } catch (_: Throwable) {
                    // Recording must never get in the way of the crash itself.
                } finally {
                    if (previous != null) {
                        previous.uncaughtException(thread, error)
                    } else {
                        Process.killProcess(Process.myPid())
                        exitProcess(10)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "couldn't install the crash recorder", t)
        }
    }

    /**
     * Called first thing in `MainActivity.onCreate`. True if home must show safe mode;
     * otherwise this is a normal start: crashes from now until [CrashWindow.STARTUP_WINDOW_MS]
     * count, and lasting [CrashWindow.HEALTHY_AFTER_MS] leaves safe mode for good.
     */
    fun startHome(context: Context): Boolean {
        // Already started normally in this process: a recreated activity (locale, font or
        // theme change, none of which the manifest handles) stays normal. Re-deciding could
        // flip a running home into safe mode within 30 s of "Try again", with its view model
        // still alive. (A safe-mode process can't become normal again: the history only
        // clears after a normal start, and "Try again" starts a new process.)
        if (homeStartedAt != null) return false
        val prefs = try {
            prefs(context)
        } catch (t: Throwable) {
            Log.w(TAG, "crash history unreadable; starting normally", t)
            return false
        }
        val history = CrashWindow.decode(runCatching { prefs.getString(KEY_CRASHES, null) }.getOrNull())
        val tryOnce = runCatching { prefs.getBoolean(KEY_TRY_ONCE, false) }.getOrDefault(false)
        if (CrashWindow.shouldStartInSafeMode(history, tryOnce)) {
            Log.w(TAG, "${history.size} start-up crashes: starting in safe mode")
            return true
        }
        if (tryOnce) runCatching { prefs.edit(commit = true) { remove(KEY_TRY_ONCE) } }
        homeStartedAt = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacks(markHealthy)
        mainHandler.postDelayed(markHealthy, CrashWindow.HEALTHY_AFTER_MS)
        return false
    }

    /** Debug builds: crash now if [intent] asks to (see [EXTRA_DEBUG_CRASH]). */
    fun debugCrashIfAsked(activity: Activity, intent: Intent?) {
        val debuggable = activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && intent?.getBooleanExtra(EXTRA_DEBUG_CRASH, false) == true) {
            throw IllegalStateException("Start-up crash requested with $EXTRA_DEBUG_CRASH")
        }
    }

    /** The last start-up crash's details (time, thread, stack trace), if any. */
    fun lastCrash(context: Context): String? =
        runCatching { prefs(context).getString(KEY_LAST_CRASH, null) }.getOrNull()

    /** "Try again" from safe mode: the next start is a normal one, whatever the history. */
    fun allowOneTry(context: Context) {
        runCatching { prefs(context).edit(commit = true) { putBoolean(KEY_TRY_ONCE, true) } }
    }

    private fun clearCrashes() {
        val context = appContext ?: return
        runCatching { prefs(context).edit(commit = true) { remove(KEY_CRASHES) } }
            .onFailure { Log.w(TAG, "couldn't clear the crash history", it) }
    }

    @Synchronized
    private fun onCrash(thread: Thread, error: Throwable) {
        if (!CrashWindow.isStartupCrash(homeStartedAt, SystemClock.elapsedRealtime())) return
        val context = appContext ?: return
        mainHandler.removeCallbacks(markHealthy)
        val now = System.currentTimeMillis()
        val prefs = prefs(context)
        val history = CrashWindow.record(CrashWindow.decode(prefs.getString(KEY_CRASHES, null)), now)
        // Building the report allocates; if that fails (out of memory), still count the crash.
        val report = runCatching { report(context, thread, error, now) }.getOrNull()
        prefs.edit(commit = true) {
            putString(KEY_CRASHES, CrashWindow.encode(history))
            if (report != null) putString(KEY_LAST_CRASH, report)
        }
    }

    private fun report(context: Context, thread: Thread, error: Throwable, now: Long): String {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        val header = "${context.packageName} $version\n" +
            "${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.US).format(now)}\n" +
            "Thread: ${thread.name}\n\n"
        return (header + error.stackTraceToString()).take(MAX_TRACE_CHARS)
    }

    private fun prefs(context: Context) =
        (appContext ?: context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
