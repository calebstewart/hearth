package art.calebstew.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.data.glance.WeatherCondition
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A simple drawn weather symbol, white with a soft shadow to read on any wallpaper like the
 * home-screen text. Drawn rather than bundled so it stays one colour and needs no assets.
 */
@Composable
fun WeatherGlyph(condition: WeatherCondition, isDay: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        Glyph(condition, isDay, OnWallpaperShadow.color, Modifier.matchParentSize().offset(y = 0.5.dp).blur(1.5.dp))
        Glyph(condition, isDay, Color.White, Modifier.matchParentSize())
    }
}

/** The same symbol in one [color] without the shadow, for use on a surface (the forecast sheet). */
@Composable
fun WeatherGlyph(condition: WeatherCondition, isDay: Boolean, color: Color, modifier: Modifier = Modifier) {
    Glyph(condition, isDay, color, modifier)
}

@Composable
private fun Glyph(condition: WeatherCondition, isDay: Boolean, color: Color, modifier: Modifier) {
    // Offscreen so BlendMode.Clear can cut a gap between a cloud and what's behind it.
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        // Everything below is drawn on a 24 x 24 grid, like a Material icon.
        scale(size.minDimension / GRID, pivot = Offset.Zero) {
            when (condition) {
                WeatherCondition.Clear -> sunOrMoon(isDay, Offset(12f, 12f), 4.5f, color)
                WeatherCondition.PartlyCloudy -> {
                    sunOrMoon(isDay, Offset(8.5f, 8.5f), 3.5f, color)
                    cloud(0.75f, Offset(5f, 5f), color)
                }
                WeatherCondition.Cloudy -> cloud(1f, Offset(-1f, -0.75f), color)
                WeatherCondition.Fog -> {
                    line(color, 4f, 8f, 20f, 8f)
                    line(color, 6f, 12f, 18f, 12f)
                    line(color, 4f, 16f, 20f, 16f)
                }
                WeatherCondition.Drizzle -> {
                    cloud(SMALL, SMALL_AT, color)
                    line(color, 8.5f, 17.5f, 8f, 19f)
                    line(color, 12.5f, 19.5f, 12f, 21f)
                    line(color, 16.5f, 17.5f, 16f, 19f)
                }
                WeatherCondition.Rain -> {
                    cloud(SMALL, SMALL_AT, color)
                    line(color, 8.5f, 17f, 7.5f, 21f)
                    line(color, 12.5f, 17f, 11.5f, 21f)
                    line(color, 16.5f, 17f, 15.5f, 21f)
                }
                WeatherCondition.Snow -> {
                    cloud(SMALL, SMALL_AT, color)
                    listOf(8f to 18f, 12f to 18f, 16f to 18f, 10f to 21.5f, 14f to 21.5f).forEach { (x, y) ->
                        drawCircle(color, 1.2f, Offset(x, y))
                    }
                }
                WeatherCondition.Thunderstorm -> {
                    cloud(SMALL, SMALL_AT, color)
                    val bolt = Path().apply {
                        moveTo(13.5f, 15f)
                        lineTo(9.5f, 19.5f)
                        lineTo(12f, 19.5f)
                        lineTo(10.5f, 23f)
                        lineTo(15f, 18f)
                        lineTo(12.5f, 18f)
                        lineTo(14.5f, 15f)
                        close()
                    }
                    drawPath(bolt, color)
                }
            }
        }
    }
}

private const val GRID = 24f
private const val SMALL = 0.85f
private val SMALL_AT = Offset(1f, -1.5f)
private const val STROKE = 1.8f
private const val GAP = 1.6f

private fun DrawScope.line(color: Color, x1: Float, y1: Float, x2: Float, y2: Float) =
    drawLine(color, Offset(x1, y1), Offset(x2, y2), strokeWidth = STROKE, cap = StrokeCap.Round)

private fun DrawScope.sunOrMoon(isDay: Boolean, center: Offset, radius: Float, color: Color) {
    if (isDay) {
        drawCircle(color, radius, center)
        repeat(RAYS) { i ->
            val a = i * 2 * PI / RAYS
            val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
            drawLine(
                color,
                center + dir * (radius + 2f),
                center + dir * (radius + 3.5f),
                strokeWidth = STROKE * radius / 4.5f,
                cap = StrokeCap.Round,
            )
        }
    } else {
        // A crescent: a disc with an offset disc taken out of it.
        val r = radius * 1.5f
        val moon = Path().apply {
            op(
                Path().apply { addOval(Rect(center, r)) },
                Path().apply { addOval(Rect(center + Offset(r * 0.5f, -r * 0.45f), r * 0.85f)) },
                PathOperation.Difference,
            )
        }
        drawPath(moon, color)
    }
}

/** A cloud, scaled by [s] and moved by [at], with a clear gap around it to separate it from a sun. */
private fun DrawScope.cloud(s: Float, at: Offset, color: Color) {
    fun circle(x: Float, y: Float, r: Float) = Path().apply { addOval(Rect(Offset(x * s, y * s) + at, r * s)) }
    val shape = Path().apply {
        op(circle(8.5f, 15f, 4f), circle(14f, 12f, 5.5f), PathOperation.Union)
        op(this, circle(18f, 15.5f, 3.5f), PathOperation.Union)
        op(this, Path().apply { addRect(Rect(Offset(8.5f * s, 15f * s) + at, Offset(18f * s, 19f * s) + at)) }, PathOperation.Union)
    }
    drawPath(shape, Color.Black, style = Stroke(width = GAP * 2), blendMode = BlendMode.Clear)
    drawPath(shape, color)
}

private const val RAYS = 8
