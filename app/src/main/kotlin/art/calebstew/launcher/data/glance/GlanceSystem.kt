package art.calebstew.launcher.data.glance

import android.app.ActivityOptions
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import art.calebstew.launcher.notifications.NotificationDotsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

private const val TAG = "GlanceSystem"

/** The next alarm set in any clock app (`AlarmManager.getNextAlarmClock()`). */
data class NextAlarm(val triggerAtMillis: Long, val showIntent: PendingIntent?)

/** The track an active media session is playing, for the now-playing line. */
data class NowPlaying(
    val title: String,
    val artist: String?,
    val packageName: String,
    /** The session's own "open the player" intent, if it set one. */
    val sessionActivity: PendingIntent?,
)

/**
 * System state for the At a Glance extras. None of it needs a runtime permission except now
 * playing, which needs notification access and checks for it first. Every registration is
 * guarded anyway (see #47): a failure is logged and treated as "nothing to show".
 */
object GlanceSystem {
    fun nextAlarm(context: Context): NextAlarm? = runCatching {
        context.getSystemService(AlarmManager::class.java)?.nextAlarmClock
            ?.let { NextAlarm(it.triggerTime, it.showIntent) }
    }.onFailure { Log.w(TAG, "can't read the next alarm", it) }.getOrNull()

    fun doNotDisturbOn(context: Context): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        DndState.isOn(nm.currentInterruptionFilter)
    }.onFailure { Log.w(TAG, "can't read Do Not Disturb", it) }.getOrDefault(false)

    /** Emits when the next alarm changes (set, cancelled, gone off). */
    fun alarmChanges(context: Context): Flow<Unit> = broadcasts(context, AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)

    /** Emits when Do Not Disturb turns on or off, or changes level. */
    fun doNotDisturbChanges(context: Context): Flow<Unit> =
        broadcasts(context, NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)

    /**
     * A system broadcast, for as long as the flow is collected. Both actions above are
     * protected broadcasts that only the system sends, so the receiver isn't exported to
     * other apps.
     */
    private fun broadcasts(context: Context, action: String): Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                trySend(Unit)
            }
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { Log.w(TAG, "can't listen for $action", it) }.isSuccess
        awaitClose {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }

    /**
     * What's playing now, updated as sessions come and go and tracks change. Reading other
     * apps' media sessions needs notification access (Hearth's notification listener): without
     * it this emits null and registers nothing. If access is revoked mid-way the system
     * throws SecurityException, which also ends up as null.
     *
     * Only sessions of the current user are visible to the launcher.
     */
    fun nowPlaying(context: Context): Flow<NowPlaying?> = callbackFlow {
        val component = NotificationDotsService.component(context)
        val sessions = context.getSystemService(MediaSessionManager::class.java)
        // hasAccess is a binder call; nothing thrown in this flow may reach composition.
        val hasAccess = runCatching { NotificationDotsService.hasAccess(context) }
            .onFailure { Log.w(TAG, "can't check notification access", it) }
            .getOrDefault(false)
        if (sessions == null || !hasAccess) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val handler = Handler(Looper.getMainLooper())
        var controllers: List<MediaController> = emptyList()

        fun publish() {
            trySend(runCatching { pickNowPlaying(controllers) }.getOrNull())
        }

        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
            override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
            override fun onSessionDestroyed() = publish()
        }

        fun track(list: List<MediaController>?) {
            controllers.forEach { runCatching { it.unregisterCallback(callback) } }
            controllers = list.orEmpty()
            controllers.forEach { c ->
                runCatching { c.registerCallback(callback, handler) }.onFailure { Log.w(TAG, "can't watch ${c.packageName}", it) }
            }
            publish()
        }

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { track(it) }
        // SecurityException without (or after revoked) access. Anything else is caught too:
        // nothing thrown here may reach composition (#47, #54).
        val registered = runCatching { sessions.addOnActiveSessionsChangedListener(listener, component, handler) }
            .onFailure { Log.w(TAG, "no access to media sessions", it) }
            .isSuccess
        if (registered) {
            runCatching { track(sessions.getActiveSessions(component)) }.onFailure {
                Log.w(TAG, "no access to media sessions", it)
                trySend(null)
            }
        } else {
            trySend(null)
        }
        awaitClose {
            if (registered) runCatching { sessions.removeOnActiveSessionsChangedListener(listener) }
            controllers.forEach { runCatching { it.unregisterCallback(callback) } }
            controllers = emptyList()
        }
    }
        // Controllers, their callbacks and the listener all live on the main thread.
        .flowOn(Dispatchers.Main.immediate)
        .distinctUntilChanged()

    private fun pickNowPlaying(controllers: List<MediaController>): NowPlaying? {
        val facts = controllers.map { c ->
            val metadata = c.metadata
            MediaSessionFacts(
                active = c.playbackState?.isActive == true,
                title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                handle = c,
            )
        }
        val track = NowPlayingSelection.pick(facts) ?: return null
        return NowPlaying(track.title, track.artist, track.handle.packageName, track.handle.sessionActivity)
    }

    /**
     * The alarm's own screen in its clock app, or that app. An alarm set without a show
     * intent (or one that can't be sent) opens the default clock app's alarm list instead.
     */
    fun openAlarm(context: Context, alarm: NextAlarm) {
        if (openPendingOrApp(context, alarm.showIntent, alarm.showIntent?.creatorPackage)) return
        start(context, Intent(AlarmClock.ACTION_SHOW_ALARMS))
    }

    /** Do Not Disturb settings (Modes on Android 15+), else sound settings. */
    fun openDoNotDisturbSettings(context: Context) {
        val dnd = Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
        if (!start(context, dnd)) start(context, Intent(Settings.ACTION_SOUND_SETTINGS))
    }

    /**
     * Sends [intent] (an app's own "open" intent, e.g. a notification's or a media session's)
     * as tapping it in the shade would, else launches [packageName]. Home is visible, so it
     * lends the PendingIntent its permission to start an activity. False if neither worked.
     */
    fun openPendingOrApp(context: Context, intent: PendingIntent?, packageName: String?): Boolean {
        if (intent != null) {
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            val sent = runCatching { intent.send(context, 0, null, null, null, null, options.toBundle()) }
                .onFailure { Log.w(TAG, "can't send $intent", it) }
                .isSuccess
            if (sent) return true
        }
        val launch = packageName?.let { runCatching { context.packageManager.getLaunchIntentForPackage(it) }.getOrNull() } ?: return false
        return start(context, launch)
    }

    private fun start(context: Context, intent: Intent): Boolean =
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.i(TAG, "can't open $intent: ${it.message}") }
            .isSuccess
}
