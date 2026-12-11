package art.calebstew.launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Home's side of coming back from an app (#121): the workspace, dock and At a Glance grow
 * from slightly small and fade in, as Launcher3 does when Quickstep doesn't animate the app
 * into its icon (its workspace reveal). The system's own app-close animation runs over it.
 *
 * Only [progress] changes per frame, and it's read in a graphics layer ([revealScale],
 * [revealAlpha]), so the reveal redraws home without recomposing it. Touches work
 * throughout: the layer's transform applies to hit-testing too.
 */
@Stable
class HomeReveal {
    private val animatable = Animatable(1f)

    /** 0 as the reveal starts, 1 once home is fully shown (also when no reveal runs). */
    val progress: Float get() = animatable.value

    /** How many reveals have started (for tests). */
    var started by mutableIntStateOf(0)
        private set

    /** Starts from small and transparent, and grows to full size. Returns once done or cut short. */
    suspend fun play() {
        started++
        animatable.snapTo(0f)
        animatable.animateTo(1f, tween(REVEAL_MS, easing = Decelerate))
    }

    /** Jumps to the end: something else (the drawer, a drag) takes over home. */
    suspend fun finish() {
        if (animatable.value != 1f || animatable.isRunning) animatable.snapTo(1f)
    }
}

/**
 * Whether home plays its reveal as it becomes visible again after another app (it was
 * stopped, then started; never on a first start, a recreation or in safe mode, which the
 * activity rules out before asking):
 *  - not with animations off: Developer options' *Animator duration scale* at 0, or
 *    *Remove animations* (accessibility), both of which turn animators off;
 *  - not while the drawer, a folder or the widget picker covers home, or something is being
 *    dragged (leaving home normally closes them, so this is a safeguard).
 */
fun shouldRevealHome(animatorDurationScale: Float, animatorsEnabled: Boolean, overlayOpen: Boolean): Boolean =
    animatorsEnabled && animatorDurationScale > 0f && !overlayOpen

/** Home's scale at reveal [progress]: [REVEAL_START_SCALE] to 1. */
fun revealScale(progress: Float): Float = REVEAL_START_SCALE + (1f - REVEAL_START_SCALE) * progress.coerceIn(0f, 1f)

/** Home's opacity at reveal [progress]: 0 to 1. */
fun revealAlpha(progress: Float): Float = progress.coerceIn(0f, 1f)

/** The system's animator duration scale (Developer options), 1 if it can't be read. */
fun animatorDurationScale(context: Context): Float =
    runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)

/** Whether the system runs animators at all ([ValueAnimator.areAnimatorsEnabled]). */
fun animatorsEnabled(): Boolean = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)

/** As Launcher3's workspace reveal: from 92% of full size. */
const val REVEAL_START_SCALE = 0.92f

/** Short, so home is usable at once; the system's close animation runs alongside. */
const val REVEAL_MS = 280

/** DecelerateInterpolator(1.5f), Launcher3's DECELERATE_1_5. */
private val Decelerate = Easing { t -> 1f - (1f - t) * (1f - t) * (1f - t) }
