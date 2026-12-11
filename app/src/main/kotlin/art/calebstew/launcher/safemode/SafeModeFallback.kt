package art.calebstew.launcher.safemode

import android.app.Activity
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import art.calebstew.launcher.R

/**
 * What home shows when [SafeModeScreen] itself keeps crashing: plain platform views, no
 * Compose, no app list or layout reset. Just enough to switch to another home app, try home
 * again, or share the crash. Shown until a normal start gets through its start-up window.
 */
object SafeModeFallback {
    fun view(activity: Activity): View {
        val padding = dp(activity, 24)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        column.addView(text(activity, R.string.safe_mode_title, 24f))
        column.addView(text(activity, R.string.safe_mode_fallback_explanation, 16f))
        column.addView(button(activity, R.string.safe_mode_choose_home) { chooseHome(activity) })
        column.addView(button(activity, R.string.safe_mode_try_again) { tryAgain(activity) })
        column.addView(button(activity, R.string.safe_mode_share_crash) { shareCrash(activity) })
        return ScrollView(activity).apply {
            setBackgroundColor(Color.BLACK)
            // Home is edge to edge: keep the content clear of the system bars.
            fitsSystemWindows = true
            addView(column)
        }
    }

    private fun text(activity: Activity, @StringRes text: Int, sizeSp: Float) = TextView(activity).apply {
        setText(text)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setPadding(0, 0, 0, dp(activity, 12))
    }

    private fun button(activity: Activity, @StringRes label: Int, onClick: () -> Unit) = Button(activity).apply {
        setText(label)
        setOnClickListener { onClick() }
    }

    private fun dp(activity: Activity, value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
}
