package art.calebstew.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * The moments home gives haptic feedback for (#128), each with one feedback type so the same
 * kind of moment always feels the same ([feedbackType]).
 */
enum class HapticEvent {
    /** Something was long-pressed: an icon's menu or a drag is about to start. */
    LongPress,

    /** A dragged item landed: on a cell, in a folder, or on a drop target at the top. */
    Drop,

    /** A dragged item moved onto a drop target at the top (Remove, App info, Uninstall). */
    TargetHover,

    /** A dragged icon held over another long enough that letting go makes (or adds to) a folder. */
    FolderArmed,

    /** Items on the page started moving aside for a dragged item (reflow). */
    ReflowStart,

    /** A swipe up from home passed the point where letting go opens the drawer. */
    DrawerThreshold,

    /** The home pager came to rest on another page. */
    PageSnap,

    /** A notification in an app's menu was swiped away. */
    SwipeDismiss,
}

/** The feedback each [HapticEvent] gives. */
internal fun HapticEvent.feedbackType(): HapticFeedbackType = when (this) {
    HapticEvent.LongPress -> HapticFeedbackType.LongPress
    HapticEvent.Drop -> HapticFeedbackType.GestureEnd
    HapticEvent.TargetHover, HapticEvent.FolderArmed, HapticEvent.ReflowStart -> HapticFeedbackType.SegmentTick
    HapticEvent.DrawerThreshold, HapticEvent.SwipeDismiss -> HapticFeedbackType.GestureThresholdActivate
    HapticEvent.PageSnap -> HapticFeedbackType.SegmentFrequentTick
}

/**
 * Home's haptics: [perform] gives the feedback for a [HapticEvent]. It goes through Compose's
 * [HapticFeedback], i.e. the view's `performHapticFeedback`, so the system's *Touch feedback*
 * setting is respected (off means none). Never throws: haptics aren't worth a crash.
 */
@Stable
class LauncherHaptics internal constructor(private val feedback: HapticFeedback) {
    fun perform(event: HapticEvent) {
        runCatching { feedback.performHapticFeedback(event.feedbackType()) }
    }
}

@Composable
fun rememberLauncherHaptics(): LauncherHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { LauncherHaptics(feedback) }
}
