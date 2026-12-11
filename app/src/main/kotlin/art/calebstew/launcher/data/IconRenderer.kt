package art.calebstew.launcher.data

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import art.calebstew.launcher.R
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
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
import kotlin.math.roundToInt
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
 *  - work-profile apps get the system badge on top;
 *  - shortcuts get their app's icon as a small badge in the bottom-end corner ([renderShortcut]).
 */
class IconRenderer(private val context: Context) {
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.argb(0x40, 0, 0, 0) }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    fun render(icon: Drawable, user: UserHandle, sizePx: Int, style: IconStyle): Bitmap {
        val bitmap = shaped(icon, sizePx, style)
        return if (user == Process.myUserHandle()) bitmap else badge(bitmap, user, sizePx)
    }

    /**
     * A deep or pinned shortcut's [icon], shaped and themed like app icons, with its app's
     * icon ([appIcon], rendered the same way) as a badge in the bottom-end corner ([rtl]:
     * bottom-left), as on Pixel. A work shortcut's work badge goes on that app badge, which
     * is what says whose the shortcut is. Without [appIcon], it is rendered like an app icon.
     */
    fun renderShortcut(icon: Drawable, appIcon: Drawable?, user: UserHandle, sizePx: Int, style: IconStyle, rtl: Boolean): Bitmap {
        if (appIcon == null) return render(icon, user, sizePx, style)
        val badge = render(appIcon, user, shortcutBadgeSize(sizePx), style)
        return badgeShortcut(icon, badge, sizePx, style, rtl).also { badge.recycle() }
    }

    /**
     * [renderShortcut] with the app's badge already rendered ([render] at [shortcutBadgeSize],
     * work badge and all), e.g. cached for its app's other shortcuts. [badge] is only read.
     */
    fun badgeShortcut(icon: Drawable, badge: Bitmap, sizePx: Int, style: IconStyle, rtl: Boolean): Bitmap {
        val bitmap = shaped(icon, sizePx, style)
        val badgePx = shortcutBadgeSize(sizePx)
        val left = if (rtl) 0f else (sizePx - badgePx).toFloat()
        val top = (sizePx - badgePx).toFloat()
        val canvas = Canvas(bitmap)
        // A soft shadow under the badge sets it off from the icon below, as in Launcher3.
        runCatching {
            val offset = IntArray(2)
            val blur = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                maskFilter = BlurMaskFilter((badgePx * BADGE_SHADOW_BLUR).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            val shadow = badge.extractAlpha(blur, offset)
            canvas.drawBitmap(shadow, left + offset[0], top + offset[1] + badgePx * BADGE_SHADOW_DROP, shadowPaint)
            shadow.recycle()
        }
        canvas.drawBitmap(badge, left, top, bitmapPaint)
        return bitmap
    }

    /** [icon] in the chosen shape and theme, without any work badge. */
    private fun shaped(icon: Drawable, sizePx: Int, style: IconStyle): Bitmap {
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
        return bitmap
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

    companion object {
        /** Legacy icons are shrunk to fit comfortably inside any of the shapes. */
        private const val LEGACY_SCALE = 0.7f

        /** A shortcut's app badge, as a fraction of the icon's size (about Launcher3's). */
        const val SHORTCUT_BADGE_SCALE = 0.4f

        /** The badge's shadow: blur radius and downward offset, as fractions of the badge's size. */
        private const val BADGE_SHADOW_BLUR = 0.06f
        private const val BADGE_SHADOW_DROP = 0.03f

        /** Side of a shortcut's app badge on an icon [sizePx] square. */
        fun shortcutBadgeSize(sizePx: Int): Int = (sizePx * SHORTCUT_BADGE_SCALE).roundToInt().coerceAtLeast(1)
    }
}
