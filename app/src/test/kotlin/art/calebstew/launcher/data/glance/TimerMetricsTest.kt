package art.calebstew.launcher.data.glance

import android.app.Notification
import android.os.Bundle
import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Reading `Notification.MetricStyle` extras, with fixtures built from Google Clock's timer
 * notification on Android 17 (#79):
 * `android.metrics=[Bundle[{label=6h Timer, value=Bundle[{zeroElapsedRealtime=315618420,
 * format=2, _type=1, countDown=true}], semanticStyle=0}]]`, and paused (#168):
 * `android.metrics=[Bundle[{label=Timer paused, value=Bundle[{format=2, _type=1,
 * countDown=true, pausedDuration=86393238}], semanticStyle=0}]]`.
 */
@RunWith(RobolectricTestRunner::class)
class TimerMetricsTest {
    private fun value(zero: Long? = 315_618_420L, countDown: Boolean? = true, type: Int? = 1, paused: Long? = null) = Bundle().apply {
        zero?.let { putLong("zeroElapsedRealtime", it) }
        paused?.let { putLong("pausedDuration", it) }
        putInt("format", 2)
        type?.let { putInt("_type", it) }
        countDown?.let { putBoolean("countDown", it) }
    }

    private fun metric(label: String? = "6h Timer", value: Bundle? = value()) = Bundle().apply {
        label?.let { putCharSequence("label", it) }
        value?.let { putBundle("value", it) }
        putInt("semanticStyle", 0)
    }

    private fun extras(vararg metrics: Bundle) = Bundle().apply {
        putString("android.template", "android.app.Notification\$MetricStyle")
        putBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        putInt("android.metrics.criticalIndex", 0)
        putParcelableArrayList(TimerMetrics.EXTRA_METRICS, arrayListOf(*metrics))
    }

    /** As the listener gets it: marshalled across processes and read back. */
    private fun parcelled(bundle: Bundle): Bundle {
        val p = Parcel.obtain()
        try {
            p.writeBundle(bundle)
            p.setDataPosition(0)
            return p.readBundle(javaClass.classLoader)!!
        } finally {
            p.recycle()
        }
    }

    @Test
    fun `google clock's running timer`() {
        val expected = listOf(TimerMetric("6h Timer", 315_618_420L, countsDown = true))
        assertEquals(expected, TimerMetrics.fromExtras(extras(metric())))
        assertEquals(expected, TimerMetrics.fromExtras(parcelled(extras(metric()))))
    }

    @Test
    fun `several metrics are all read, odd ones skipped`() {
        val metrics = TimerMetrics.fromExtras(
            extras(
                metric("Paused", value(zero = null)), // paused: no zero time
                metric("Steps", Bundle().apply { putInt("_type", 3); putInt("value", 42) }), // a fixed number
                metric(label = null, value = value(zero = 1_000L, countDown = null, type = 99)), // unknown type, no direction
                metric("No value", value = null),
                metric("Bad zero", Bundle().apply { putString("zeroElapsedRealtime", "soon"); putBoolean("countDown", true) }),
                metric("2m Timer", value(zero = 2_000L)),
            ),
        )
        assertEquals(
            listOf(
                TimerMetric(null, 1_000L, countsDown = false),
                TimerMetric("2m Timer", 2_000L, countsDown = true),
            ),
            metrics,
        )
    }

    @Test
    fun `missing or mistyped metrics give nothing`() {
        assertEquals(emptyList<TimerMetric>(), TimerMetrics.fromExtras(null))
        assertEquals(emptyList<TimerMetric>(), TimerMetrics.fromExtras(Bundle()))
        assertEquals(emptyList<TimerMetric>(), TimerMetrics.fromExtras(Bundle().apply { putString(TimerMetrics.EXTRA_METRICS, "x") }))
        assertEquals(
            emptyList<TimerMetric>(),
            TimerMetrics.fromExtras(Bundle().apply { putStringArrayList(TimerMetrics.EXTRA_METRICS, arrayListOf("a")) }),
        )
        assertEquals(emptyList<TimerMetric>(), TimerMetrics.fromExtras(extras()))
    }

    @Test
    fun `read takes a notification and ignores ones without metrics`() {
        val context = RuntimeEnvironment.getApplication()
        val withMetrics = Notification().apply { extras = extras(metric()) }
        assertEquals(listOf(TimerMetric("6h Timer", 315_618_420L, true)), TimerMetrics.read(context, withMetrics))
        assertEquals(emptyList<TimerMetric>(), TimerMetrics.read(context, Notification()))
    }

    @Test
    fun `the captured notification is a running timer ending six hours on`() {
        val elapsedAtPost = 294_045_816L // posttimeElapsedMs in the capture
        val wallNow = 1_796_776_649_540L
        val n = TimerNotification(
            packageName = "com.google.android.deskclock",
            category = null,
            ongoing = true,
            groupSummary = false,
            showsChronometer = false,
            chronometerCountsDown = false,
            whenMillis = wallNow,
            metrics = TimerMetrics.fromExtras(parcelled(extras(metric()))),
        )
        assertEquals(wallNow + (315_618_420L - elapsedAtPost), TimerDetection.endsAt(n, wallNow, elapsedAtPost))
    }

    /** The capture's paused timer (#168): no zero time, the time left in pausedDuration. */
    private fun pausedMetric() = metric("Timer paused", value(zero = null, paused = 86_393_238L))

    private fun clockNotification(metrics: List<TimerMetric>, whenMillis: Long) = TimerNotification(
        packageName = "com.google.android.deskclock",
        category = null,
        ongoing = true,
        groupSummary = false,
        showsChronometer = false,
        chronometerCountsDown = false,
        whenMillis = whenMillis,
        metrics = metrics,
    )

    @Test
    fun `google clock's paused timer`() {
        val expected = listOf(TimerMetric("Timer paused", zeroElapsedRealtime = null, countsDown = true, pausedMillis = 86_393_238L))
        assertEquals(expected, TimerMetrics.fromExtras(extras(pausedMetric())))
        assertEquals(expected, TimerMetrics.fromExtras(parcelled(extras(pausedMetric()))))
        val context = RuntimeEnvironment.getApplication()
        assertEquals(expected, TimerMetrics.read(context, Notification().apply { extras = extras(pausedMetric()) }))
    }

    @Test
    fun `a paused stopwatch is read, a mistyped paused duration isn't`() {
        val metrics = TimerMetrics.fromExtras(
            extras(
                metric("Stopwatch", value(zero = null, countDown = false, paused = 5_000L)),
                metric("Bad", Bundle().apply { putString("pausedDuration", "a while"); putBoolean("countDown", true) }),
            ),
        )
        assertEquals(listOf(TimerMetric("Stopwatch", null, countsDown = false, pausedMillis = 5_000L)), metrics)
    }

    @Test
    fun `the captured paused notification is a paused timer with 23 59 54 left`() {
        val now = 1_797_181_600_000L
        val elapsed = 300_000_000L
        val n = clockNotification(TimerMetrics.fromExtras(parcelled(extras(pausedMetric()))), whenMillis = 1_797_181_560_243L)
        assertNull(TimerDetection.endsAt(n, now, elapsed))
        assertEquals(TimerState.Paused(86_393_238L), TimerDetection.state(n, now, elapsed))
        assertEquals(Countdown(23, 59, 54), Countdown.of(86_393_238L))
    }

    @Test
    fun `the running fixture outranks the paused one in the same notification`() {
        val elapsedAtPost = 294_045_816L
        val wallNow = 1_796_776_649_540L
        val n = clockNotification(TimerMetrics.fromExtras(parcelled(extras(pausedMetric(), metric()))), whenMillis = wallNow)
        assertEquals(TimerState.Running(wallNow + (315_618_420L - elapsedAtPost)), TimerDetection.state(n, wallNow, elapsedAtPost))
    }
}
