package art.calebstew.launcher.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * The home search pill is the drawer's search header, parked. While the drawer is closed it
 * is translated down so that only its header shows, in the pill's spot above the navigation
 * bar; opening pulls the header up to just under the status bar and uncovers the drawer
 * beneath it. Home reserves [SearchPill.HomeReserve] at the bottom for it.
 *
 * Everything here is in the drawer layer's own coordinates (before its translation), and the
 * functions are pure so the geometry can be unit-tested.
 */

/** Dimensions shared by home's reserved space and the drawer's header. */
internal object SearchPill {
    val Height = 52.dp

    /** Home: between the dock and the pill. */
    val GapAbove = 12.dp

    /** Home: between the pill and the navigation bar. */
    val BottomMargin = 16.dp

    /** Drawer: above and below the open header. */
    val OpenPadding = 12.dp

    /** Side insets, parked on home and open in the drawer. */
    val ClosedInset = 20.dp
    val OpenInset = 16.dp

    /** Corner radius of the drawer sheet's top edge while it's being pulled up. */
    val SheetCorner = 28.dp

    /** Height home leaves free at the bottom (above the navigation bar) for the parked pill. */
    val HomeReserve = GapAbove + Height + BottomMargin
}

/**
 * Where the drawer's header sits. [openTopPx] is its top in the drawer when open (status bar
 * plus padding); [travelPx] is how far the drawer is translated down when parked, which is
 * also the drag distance for a full open, so the pill follows the finger 1:1.
 */
data class PillGeometry(val openTopPx: Float, val heightPx: Float, val travelPx: Float) {
    val openBottomPx: Float get() = openTopPx + heightPx
}

internal fun pillGeometry(
    screenHeightPx: Float,
    statusTopPx: Float,
    navBottomPx: Float,
    heightPx: Float,
    openPaddingPx: Float,
    bottomMarginPx: Float,
): PillGeometry {
    val openTop = statusTopPx + openPaddingPx
    val parkedTop = screenHeightPx - navBottomPx - bottomMarginPx - heightPx
    return PillGeometry(openTop, heightPx, travelPx = (parkedTop - openTop).coerceAtLeast(1f))
}

/**
 * Vertical range of the drawer layer that is drawn and hit-tested, as (top, bottom).
 *
 * Closed, that's exactly the header: the pill is tappable and nothing else of the drawer
 * shows or takes touches. As it opens, the top edge rises from the header to the top of the
 * screen (uncovering the status bar area last) and everything below the header is included.
 */
internal fun drawerClip(progress: Float, pill: PillGeometry, layerHeightPx: Float): Pair<Float, Float> {
    val p = progress.coerceIn(0f, 1f)
    val top = pill.openTopPx * (1f - p)
    val bottom = if (p <= 0f) pill.openBottomPx else layerHeightPx
    return top to bottom
}

/** Opacity of the drawer's background sheet: in quickly, so it reads as a sheet under the pill. */
internal fun drawerSheetAlpha(progress: Float): Float = (progress * 3f).coerceIn(0f, 1f)

/** Opacity of everything below the header (tabs, suggestions, grid): a little after the sheet. */
internal fun drawerBodyAlpha(progress: Float): Float = ((progress - 0.08f) / 0.3f).coerceIn(0f, 1f)

internal fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction

/** Clips (and limits hit-testing of) the drawer layer to [drawerClip]. */
internal data class DrawerRevealShape(val progress: Float, val pill: PillGeometry) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val (top, bottom) = drawerClip(progress, pill, size.height)
        return Outline.Rectangle(Rect(0f, top, size.width, bottom))
    }
}
