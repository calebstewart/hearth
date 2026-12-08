package art.calebstew.launcher.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.notifications.dotColor

/**
 * Pixel's notification dot: a circle at the icon's top-right, in a lightened version of the
 * icon's dominant colour, with a faint shadow. Scales in and out. Fills the icon's bounds.
 */
@Composable
fun NotificationDot(visible: Boolean, icon: ImageBitmap, modifier: Modifier = Modifier) {
    // Only sampled once a dot is actually drawn, then kept for this bitmap.
    val color = remember(icon) {
        lazy {
            val pixels = IntArray(icon.width * icon.height).also { icon.readPixels(it) }
            Color(dotColor(pixels, icon.width))
        }
    }
    NotificationDot(visible, { color.value }, modifier)
}

/** A notification dot in [color] (a folder's, which has no single icon to take it from). */
@Composable
fun NotificationDot(visible: Boolean, color: () -> Color, modifier: Modifier = Modifier) {
    val scale by animateFloatAsState(if (visible) 1f else 0f, label = "dot")
    Canvas(modifier) {
        if (scale <= 0f) return@Canvas
        val radius = size.minDimension * DOT_SIZE / 2 * scale
        // On the 45° diagonal of a circular icon, so it hugs the edge of most shapes.
        val center = Offset(size.width * DOT_CENTER, size.height * (1 - DOT_CENTER))
        drawCircle(SHADOW, radius + 0.5.dp.toPx(), center + Offset(0f, 0.5.dp.toPx()))
        drawCircle(color(), radius, center)
    }
}

/** Dot diameter as a fraction of the icon (Launcher3 DotRenderer). */
private const val DOT_SIZE = 0.228f
private const val DOT_CENTER = 0.854f
private val SHADOW = Color.Black.copy(alpha = 0.25f)
