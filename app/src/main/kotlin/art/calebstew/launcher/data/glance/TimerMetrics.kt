package art.calebstew.launcher.data.glance

import android.app.Notification
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.os.BundleCompat

private const val TAG = "TimerMetrics"

/**
 * Reads the time metrics of a `Notification.MetricStyle` notification, the Android 17 style
 * Google Clock uses for its timers (#79): no chronometer, but a list of metrics such
 * as `Notification.Metric(TimeDifference.forTimer(zeroElapsedRealtime, FORMAT_CHRONOMETER),
 * "6h Timer")`, or while paused `TimeDifference.forPausedTimer(timeLeft, FORMAT_CHRONOMETER)`
 * labelled "Timer paused" (#168).
 *
 * On Android 17+ this goes through the public API (`Notification.Builder.recoverBuilder`,
 * `MetricStyle.getMetrics`, `TimeDifference`). If that fails, or on older versions (where
 * AndroidX's `NotificationCompat.MetricStyle` may still write the extras), it falls back to
 * the extras layout seen on a real device, which is not public API:
 *
 * ```
 * android.metrics = ArrayList<Bundle> [
 *   { label="6h Timer", semanticStyle=0,
 *     value={ _type=1, zeroElapsedRealtime=315618420L, countDown=true, format=2 } } ]
 *
 * android.metrics = ArrayList<Bundle> [ // paused: the time left, no zero time
 *   { label="Timer paused", semanticStyle=0,
 *     value={ _type=1, pausedDuration=86393238L, countDown=true, format=2 } } ]
 * ```
 *
 * Everything is read defensively (no casts that can throw, unknown keys and `_type`s
 * ignored), and nothing thrown here escapes: a bad notification gives no metrics.
 */
object TimerMetrics {
    /** `Notification.EXTRA_METRICS` (hidden). */
    const val EXTRA_METRICS = "android.metrics"
    private const val KEY_LABEL = "label"
    private const val KEY_VALUE = "value"
    private const val KEY_ZERO_ELAPSED_REALTIME = "zeroElapsedRealtime"
    private const val KEY_COUNT_DOWN = "countDown"
    private const val KEY_PAUSED_DURATION = "pausedDuration"

    /** The time metrics of [n]; empty when it has none or they can't be read. */
    fun read(context: Context, n: Notification): List<TimerMetric> {
        val extras: Bundle = n.extras ?: return emptyList()
        // Only MetricStyle notifications have this key; skip the rest cheaply.
        if (!runCatching { extras.containsKey(EXTRA_METRICS) }.getOrDefault(false)) return emptyList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            runCatching { fromStyle(context, n) }
                .onFailure { Log.w(TAG, "can't read MetricStyle, reading extras", it) }
                .getOrNull()
                ?.let { return it }
        }
        return fromExtras(extras)
    }

    /**
     * The public API: null if the notification doesn't restore to a `MetricStyle` (then the
     * extras are read instead).
     */
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    private fun fromStyle(context: Context, n: Notification): List<TimerMetric>? {
        val style = Notification.Builder.recoverBuilder(context, n).style as? Notification.MetricStyle ?: return null
        return style.metrics.orEmpty().mapNotNull { metric ->
            val value = metric?.value as? Notification.Metric.TimeDifference ?: return@mapNotNull null
            val label = metric.label?.toString()
            // A timer set with forTimer(Instant) may only have a wall-clock zero time: move it
            // onto the elapsedRealtime clock. Both null while paused (only a paused duration).
            val zero = value.zeroElapsedRealtime
                ?: value.zeroTime?.let { it.toEpochMilli() - System.currentTimeMillis() + SystemClock.elapsedRealtime() }
            if (zero != null) return@mapNotNull TimerMetric(label, zero, countsDown = value.isTimer)
            val paused = value.pausedDuration?.toMillis() ?: return@mapNotNull null
            TimerMetric(label, zeroElapsedRealtime = null, countsDown = value.isTimer, pausedMillis = paused)
        }
    }

    /** The extras layout (see the class comment). Each metric is read on its own. */
    fun fromExtras(extras: Bundle?): List<TimerMetric> {
        if (extras == null) return emptyList()
        // As List<*>: the items are checked one by one, a stray non-Bundle must not throw.
        val list: List<*> = runCatching { BundleCompat.getParcelableArrayList(extras, EXTRA_METRICS, Bundle::class.java) }
            .onFailure { Log.w(TAG, "can't read $EXTRA_METRICS", it) }
            .getOrNull() ?: return emptyList()
        return list.mapNotNull { metric -> runCatching { fromMetricBundle(metric as? Bundle) }.getOrNull() }
    }

    private fun fromMetricBundle(metric: Bundle?): TimerMetric? {
        if (metric == null) return null
        val value = BundleCompat.getParcelable(metric, KEY_VALUE, Bundle::class.java) ?: return null
        // A time difference has a zero time while it runs, a paused duration while paused;
        // other value types (fixed numbers, text, dates) have neither. `_type` isn't checked:
        // its numbering isn't public.
        val label = metric.getCharSequence(KEY_LABEL)?.toString()
        val countsDown = value.getBoolean(KEY_COUNT_DOWN, false)
        if (value.containsKey(KEY_ZERO_ELAPSED_REALTIME)) {
            val zero = value.getLong(KEY_ZERO_ELAPSED_REALTIME, Long.MIN_VALUE) // MIN_VALUE if not a Long
            if (zero == Long.MIN_VALUE) return null
            return TimerMetric(label, zero, countsDown)
        }
        if (value.containsKey(KEY_PAUSED_DURATION)) {
            val paused = value.getLong(KEY_PAUSED_DURATION, Long.MIN_VALUE)
            if (paused == Long.MIN_VALUE) return null
            return TimerMetric(label, zeroElapsedRealtime = null, countsDown = countsDown, pausedMillis = paused)
        }
        return null
    }
}
