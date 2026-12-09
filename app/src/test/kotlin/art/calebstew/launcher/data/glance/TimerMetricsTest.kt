package art.calebstew.launcher.data.glance

import android.app.Notification
import android.os.Bundle
import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Reading `Notification.MetricStyle` extras, with fixtures built from Google Clock's timer
 * notification on Android 17 (#79):
 * `android.metrics=[Bundle[{label=6h Timer, value=Bundle[{zeroElapsedRealtime=315618420,
 * format=2, _type=1, countDown=true}], semanticStyle=0}]]`.
 */
@RunWith(RobolectricTestRunner::class)
class TimerMetricsTest {
    private fun value(zero: Long? = 315_618_420L, countDown: Boolean? = true, type: Int? = 1) = Bundle().apply {
        zero?.let { putLong("zeroElapsedRealtime", it) }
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
}
