package art.calebstew.launcher

import android.content.pm.ActivityInfo

/**
 * Smallest width (dp) from which home always rotates, as Launcher3 does on tablets and
 * unfolded foldables. Android 16 ignores orientation requests on such screens anyway (for
 * apps targeting it); this covers older versions.
 */
internal const val ROTATING_SMALLEST_WIDTH_DP = 600

/**
 * The orientation home asks for. Phones stay in their natural orientation (portrait)
 * unless "Allow home screen rotation" is on; then, and on large screens, home follows the
 * system's auto-rotate setting.
 */
internal fun homeOrientation(allowRotation: Boolean, smallestWidthDp: Int): Int =
    if (allowRotation || smallestWidthDp >= ROTATING_SMALLEST_WIDTH_DP) {
        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    } else {
        ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
    }
