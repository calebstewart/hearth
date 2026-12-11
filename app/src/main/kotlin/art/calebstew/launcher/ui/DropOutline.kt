package art.calebstew.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Where a dragged icon will land: an outline of the icon shape, laid out exactly like an
 * [AppIcon] (same padding, and an invisible label when [showLabel]) so it lines up with
 * the icon that will appear there.
 */
@Composable
fun DropOutline(showLabel: Boolean, modifier: Modifier = Modifier, iconSize: Dp = LocalIconSize.current) {
    val style = LocalIconStyle.current
    val shape = remember(style.shape) { style.shape.toComposeShape() }
    Column(modifier.padding(vertical = IconPadding), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(iconSize)
                .background(Color.White.copy(alpha = 0.18f), shape)
                .border(2.dp, Color.White.copy(alpha = 0.9f), shape),
        )
        if (showLabel) {
            Spacer(Modifier.height(IconLabelGap))
            // Same text metrics as the real label, so the outline sits at the icon's height.
            Text(" ", style = MaterialTheme.typography.bodySmall.copy(fontSize = IconLabelFontSize, lineHeight = IconLabelLineHeight), maxLines = 1)
        }
    }
}
