package art.calebstew.launcher.ui

import android.graphics.Matrix
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val MASK_SIZE = 100

/**
 * The device's adaptive-icon shape (circle, squircle, ...), read from the system mask
 * so outlines match what icons actually look like.
 */
@Composable
fun rememberSystemIconShape(): Shape = remember {
    val mask = AdaptiveIconDrawable(ColorDrawable(), ColorDrawable())
        .apply { setBounds(0, 0, MASK_SIZE, MASK_SIZE) }
        .iconMask
    GenericShape { size, _ ->
        val scaled = android.graphics.Path(mask).apply {
            transform(Matrix().apply { setScale(size.width / MASK_SIZE, size.height / MASK_SIZE) })
        }
        addPath(scaled.asComposePath())
    }
}

/**
 * Where a dragged icon will land: an outline of the icon shape, laid out exactly like an
 * [AppIcon] (same padding, and an invisible label when [showLabel]) so it lines up with
 * the icon that will appear there.
 */
@Composable
fun DropOutline(showLabel: Boolean, modifier: Modifier = Modifier) {
    val shape = rememberSystemIconShape()
    Column(modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(IconSize)
                .background(Color.White.copy(alpha = 0.18f), shape)
                .border(2.dp, Color.White.copy(alpha = 0.9f), shape),
        )
        if (showLabel) {
            Spacer(Modifier.height(6.dp))
            // Same text metrics as the real label, so the outline sits at the icon's height.
            Text(" ", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), maxLines = 1)
        }
    }
}
