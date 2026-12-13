package art.calebstew.launcher.data.glance

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private const val TAG = "GlanceBattery"

/** The battery as `ACTION_BATTERY_CHANGED` reports it. */
data class BatteryState(val percent: Int, val pluggedIn: Boolean, val full: Boolean)

/** What At a Glance's battery chip shows (#128), if anything. */
sealed interface BatteryShown {
    val percent: Int

    /** Plugged in: charging, or [full]. */
    data class Charging(override val percent: Int, val full: Boolean) : BatteryShown

    /** Not plugged in, at or below [BatteryRule.LOW_PERCENT]. */
    data class Low(override val percent: Int) : BatteryShown
}

/** When the battery chip shows. Pure, for testing. */
object BatteryRule {
    /** At or below this, unplugged, the battery is low (the system's own warning is at 15 % too). */
    const val LOW_PERCENT = 15

    fun pick(state: BatteryState?): BatteryShown? = when {
        state == null -> null
        state.pluggedIn -> BatteryShown.Charging(state.percent, state.full)
        state.percent <= LOW_PERCENT -> BatteryShown.Low(state.percent)
        else -> null
    }

    /**
     * The state from a battery intent's extras: [level] of [scale] (as a whole percentage),
     * [plugged] (a `BATTERY_PLUGGED_*` value, 0 for on battery) and [status]
     * (`BATTERY_STATUS_*`). Null if the level isn't known.
     */
    fun parse(level: Int, scale: Int, plugged: Int, status: Int): BatteryState? {
        if (level < 0 || scale <= 0) return null
        val percent = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        return BatteryState(percent, pluggedIn = plugged > 0, full = status == BatteryManager.BATTERY_STATUS_FULL)
    }

    fun parse(intent: Intent?): BatteryState? = intent?.let {
        parse(
            level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            plugged = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            status = it.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
        )
    }
}

object GlanceBattery {
    /**
     * The battery, now (the sticky `ACTION_BATTERY_CHANGED`, which needs no permission) and as
     * it changes, for as long as the flow is collected: At a Glance collects it only while home
     * is visible and its battery item is on. A protected broadcast only the system sends, so
     * the receiver isn't exported. If it can't be registered (see #47), it emits null once and
     * nothing more.
     */
    fun changes(context: Context): Flow<BatteryState?> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(runCatching { BatteryRule.parse(intent) }.getOrNull())
            }
        }
        val sticky = runCatching {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        sticky.onFailure { Log.w(TAG, "can't listen for battery changes", it) }
        trySend(runCatching { BatteryRule.parse(sticky.getOrNull()) }.getOrNull())
        awaitClose {
            if (sticky.isSuccess) runCatching { context.unregisterReceiver(receiver) }
        }
    }.distinctUntilChanged()

    /** The system's battery screen (usage), else Battery Saver settings. */
    fun openBatterySettings(context: Context) {
        val usage = Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
        if (!start(context, usage)) start(context, Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS))
    }

    private fun start(context: Context, intent: Intent): Boolean =
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.i(TAG, "can't open $intent: ${it.message}") }
            .isSuccess
}
