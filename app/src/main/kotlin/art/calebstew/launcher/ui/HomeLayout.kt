package art.calebstew.launcher.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Layout pieces shared by home's portrait and landscape layouts and the drawer.
 *
 * Home only rotates when "Allow home screen rotation" is on (or on a large screen). Then a
 * navigation bar or display cutout can sit at the side, so home, its dock and the drawer
 * (whose header is home's search pill, parked) all keep clear of the same [SideInsets]:
 * home's reserved pill space and the drawer's header are then centred in the same span,
 * and the parked pill stays over its spot.
 */

/** Side insets that home and the drawer both keep clear of (zero in portrait on phones). */
internal val SideInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

/**
 * Home's padding: the status bar on top, the navigation bar below (above the space reserved
 * for the pill), and [SideInsets]. Top and bottom must match what [pillGeometry] is given.
 */
internal val HomeInsets: WindowInsets
    @Composable get() = WindowInsets.statusBars.only(WindowInsetsSides.Top)
        .union(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
        .union(SideInsets)

/** Share of home's width given to At a Glance and the dock in landscape; the grid gets the rest. */
internal const val LANDSCAPE_SIDE_FRACTION = 0.36f

/** Padding above and below an icon in its cell, as in [AppIcon]. */
internal val IconPadding = 6.dp

/** The gap between an icon and its label ([IconLabel]). */
internal val IconLabelGap = 6.dp

/** An icon label's text size ([IconLabel]). */
internal val IconLabelFontSize = 12.sp

/** An icon label's line height ([IconLabel]): with [IconLabelGap], how far below the icon its label reaches. */
internal val IconLabelLineHeight = 16.sp

/**
 * A label and the gap above it ([IconLabelGap] and one [IconLabelLineHeight] line), in dp:
 * exact at the default font scale, approximate at larger ones. For fitting icons into cells.
 */
internal val LabelHeight = IconLabelGap + IconLabelLineHeight.value.dp

/** Icons never shrink below this, even if the cell is smaller. */
internal val MinIconSize = 24.dp

/** How an icon is drawn in a cell: its size, and whether its label shows. */
internal data class IconFit(val size: Dp, val showLabel: Boolean)

/**
 * The largest icon (up to [IconSize]) that fits a [cellW] x [cellH] cell. The label shows only
 * if there's room for it under a full-size icon; otherwise the icon shrinks to fit alone, as
 * Launcher3 drops workspace labels in landscape on phones.
 */
internal fun fitIcon(cellW: Dp, cellH: Dp): IconFit {
    val padded = IconPadding * 2
    val labelled = cellH >= IconSize + padded + LabelHeight
    val height = if (labelled) cellH - padded - LabelHeight else cellH - padded
    val size = minOf(IconSize, height, cellW - padded).coerceAtLeast(MinIconSize)
    return IconFit(size, labelled)
}
