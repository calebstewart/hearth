package art.calebstew.launcher.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Density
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

/**
 * On home in portrait, icons shrink down to this to keep their labels; in shorter cells the
 * label goes instead, and the icon fits the cell alone (#109).
 */
internal val MinLabelledIconSize = 40.dp

/** How far below an icon its label reaches ([LabelHeight]), at [density]'s font scale. */
internal fun labelHeight(density: Density): Dp = IconLabelGap + with(density) { IconLabelLineHeight.toDp() }

/** How an icon is drawn in a cell: its size, and whether its label shows. */
internal data class IconFit(val size: Dp, val showLabel: Boolean)

/**
 * The largest icon (up to [maxSize], the icon size setting, #125) that fits a [cellW] x
 * [cellH] cell, with a label [labelHeight] tall under it. The label shows if the icon above it
 * can still be at least [minLabelled] (never more than [maxSize]); otherwise it goes, and the
 * icon fits the cell alone. Narrow cells shrink the icon but keep the label (it ellipsizes).
 *
 * Home in portrait shrinks icons down to [MinLabelledIconSize] before dropping labels. In
 * landscape ([minLabelled] = [maxSize]) labels go as soon as a full-size icon and its label
 * don't fit, as Launcher3 drops workspace labels in landscape on phones.
 *
 * With [labels] off ("App names on home screen", #113) no label is laid out and the icon fits
 * the cell alone. It is still capped at [maxSize]: as on Pixel, hiding names doesn't make
 * icons bigger, it only keeps short cells from shrinking them for a label.
 */
internal fun fitIcon(
    cellW: Dp,
    cellH: Dp,
    labelHeight: Dp = LabelHeight,
    minLabelled: Dp = MinLabelledIconSize,
    labels: Boolean = true,
    maxSize: Dp = IconSize,
): IconFit {
    val padded = IconPadding * 2
    val labelled = labels && cellH - padded - labelHeight >= minLabelled.coerceAtMost(maxSize)
    val height = if (labelled) cellH - padded - labelHeight else cellH - padded
    val size = minOf(maxSize, height, cellW - padded).coerceAtLeast(MinIconSize)
    return IconFit(size, labelled)
}

/** An icon in a cell [cellW] wide, whose height isn't limited: as big as fits, up to [maxSize]. */
internal fun fitIconWidth(cellW: Dp, maxSize: Dp = IconSize): Dp = minOf(maxSize, cellW - IconPadding * 2).coerceAtLeast(MinIconSize)

/** An unlabelled dock icon in a slot [slotW] wide: as big as fits, up to [maxSize]. The dock's row is as tall as its icons. */
internal fun fitDockIcon(slotW: Dp, maxSize: Dp = IconSize): Dp = fitIconWidth(slotW, maxSize)

/**
 * A drawer icon in a column [columnW] wide, with the icon size setting [preset]. Up to Medium
 * ([IconSize]) it is the preset, as before #125: drawer icons have no side padding and were
 * never shrunk to their column. Larger presets shrink to the column, but not below Medium.
 */
internal fun fitDrawerIcon(columnW: Dp, preset: Dp): Dp =
    fitIconWidth(columnW, preset).coerceAtLeast(minOf(preset, IconSize))
