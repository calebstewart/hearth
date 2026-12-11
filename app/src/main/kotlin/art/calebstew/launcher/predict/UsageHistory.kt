package art.calebstew.launcher.predict

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Where suggestion history comes from.
 *
 * With Usage access granted we read the system's foreground events, so apps opened from
 * notifications, recents, links, etc. all count. Without it we fall back to a private log of
 * launches made from this launcher.
 */
class UsageHistory(context: Context) {
    private val appContext = context.applicationContext
    private val usageStats = appContext.getSystemService(UsageStatsManager::class.java)
    private val appOps = appContext.getSystemService(AppOpsManager::class.java)
    private val launchLog = LaunchLog(File(appContext.filesDir, "launches.tsv"))

    @Suppress("DEPRECATION") // still the documented way to check a special app-op
    fun hasUsageAccess(): Boolean =
        appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            appContext.packageName,
        ) == AppOpsManager.MODE_ALLOWED

    /**
     * Record a launch made from the launcher UI (used when Usage access is not granted).
     * Written in the background, in order: it's file I/O, and launches happen on the main
     * thread. A failed write is logged; the launch itself went ahead anyway.
     */
    fun recordLaunch(packageName: String, timeMillis: Long = System.currentTimeMillis()) {
        val event = UsageEvent(packageName, timeMillis)
        writer.execute {
            runCatching { launchLog.append(event) }.onFailure { Log.w(TAG, "Can't record a launch", it) }
        }
    }

    /** Foreground sessions since [sinceMillis], oldest first. */
    fun events(sinceMillis: Long, nowMillis: Long = System.currentTimeMillis()): List<UsageEvent> =
        if (hasUsageAccess()) systemEvents(sinceMillis, nowMillis) else launchLog.read(sinceMillis)

    private fun systemEvents(sinceMillis: Long, nowMillis: Long): List<UsageEvent> {
        val out = ArrayList<UsageEvent>()
        val events = usageStats.queryEvents(sinceMillis, nowMillis) ?: return out
        val e = UsageEvents.Event()
        var lastPkg: String? = null
        var lastTime = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
            val pkg = e.packageName
            // Moving between activities of the same app is one session; only a switch from
            // another app (including going via home) or a long gap starts a new one.
            if (pkg != lastPkg || e.timeStamp - lastTime > SESSION_GAP_MILLIS) {
                out += UsageEvent(pkg, e.timeStamp)
            }
            lastPkg = pkg
            lastTime = e.timeStamp
        }
        return out
    }

    private companion object {
        const val SESSION_GAP_MILLIS = 5 * 60_000L
        const val TAG = "UsageHistory"

        /** Writes the launch log: one thread for the process, so launches are logged in order. */
        val writer: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "launch-log").apply { isDaemon = true } }
    }
}

/** Append-only TSV of launches, compacted when it grows too large. */
private class LaunchLog(private val file: File) {
    @Synchronized
    fun append(event: UsageEvent) {
        file.appendText("${event.packageName}\t${event.timeMillis}\n")
        if (file.length() > MAX_BYTES) compact()
    }

    @Synchronized
    fun read(sinceMillis: Long): List<UsageEvent> {
        if (!file.exists()) return emptyList()
        return file.readLines().mapNotNull(::parse).filter { it.timeMillis >= sinceMillis }
    }

    private fun compact() {
        val keep = file.readLines().takeLast(KEEP_LINES)
        file.writeText(keep.joinToString(separator = "\n", postfix = "\n"))
    }

    private fun parse(line: String): UsageEvent? {
        val tab = line.indexOf('\t')
        if (tab <= 0) return null
        val time = line.substring(tab + 1).toLongOrNull() ?: return null
        return UsageEvent(line.substring(0, tab), time)
    }

    private companion object {
        const val MAX_BYTES = 256 * 1024L
        const val KEEP_LINES = 4000
    }
}
