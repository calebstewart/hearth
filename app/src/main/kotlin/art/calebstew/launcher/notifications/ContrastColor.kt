package art.calebstew.launcher.notifications

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * Colour contrast for an app's notification colour drawn on the menu, adjusted as SystemUI
 * does before tinting a notification's small icon. Pure ARGB ints, for unit tests.
 */

/** The minimum contrast SystemUI keeps for notification colours (WCAG AA for text). */
const val MIN_NOTIFICATION_CONTRAST = 4.5

/** WCAG relative luminance of an ARGB colour's RGB, 0 (black) to 1 (white). */
fun relativeLuminance(argb: Int): Double {
    fun channel(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(argb shr 16 and 0xFF) + 0.7152 * channel(argb shr 8 and 0xFF) + 0.0722 * channel(argb and 0xFF)
}

/** WCAG contrast ratio of two colours' RGB, 1 to 21. */
fun contrastRatio(a: Int, b: Int): Double {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

/**
 * [color] (made opaque) with its HSL lightness changed as little as possible for a contrast of
 * at least [minRatio] against [background]: lighter on a dark background, darker on a light
 * one. Hue and saturation are kept, so the app's colour stays recognisable. If even white or
 * black can't reach [minRatio], that extreme is returned.
 */
fun ensureContrast(color: Int, background: Int, minRatio: Double = MIN_NOTIFICATION_CONTRAST): Int {
    val opaque = color or OPAQUE
    if (contrastRatio(opaque, background) >= minRatio) return opaque
    val (h, s, l) = rgbToHsl(opaque)
    // Towards whichever end contrasts more with the background.
    val lighten = contrastRatio(WHITE, background) >= contrastRatio(BLACK, background)
    val end = if (lighten) 1.0 else 0.0
    val extreme = hslToRgb(h, s, end)
    if (contrastRatio(extreme, background) < minRatio) return extreme
    // Binary search between the colour's lightness (too little contrast) and the end (enough).
    var lo = l
    var hi = end
    repeat(SEARCH_STEPS) {
        val mid = (lo + hi) / 2
        if (contrastRatio(hslToRgb(h, s, mid), background) >= minRatio) hi = mid else lo = mid
    }
    return hslToRgb(h, s, hi)
}

/** Hue 0..360, saturation and lightness 0..1. */
internal fun rgbToHsl(rgb: Int): Triple<Double, Double, Double> {
    val r = (rgb shr 16 and 0xFF) / 255.0
    val g = (rgb shr 8 and 0xFF) / 255.0
    val b = (rgb and 0xFF) / 255.0
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) / 2
    if (delta == 0.0) return Triple(0.0, 0.0, l)
    val s = delta / (1 - abs(2 * l - 1))
    val h = when (maxC) {
        r -> 60 * ((g - b) / delta).mod(6.0)
        g -> 60 * ((b - r) / delta + 2)
        else -> 60 * ((r - g) / delta + 4)
    }
    return Triple(h, s.coerceIn(0.0, 1.0), l)
}

/** Opaque ARGB from hue 0..360, saturation and lightness 0..1. */
internal fun hslToRgb(h: Double, s: Double, l: Double): Int {
    val c = (1 - abs(2 * l - 1)) * s
    val x = c * (1 - abs((h / 60).mod(2.0) - 1))
    val m = l - c / 2
    val (r, g, b) = when {
        h < 60 -> Triple(c, x, 0.0)
        h < 120 -> Triple(x, c, 0.0)
        h < 180 -> Triple(0.0, c, x)
        h < 240 -> Triple(0.0, x, c)
        h < 300 -> Triple(x, 0.0, c)
        else -> Triple(c, 0.0, x)
    }
    fun byte(v: Double) = ((v + m) * 255).roundToInt().coerceIn(0, 255)
    return OPAQUE or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
}

private const val OPAQUE = 0xFF shl 24
private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLACK = 0xFF000000.toInt()
private const val SEARCH_STEPS = 16
