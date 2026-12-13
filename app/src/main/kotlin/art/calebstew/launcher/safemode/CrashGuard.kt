package art.calebstew.launcher.safemode

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlin.system.exitProcess

/**
 * Records home start-up crashes and decides when home starts in safe mode (rules in
 * [CrashWindow]). State lives in its own small prefs file, written with `commit()` so it is
 * on disk before the process dies; a failed write is logged, never thrown.
 *
 * Kept free of the rest of the app (no layout, widgets, settings) so that whatever breaks
 * home can't break this too. Nothing here throws to its caller.
 */
object CrashGuard {
    private const val TAG = "CrashGuard"
    private const val PREFS = "crash_guard"
    private const val KEY_CRASHES = "startup_crashes"
    private const val KEY_SAFE_MODE_CRASHES = "safe_mode_crashes"
    private const val KEY_LAST_CRASH = "last_crash"
    private const val KEY_TRY_ONCE_FOR = "try_once_for"

    /** The install the crash histories were recorded by ([installStamp]). */
    private const val KEY_INSTALL = "install"
    private const val MAX_TRACE_CHARS = 32_000

    /**
     * Debug builds only: start `MainActivity` with this boolean extra to crash right after a
     * normal start, which counts as a start-up crash. See "Safe mode" in docs/DESIGN.md.
     */
    const val EXTRA_DEBUG_CRASH = "art.calebstew.launcher.DEBUG_CRASH_ON_START"

    @Volatile private var appContext: Context? = null

    /**
     * When home last started normally in this process (elapsed realtime), or null. Also null
     * again once this process has had a counted crash: it is dying, so nothing more counts
     * and the healthy reset mustn't clear that crash.
     */
    @Volatile private var homeStartedAt: Long? = null

    /** When this process started safe mode (elapsed realtime), or null; reset like [homeStartedAt]. */
    @Volatile private var safeModeStartedAt: Long? = null

    /**
     * This install's [PackageInfo.lastUpdateTime], set by [decide], or null if unknown.
     * Crash histories recorded by another install (an update, which may fix the crash, or a
     * version from before this was stored) don't count.
     */
    @Volatile private var installStamp: Long? = null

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
     * count, and getting through that window without one leaves safe mode for good.
     */
    fun startHome(context: Context): Boolean {
        // Already started normally in this process: a recreated activity (locale, font or
        // theme change, none of which the manifest handles) stays normal. Re-deciding could
        // flip a running home into safe mode within the window after "Try again", with its
        // view model still alive. Likewise a recreated safe mode stays safe mode.
        if (homeStartedAt != null) return false
        if (safeModeStartedAt != null) return true
        return try {
            decide(context, prefs(context))
        } catch (t: Throwable) {
            Log.w(TAG, "crash history unreadable; starting normally", t)
            false
        }
    }

    private fun decide(context: Context, prefs: SharedPreferences): Boolean {
        installStamp = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrNull()
        forgetOtherInstalls(prefs)
        val history = history(prefs, KEY_CRASHES)
        val tryOnceFor = read(prefs, KEY_TRY_ONCE_FOR)?.let(CrashWindow::decode)
        if (CrashWindow.shouldStartInSafeMode(history, tryOnceFor)) {
            Log.w(TAG, "${history.size} start-up crashes: starting in safe mode")
            safeModeStartedAt = SystemClock.elapsedRealtime()
            return true
        }
        // Used up. If this fails, it stops matching as soon as this start crashes anyway.
        if (tryOnceFor != null) write(prefs, "clear the one try") { remove(KEY_TRY_ONCE_FOR) }
        homeStartedAt = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacks(markHealthy)
        mainHandler.postDelayed(markHealthy, CrashWindow.HEALTHY_AFTER_MS)
        return false
    }

    /**
     * Whether safe mode itself has crashed repeatedly (since the last healthy normal start),
     * so home should show [SafeModeFallback] instead of [SafeModeScreen].
     */
    fun safeModeKeepsCrashing(context: Context): Boolean = try {
        CrashWindow.useFallback(history(prefs(context), KEY_SAFE_MODE_CRASHES))
    } catch (t: Throwable) {
        Log.w(TAG, "safe-mode crash history unreadable", t)
        false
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
        try {
            read(prefs(context), KEY_LAST_CRASH)
        } catch (t: Throwable) {
            Log.w(TAG, "couldn't read the last crash", t)
            null
        }

    /**
     * "Try again" from safe mode: the next start is a normal one, whatever the current
     * history. False if that couldn't be saved (the next start would be safe mode again).
     */
    fun allowOneTry(context: Context): Boolean = try {
        val prefs = prefs(context)
        val history = history(prefs, KEY_CRASHES)
        write(prefs, "allow one try") { putString(KEY_TRY_ONCE_FOR, CrashWindow.encode(history)) }
    } catch (t: Throwable) {
        Log.w(TAG, "couldn't allow one try", t)
        false
    }

    /** [markHealthy]: the normal start got through the window without a counted crash. */
    @Synchronized
    private fun clearCrashes() {
        try {
            val started = homeStartedAt ?: return // crashed meanwhile
            val context = appContext ?: return
            val left = CrashWindow.HEALTHY_AFTER_MS - (SystemClock.elapsedRealtime() - started)
            if (left > 0) {
                // Not past the window yet on the crash clock: check again then.
                mainHandler.postDelayed(markHealthy, left)
                return
            }
            write(prefs(context), "clear the crash history") {
                remove(KEY_CRASHES)
                remove(KEY_SAFE_MODE_CRASHES)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "couldn't clear the crash history", t)
        }
    }

    @Synchronized
    private fun onCrash(thread: Thread, error: Throwable) {
        val key = when {
            CrashWindow.isStartupCrash(homeStartedAt, SystemClock.elapsedRealtime()) -> KEY_CRASHES
            // Any crash in safe mode counts towards the plain fallback: safe mode is all the
            // home there is, and it does very little.
            safeModeStartedAt != null -> KEY_SAFE_MODE_CRASHES
            else -> return
        }
        // This process is dying: one counted crash is enough, and the healthy reset (the main
        // thread may still run it before the process is killed) mustn't clear this one.
        homeStartedAt = null
        safeModeStartedAt = null
        mainHandler.removeCallbacks(markHealthy)
        val context = appContext ?: return
        val now = System.currentTimeMillis()
        val prefs = prefs(context)
        val history = CrashWindow.record(history(prefs, key), now)
        // Building the report allocates; if that fails (out of memory), still count the crash.
        val report = runCatching { report(context, thread, error, now) }.getOrNull()
        write(prefs, "record the crash") {
            putString(key, CrashWindow.encode(history))
            installStamp?.let { putLong(KEY_INSTALL, it) }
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

    /**
     * The crash history stored at [key]: empty if another install recorded it (see
     * [installStamp]), so installing a fix leaves safe mode even if clearing it fails.
     */
    private fun history(prefs: SharedPreferences, key: String): List<Long> {
        val stamp = installStamp
        if (stamp != null && recordedBy(prefs) != stamp) return emptyList()
        return CrashWindow.decode(read(prefs, key))
    }

    /** Clear crash state another install left (see [history]); if that fails, it's ignored anyway. */
    private fun forgetOtherInstalls(prefs: SharedPreferences) {
        val stamp = installStamp ?: return
        if (recordedBy(prefs) == stamp) return
        val stale = listOf(KEY_CRASHES, KEY_SAFE_MODE_CRASHES, KEY_TRY_ONCE_FOR).filter { runCatching { prefs.contains(it) }.getOrDefault(false) }
        if (stale.isEmpty()) return
        Log.i(TAG, "app installed or updated since the last crashes: forgetting them")
        write(prefs, "forget the earlier crashes") { stale.forEach { remove(it) } }
    }

    /** [KEY_INSTALL], or null if missing (recorded before it was stored) or unreadable. */
    private fun recordedBy(prefs: SharedPreferences): Long? =
        runCatching { if (prefs.contains(KEY_INSTALL)) prefs.getLong(KEY_INSTALL, 0) else null }.getOrNull()

    /** [key]'s string, or null if it's missing or not a string. */
    private fun read(prefs: SharedPreferences, key: String): String? =
        runCatching { prefs.getString(key, null) }.getOrNull()

    /**
     * Apply [change] and `commit()` it; true if it reached disk. Failures are logged as [what].
     * `commit()`, not `apply()`: after a crash the process dies before `apply()` would write.
     */
    @SuppressLint("ApplySharedPref")
    private inline fun write(prefs: SharedPreferences, what: String, change: SharedPreferences.Editor.() -> Unit): Boolean {
        val committed = try {
            prefs.edit().apply(change).commit()
        } catch (t: Throwable) {
            Log.w(TAG, "couldn't $what", t)
            return false
        }
        if (!committed) Log.w(TAG, "couldn't $what: the write failed")
        return committed
    }

    private fun prefs(context: Context) =
        (appContext ?: context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
