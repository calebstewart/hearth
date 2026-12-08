package art.calebstew.launcher.notifications

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Notification-dot colour from an icon's pixels (ARGB ints, row-major, [width] wide), the
 * way Launcher3 does it: find the icon's dominant hue, then lighten it with a 54% white scrim
 * so the dot reads as a softer version of the icon's colour. Pure, for unit tests.
 */
fun dotColor(pixels: IntArray, width: Int): Int = muted(dominantColor(pixels, width), WHITE_SCRIM)

/**
 * Launcher3's ColorExtractor.findDominantColorByHue: sample about [SAMPLES]² pixels, score
 * each hue by saturation × value, then pick the most-scored colour within the winning hue.
 * Mostly transparent pixels are ignored. Grey icons (no saturated pixels) give grey.
 */
fun dominantColor(pixels: IntArray, width: Int): Int {
    if (width <= 0 || pixels.isEmpty()) return FALLBACK
    val height = pixels.size / width
    val step = max(1, sqrt(width.toDouble() * height / (SAMPLES * SAMPLES)).roundToInt())

    val hueScores = FloatArray(360)
    val samples = ArrayList<Pair<Int, Float>>() // (rgb, score) of each sampled pixel, with its hue
    val hues = ArrayList<Int>()
    val hsv = FloatArray(3)
    for (y in 0 until height step step) {
        for (x in 0 until width step step) {
            val argb = pixels[y * width + x]
            if ((argb ushr 24) < MIN_ALPHA) continue
            val rgb = argb or OPAQUE
            rgbToHsv(rgb, hsv)
            val hue = hsv[0].toInt().coerceIn(0, 359)
            val score = hsv[1] * hsv[2]
            hueScores[hue] += score
            samples += rgb to score
            hues += hue
        }
    }

    var bestHue = -1
    var bestScore = 0f
    for (h in hueScores.indices) {
        if (hueScores[h] > bestScore) {
            bestScore = hueScores[h]
            bestHue = h
        }
    }
    if (bestHue < 0) return FALLBACK

    val colourScores = HashMap<Int, Float>()
    samples.forEachIndexed { i, (rgb, score) ->
        if (hues[i] == bestHue) colourScores.merge(rgb, score, Float::plus)
    }
    return colourScores.maxBy { it.value }.key
}

/** [color] seen through white at [whiteAlpha] (Launcher3 IconPalette.getMutedColor). */
fun muted(color: Int, whiteAlpha: Float): Int {
    fun mix(c: Int) = (c * (1 - whiteAlpha) + 255 * whiteAlpha).roundToInt().coerceIn(0, 255)
    return OPAQUE or (mix(color shr 16 and 0xFF) shl 16) or (mix(color shr 8 and 0xFF) shl 8) or mix(color and 0xFF)
}

/** android.graphics.Color.colorToHSV, without Android: hue 0..360, saturation and value 0..1. */
internal fun rgbToHsv(rgb: Int, out: FloatArray) {
    val r = (rgb shr 16 and 0xFF) / 255f
    val g = (rgb shr 8 and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val hue = when {
        delta == 0f -> 0f
        maxC == r -> 60 * (((g - b) / delta) % 6)
        maxC == g -> 60 * ((b - r) / delta + 2)
        else -> 60 * ((r - g) / delta + 4)
    }
    out[0] = if (hue < 0) hue + 360 else hue
    out[1] = if (maxC == 0f) 0f else delta / maxC
    out[2] = maxC
}

private const val OPAQUE = 0xFF shl 24
private const val SAMPLES = 20
private const val MIN_ALPHA = 0x80
private const val WHITE_SCRIM = 0.54f
private const val FALLBACK = 0xFF757575.toInt()
