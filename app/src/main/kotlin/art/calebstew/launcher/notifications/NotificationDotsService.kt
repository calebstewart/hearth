package art.calebstew.launcher.notifications

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.TimerDetection
import art.calebstew.launcher.data.glance.TimerMetrics
import art.calebstew.launcher.data.glance.TimerNotification
import art.calebstew.launcher.data.glance.TimerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "NotificationDots"

/** A package in one user profile: notifications belong to packages, not activities. */
data class PackageUser(val packageName: String, val user: UserHandle)

/**
 * One of an app's notifications, listed at the top of its long-press menu.
 *
 * Title, text and icons are what the listener receives, redacted by their visibility for
 * notifications from another profile (e.g. work), see [menuRedaction].
 */
data class NotificationPreview(
    val key: String,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
    /** Whether the user may dismiss it (not `FLAG_NO_CLEAR`); the system ignores other cancels. */
    val clearable: Boolean = true,
    /** The large icon (e.g. a sender's picture) if set, else the small one. */
    val icon: Icon? = null,
    /** [icon] is the small icon: a monochrome mask, tinted with [color]. */
    val iconIsSmall: Boolean = false,
    /** `Notification.color`; `Notification.COLOR_DEFAULT` (0) when unset. */
    val color: Int = 0,
    /** When it was last posted or updated: its icon is loaded once per key and post time. */
    val postTime: Long = 0L,
    /** Redacted ([Redaction.HIDDEN]): the menu shows "Contents hidden" under the app's name. */
    val contentHidden: Boolean = false,
)

typealias NotificationDot = Dot<NotificationPreview>

/** A clock app's running or paused timer, for At a Glance (see [TimerDetection]). */
data class ClockTimer(
    val key: String,
    val state: TimerState,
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
 * It also publishes clock apps' running and paused [timers] for At a Glance, re-read only when a
 * notification that could be a timer changes, and only while At a Glance shows timers
 * (it and its timer item are on, [GlanceSettings]). (Its component is what grants At a Glance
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

    // Whether At a Glance shows timers (it's on, and so is its timer): if not, none are read.
    @Volatile
    private var timersWanted = false

    // Held for the service's life: its preference listener is only weakly referenced.
    private val glance by lazy { GlanceSettings(this) }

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
                // Only while At a Glance shows timers: otherwise nothing is read, and none are published.
                // Unreadable settings mustn't take the service (and home's process) down: timers stay on then.
                val shown = runCatching { glance.shownItems }
                    .onFailure { Log.w(TAG, "can't read At a Glance settings", it) }
                    .getOrElse { flowOf(setOf(GlanceItem.Timer)) }
                shown.map { GlanceItem.Timer in it }.distinctUntilChanged().collectLatest { wanted ->
                    timersWanted = wanted
                    if (!wanted) {
                        // After any read in flight has finished (collectLatest waits for it).
                        synchronized(lock) {
                            timerKeys = emptySet()
                            if (isActive) _timers.value = emptyList()
                        }
                        return@collectLatest
                    }
                    val reading = currentCoroutineContext()
                    timerRefresh.tryEmit(Unit)
                    timerRefresh.collect {
                        val timers = readTimers()
                        synchronized(lock) { if (reading.isActive) _timers.value = timers }
                    }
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

    // Only clock apps' and alarm-category notifications can be timers; skip the rest, and
    // everything while At a Glance doesn't show timers.
    private fun mayChangeTimers(sbn: StatusBarNotification?): Boolean =
        timersWanted && (sbn == null || sbn.key in timerKeys || TimerDetection.mayBeTimer(sbn.packageName, sbn.notification.category))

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
        // Per notification, so one app's odd notification can't throw out of the collector
        // (an uncaught exception there crashes the process); it's just left out.
        val posted = active.mapNotNull { sbn -> runCatching { posted(sbn, ranking, tmp) }.onFailure { Log.w(TAG, "can't read ${sbn.key}", it) }.getOrNull() }
        dottedKeys = posted.filter { it.showsDot() }.mapTo(HashSet()) { it.preview.key }
        return collectDots(posted)
    }

    private fun posted(sbn: StatusBarNotification, ranking: RankingMap?, tmp: Ranking): PostedNotification<PackageUser, NotificationPreview> {
        val n = sbn.notification
        val (title, text) = content(n)
        val user: UserHandle? = sbn.user
        val public: Notification? = n.publicVersion
        val redaction = menuRedaction(otherProfile = user != null && user != Process.myUserHandle(), n.visibility, public != null)
        // What the menu shows: the notification itself, its public version, or none of it.
        val shown: Notification = if (redaction == Redaction.PUBLIC_VERSION && public != null) public else n
        val (shownTitle, shownText) = when (redaction) {
            Redaction.NONE -> title to text
            Redaction.PUBLIC_VERSION -> content(shown)
            Redaction.HIDDEN -> "" to ""
        }
        // An empty public version hides the contents too.
        val hidden = redaction != Redaction.NONE && shownTitle.isBlank() && shownText.isBlank()
        // A large icon is often a sender's picture: never when hidden. A public version often
        // has no small icon of its own; the notification's is used then.
        val large: Icon? = if (hidden) null else shown.getLargeIcon()
        val small: Icon? = shown.smallIcon ?: n.smallIcon
        return PostedNotification(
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
                title = shownTitle,
                text = shownText,
                contentIntent = n.contentIntent,
                autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
                clearable = sbn.isClearable,
                icon = large ?: small,
                iconIsSmall = large == null,
                color = if (shown.color != Notification.COLOR_DEFAULT) shown.color else n.color,
                postTime = sbn.postTime,
                contentHidden = hidden,
            ),
        )
    }

    /**
     * Title and text, trimmed ("" if none). getCharSequence returns null for a mistyped extra
     * rather than throwing, so nothing is cast.
     */
    private fun content(n: Notification): Pair<String, String> {
        val extras: Bundle? = n.extras
        val title = firstText(extras?.getCharSequence(Notification.EXTRA_TITLE), extras?.getCharSequence(Notification.EXTRA_TITLE_BIG))
        val text = firstText(extras?.getCharSequence(Notification.EXTRA_TEXT), extras?.getCharSequence(Notification.EXTRA_BIG_TEXT))
        return title to text
    }

    /**
     * Running and paused timers in the posted notifications. At a Glance checks a running
     * one's end again when shown.
     */
    private fun readTimers(): List<ClockTimer> {
        val active = runCatching { activeNotifications.orEmpty() }.getOrElse {
            Log.w(TAG, "can't read notifications", it)
            return emptyList()
        }
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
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
                    // MetricStyle timers (Google Clock on Android 17); only for possible timers.
                    metrics = if (TimerDetection.mayBeTimer(sbn.packageName, n.category)) TimerMetrics.read(this, n) else emptyList(),
                )
                TimerDetection.state(facts, now, elapsed)?.let { ClockTimer(sbn.key, it, sbn.packageName, n.contentIntent) }
            }.onFailure { Log.w(TAG, "can't read ${sbn.key}", it) }.getOrNull()
        }
        timerKeys = timers.mapTo(HashSet()) { it.key }
        return timers
    }

    companion object {
        private val _timers = MutableStateFlow<List<ClockTimer>>(emptyList())

        /** Running and paused timers for At a Glance; empty while notification access isn't granted. */
        val timers: StateFlow<List<ClockTimer>> = _timers.asStateFlow()

        private val _dots = MutableStateFlow<Map<PackageUser, NotificationDot>>(emptyMap())

        /** Dots per app; empty while notification access isn't granted. */
        val dots: StateFlow<Map<PackageUser, NotificationDot>> = _dots.asStateFlow()

        // A function rather than the service itself, so no Context sits in a static field.
        @Volatile
        private var canceller: ((String) -> Unit)? = null

        fun component(context: Context) = ComponentName(context, NotificationDotsService::class.java)

        fun hasAccess(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

        /** Whether [cancel] can work: the listener is connected. */
        val canCancel: Boolean get() = canceller != null

        /**
         * Dismiss a notification, as the shade does after tapping an auto-cancel one or swiping
         * one away. False if it couldn't be: the listener isn't connected, or the call failed.
         */
        fun cancel(key: String): Boolean {
            val cancel = canceller ?: return false
            return runCatching { cancel(key) }.onFailure { Log.w(TAG, "cancel failed", it) }.isSuccess
        }
    }
}
