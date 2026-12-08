package art.calebstew.launcher.data

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import art.calebstew.launcher.R
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** Icon outline. [System] uses the device's adaptive-icon mask. */
enum class IconShape(@StringRes val label: Int) {
    System(R.string.icon_shape_system),
    Circle(R.string.icon_shape_circle),
    Squircle(R.string.icon_shape_squircle),
    RoundedSquare(R.string.icon_shape_rounded_square),
    ;

    /** Outline of an icon [size] px square, in pixel coordinates. */
    fun path(size: Float): Path = when (this) {
        System -> systemMask(size)
        Circle -> Path().apply { addCircle(size / 2, size / 2, size / 2, Path.Direction.CW) }
        Squircle -> superellipse(size, exponent = 4.0)
        RoundedSquare -> Path().apply {
            val r = size * 0.24f
            addRoundRect(0f, 0f, size, size, r, r, Path.Direction.CW)
        }
    }

    private companion object {
        const val MASK_SIZE = 100f

        // The system mask is defined in a 100x100 space; build it once and scale per use.
        val systemMaskPath: Path by lazy {
            AdaptiveIconDrawable(ColorDrawable(), ColorDrawable())
                .apply { setBounds(0, 0, MASK_SIZE.toInt(), MASK_SIZE.toInt()) }
                .iconMask
        }

        fun systemMask(size: Float) = Path(systemMaskPath).apply {
            transform(Matrix().apply { setScale(size / MASK_SIZE, size / MASK_SIZE) })
        }

        /** |x|^n + |y|^n = 1, sampled finely enough to look smooth at launcher sizes. */
        fun superellipse(size: Float, exponent: Double): Path {
            val r = size / 2
            val steps = 128
            return Path().apply {
                for (i in 0..steps) {
                    val t = 2 * Math.PI * i / steps
                    val c = cos(t)
                    val s = sin(t)
                    val x = r + r * (sign(c) * abs(c).pow(2 / exponent)).toFloat()
                    val y = r + r * (sign(s) * abs(s).pow(2 / exponent)).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }
    }
}

/**
 * How icons are drawn. Colours are resolved from the current theme, so they're part of the
 * cache key. A wallpaper-colour or dark-mode change then yields a new style, and icons
 * re-render instead of showing stale colours.
 */
data class IconStyle(
    val shape: IconShape,
    val themed: Boolean,
    val themedBackground: Int,
    val themedForeground: Int,
) {
    companion object {
        /** Pixel's themed-icon colours (Launcher3 ThemedIconDrawable). */
        fun from(context: Context, shape: IconShape, themed: Boolean): IconStyle {
            val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val bg = if (dark) android.R.color.system_neutral1_800 else android.R.color.system_accent1_100
            val fg = if (dark) android.R.color.system_accent1_100 else android.R.color.system_neutral2_700
            return IconStyle(shape, themed, context.getColor(bg), context.getColor(fg))
        }
    }
}

/**
 * Renders launcher icons to bitmaps:
 *  - adaptive icons: background and foreground layers clipped to the chosen shape;
 *  - themed: the monochrome layer tinted on the theme background (if the app has one);
 *  - legacy (non-adaptive) icons: shrunk onto a white (or theme) shape so the set matches;
 *  - work-profile apps get the system badge on top.
 */
class IconRenderer(private val context: Context) {
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    fun render(icon: Drawable, user: UserHandle, sizePx: Int, style: IconStyle): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val size = sizePx.toFloat()
        val mono = if (style.themed) monochromeOf(icon) else null

        when {
            mono != null -> {
                canvas.drawColor(style.themedBackground)
                drawLayer(canvas, mono.mutate().apply { setTint(style.themedForeground) }, sizePx)
            }
            icon is AdaptiveIconDrawable -> {
                icon.background?.let { drawLayer(canvas, it, sizePx) }
                icon.foreground?.let { drawLayer(canvas, it, sizePx) }
            }
            else -> {
                canvas.drawColor(if (style.themed) style.themedBackground else Color.WHITE)
                val inset = (size * (1 - LEGACY_SCALE) / 2).toInt()
                icon.setBounds(inset, inset, sizePx - inset, sizePx - inset)
                icon.draw(canvas)
            }
        }

        // Clip to the shape with anti-aliased edges: clear everything outside the outline.
        // (Canvas.clipPath is aliased on software canvases.)
        val outside = style.shape.path(size).apply { fillType = Path.FillType.INVERSE_WINDING }
        canvas.drawPath(outside, maskPaint)

        return if (user == Process.myUserHandle()) bitmap else badge(bitmap, user, sizePx)
    }

    private fun monochromeOf(icon: Drawable): Drawable? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && icon is AdaptiveIconDrawable) icon.monochrome else null

    /** Adaptive layers are 108dp with a 72dp visible area: draw them 1.5x, centred. */
    private fun drawLayer(canvas: Canvas, layer: Drawable, sizePx: Int) {
        val extra = sizePx / 4
        layer.setBounds(-extra, -extra, sizePx + extra, sizePx + extra)
        layer.draw(canvas)
    }

    private fun badge(bitmap: Bitmap, user: UserHandle, sizePx: Int): Bitmap =
        context.packageManager
            .getUserBadgedIcon(bitmap.toDrawable(context.resources), user)
            .toBitmap(sizePx, sizePx)

    private companion object {
        /** Legacy icons are shrunk to fit comfortably inside any of the shapes. */
        const val LEGACY_SCALE = 0.7f
    }
}
