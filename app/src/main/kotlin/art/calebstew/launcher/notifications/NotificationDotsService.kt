package art.calebstew.launcher.notifications

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import art.calebstew.launcher.data.glance.TimerDetection
import art.calebstew.launcher.data.glance.TimerNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "NotificationDots"

/** A package in one user profile: notifications belong to packages, not activities. */
data class PackageUser(val packageName: String, val user: UserHandle)

/** The latest notification of an app, for the top of its long-press menu. */
data class NotificationPreview(
    val key: String,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
)

typealias NotificationDot = Dot<NotificationPreview>

/** A clock app's running timer, for At a Glance (see [TimerDetection]). */
data class RunningTimer(
    val key: String,
    val endsAtMillis: Long,
    val packageName: String,
    val contentIntent: PendingIntent?,
)

/**
 * Watches posted notifications (once the user grants notification access) and publishes
 * [dots]. The system binds this service in the launcher's process, so the home screen reads
 * the same [dots] flow. Notifications from the work profile arrive here too.
 *
 * Each change re-reads the active notifications and ranking on a background thread. There
 * are rarely more than a few dozen, and re-reading avoids keeping incremental state in sync.
 *
 * It also publishes clock apps' running [timers] for At a Glance, re-read only when a
 * notification that could be a timer changes. (Its component is what grants At a Glance
 * access to media sessions too, see GlanceSystem.nowPlaying.)
 */
class NotificationDotsService : NotificationListenerService() {
    private var scope: CoroutineScope? = null
    // replay = 1: a refresh requested before the collector subscribes isn't lost.
    private val refresh = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val timerRefresh = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val cancelFn: (String) -> Unit = { cancelNotification(it) }

    // Guards publishing against stop(), so a read that was in flight when the listener
    // disconnected can't republish dots after they were cleared.
    private val lock = Any()

    // Keys of the notifications counted in the last read. Updates to other ongoing or summary
    // notifications (download progress, media) can't change any dot, so they skip the re-read.
    @Volatile
    private var dottedKeys: Set<String> = emptySet()

    // Keys of the timers found in the last read, so that their removal is noticed.
    @Volatile
    private var timerKeys: Set<String> = emptySet()

    override fun onListenerConnected() {
        canceller = cancelFn
        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).apply {
            launch {
                refresh.collect {
                    val dots = readDots()
                    synchronized(lock) { if (isActive) _dots.value = dots }
                }
            }
            launch {
                timerRefresh.collect {
                    val timers = readTimers()
                    synchronized(lock) { if (isActive) _timers.value = timers }
                }
            }
        }
        refresh.tryEmit(Unit)
        timerRefresh.tryEmit(Unit)
    }

    override fun onListenerDisconnected() {
        stop()
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (mayChangeDots(sbn)) refresh.tryEmit(Unit)
        if (mayChangeTimers(sbn)) timerRefresh.tryEmit(Unit)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (mayChangeDots(sbn)) refresh.tryEmit(Unit)
        if (mayChangeTimers(sbn)) timerRefresh.tryEmit(Unit)
    }

    // Only clock apps' and alarm-category notifications can be timers; skip the rest.
    private fun mayChangeTimers(sbn: StatusBarNotification?): Boolean =
        sbn == null || sbn.key in timerKeys || TimerDetection.mayBeTimer(sbn.packageName, sbn.notification.category)

    private fun mayChangeDots(sbn: StatusBarNotification?): Boolean {
        if (sbn == null) return true
        val flags = sbn.notification.flags
        val neverDotted = flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY) != 0
        return !neverDotted || sbn.key in dottedKeys
    }

    // Channel or app dot settings changed.
    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        refresh.tryEmit(Unit)
    }

    private fun stop() {
        if (canceller === cancelFn) canceller = null
        synchronized(lock) {
            scope?.cancel()
            scope = null
            dottedKeys = emptySet()
            timerKeys = emptySet()
            _dots.value = emptyMap()
            _timers.value = emptyList()
        }
    }

    private fun readDots(): Map<PackageUser, NotificationDot> {
        // Throws if the listener was disconnected in the meantime; the next connection
        // refreshes anyway.
        val active = runCatching { activeNotifications.orEmpty() }.getOrElse {
            Log.w(TAG, "can't read notifications", it)
            return emptyMap()
        }
        val ranking = currentRanking
        val tmp = Ranking()
        val posted = active.map { sbn ->
            val n = sbn.notification
            val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            PostedNotification(
                owner = PackageUser(sbn.packageName, sbn.user),
                ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0,
                groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                // A missing ranking is a race with an update that will refresh again.
                canShowBadge = ranking?.getRanking(sbn.key, tmp) != true || tmp.canShowBadge(),
                hasContent = title.isNotBlank() || text.isNotBlank(),
                number = n.number,
                postTime = sbn.postTime,
                preview = NotificationPreview(
                    key = sbn.key,
                    title = title,
                    text = text,
                    contentIntent = n.contentIntent,
                    autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
                ),
            )
        }
        dottedKeys = posted.filter { it.showsDot() }.mapTo(HashSet()) { it.preview.key }
        return collectDots(posted)
    }

    /** Running timers in the posted notifications. At a Glance checks their end again when shown. */
    private fun readTimers(): List<RunningTimer> {
        val active = runCatching { activeNotifications.orEmpty() }.getOrElse {
            Log.w(TAG, "can't read notifications", it)
            return emptyList()
        }
        val now = System.currentTimeMillis()
        // Per notification, so one app's odd notification can't throw out of the collector
        // (an uncaught exception there crashes the process). getBoolean already returns false
        // for a missing or mistyped extra.
        val timers = active.mapNotNull { sbn ->
            runCatching {
                val n = sbn.notification
                val extras: android.os.Bundle? = n.extras
                val facts = TimerNotification(
                    packageName = sbn.packageName,
                    category = n.category,
                    ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0,
                    groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                    showsChronometer = extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) == true,
                    chronometerCountsDown = extras?.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN) == true,
                    whenMillis = n.`when`,
                )
                TimerDetection.endsAt(facts, now)?.let { RunningTimer(sbn.key, it, sbn.packageName, n.contentIntent) }
            }.onFailure { Log.w(TAG, "can't read ${sbn.key}", it) }.getOrNull()
        }
        timerKeys = timers.mapTo(HashSet()) { it.key }
        return timers
    }

    companion object {
        private val _timers = MutableStateFlow<List<RunningTimer>>(emptyList())

        /** Running timers for At a Glance; empty while notification access isn't granted. */
        val timers: StateFlow<List<RunningTimer>> = _timers.asStateFlow()

        private val _dots = MutableStateFlow<Map<PackageUser, NotificationDot>>(emptyMap())

        /** Dots per app; empty while notification access isn't granted. */
        val dots: StateFlow<Map<PackageUser, NotificationDot>> = _dots.asStateFlow()

        // A function rather than the service itself, so no Context sits in a static field.
        @Volatile
        private var canceller: ((String) -> Unit)? = null

        fun component(context: Context) = ComponentName(context, NotificationDotsService::class.java)

        fun hasAccess(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

        /** Dismiss a notification, as the shade does after tapping an auto-cancel one. */
        fun cancel(key: String) {
            runCatching { canceller?.invoke(key) }.onFailure { Log.w(TAG, "cancel failed", it) }
        }
    }
}
