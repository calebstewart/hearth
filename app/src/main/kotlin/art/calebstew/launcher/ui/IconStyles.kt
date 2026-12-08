package art.calebstew.launcher.ui

import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.IconShape
import art.calebstew.launcher.data.IconStyle
import art.calebstew.launcher.data.LauncherSettings

/** The icon style for this screen: shape and theming from settings, colours from the theme. */
val LocalIconStyle = staticCompositionLocalOf<IconStyle> { error("No IconStyle provided") }

/**
 * Resolve the current [IconStyle]. Recomputed when the settings change, and when the
 * configuration does (dark mode, or new wallpaper colours, which recreate the activity).
 */
@Composable
fun rememberIconStyle(settings: LauncherSettings): IconStyle {
    val shape by settings.iconShape.collectAsStateWithLifecycle()
    val themed by settings.themedIcons.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(shape, themed, configuration) { IconStyle.from(context, shape, themed) }
}

/** A Compose [Shape] for an [IconShape] (assumes a square layout). */
fun IconShape.toComposeShape(): Shape = GenericShape { size, _ ->
    addPath(path(size.width).asComposePath())
}
