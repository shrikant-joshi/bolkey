package me.itishri.bolkey

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View

/** One set of colours. A theme has two: light and dark. */
class Colors(
    val bg: Int, val key: Int, val keyAlt: Int, val text: Int, val muted: Int,
    val accent: Int, val onAccent: Int, val surface: Int, val divider: Int, val accentSoft: Int,
    /** Fill and glyph of the mic and (where the theme has [Theme.fillEnter]) Enter. */
    val action: Int = accent, val onAction: Int = onAccent,
    /** Hairline around each key, or null. */
    val outline: Int? = null,
)

/** A look for the whole app: colours for light and dark, plus the shape of the keys. */
class Theme(
    val id: String, val label: String,
    /** Corner radius of the keys, dp. */
    val radius: Int = 8,
    /** Letters sit straight on the background; only the function keys have a shape. */
    val flat: Boolean = false,
    /** Enter takes the action colour, like the mic. */
    val fillEnter: Boolean = true,
    private val lightColors: (Context) -> Colors, private val darkColors: (Context) -> Colors,
) {
    fun colors(ctx: Context, dark: Boolean) = if (dark) darkColors(ctx) else lightColors(ctx)

    companion object {
        private fun c(hex: String) = Color.parseColor(hex)

        val CALM = Theme("calm", "Calm", fillEnter = false,
            lightColors = { Colors(c("#ECEFF1"), Color.WHITE, c("#CFD8DC"), c("#1F2328"), c("#5F6368"), c("#2E7D73"), Color.WHITE,
                Color.WHITE, c("#E3E7EA"), c("#D9EFEB")) },
            darkColors = { Colors(c("#17191C"), c("#2A2E33"), c("#3A3F45"), c("#E8EAED"), c("#9AA0A6"), c("#5FB3A8"), Color.WHITE,
                c("#22262B"), c("#33383E"), c("#1E3A36")) })

        /** The colours of the app icon: deep teal, cream, and the bird's marigold beak. */
        private val WREN = Theme("wren", "Wren", radius = 12,
            lightColors = { Colors(c("#EFE6D5"), c("#FFFBF2"), c("#DCCFB6"), c("#173F3A"), c("#5A6A62"), c("#1F5C54"), Color.WHITE,
                c("#FFFBF2"), c("#E6DCC8"), c("#D5E5DC"), action = c("#F2A93B"), onAction = c("#173F3A")) },
            darkColors = { Colors(c("#0F2B28"), c("#1C433E"), c("#2A5850"), c("#F6EEDD"), c("#A6BDB4"), c("#F2B04A"), c("#173F3A"),
                c("#17382F"), c("#28514A"), c("#3F4A2C")) })

        /** Black and white only. The dark one is true black, so an OLED screen switches those pixels off. */
        private val INK = Theme("ink", "Ink", radius = 6,
            lightColors = { Colors(c("#F6F6F4"), Color.WHITE, c("#E8E8E5"), c("#111111"), c("#636363"), c("#111111"), Color.WHITE,
                Color.WHITE, c("#E2E2DF"), c("#E4E4E1"), outline = c("#CFCFCB")) },
            darkColors = { Colors(Color.BLACK, c("#0D0D0D"), c("#1F1F1F"), c("#F5F5F5"), c("#9B9B9B"), c("#F5F5F5"), Color.BLACK,
                c("#121212"), c("#2A2A2A"), c("#2B2B2B"), outline = c("#333333")) })

        private val DUSK = Theme("dusk", "Dusk", radius = 14,
            lightColors = { Colors(c("#E6E2F5"), Color.WHITE, c("#CFC8EC"), c("#26213F"), c("#5F597F"), c("#5B47B5"), Color.WHITE,
                Color.WHITE, c("#E2DDF2"), c("#DFD8F8")) },
            darkColors = { Colors(c("#1A172C"), c("#2D2949"), c("#403A66"), c("#ECE9FB"), c("#A9A3CD"), c("#B9A5FF"), c("#1F1A38"),
                c("#242039"), c("#38335A"), c("#3A3168")) })

        private val CLAY = Theme("clay", "Clay", radius = 20,
            lightColors = { Colors(c("#EEDFD3"), c("#FFFAF6"), c("#DDC5B3"), c("#3B2A22"), c("#725B4D"), c("#9F4327"), Color.WHITE,
                c("#FFFAF6"), c("#EADACD"), c("#F8E3D8")) },
            darkColors = { Colors(c("#201714"), c("#382924"), c("#503B33"), c("#F4E7DE"), c("#B8A296"), c("#E88D67"), c("#2A1710"),
                c("#2B201C"), c("#443229"), c("#4E2D20")) })

        private val MIST = Theme("mist", "Mist", radius = 12, flat = true,
            lightColors = { Colors(c("#E9EFF5"), c("#F8FAFC"), c("#D0DCE8"), c("#1B2733"), c("#566575"), c("#1F5FA8"), Color.WHITE,
                Color.WHITE, c("#DDE5ED"), c("#D3E3F5")) },
            darkColors = { Colors(c("#121A23"), c("#1D2833"), c("#273645"), c("#E6EDF4"), c("#95A5B5"), c("#8DBBEE"), c("#0F2136"),
                c("#1B2530"), c("#2C3946"), c("#1F3A57")) })

        /** Android's own colours, taken from the wallpaper. Android 12 and newer. */
        private val WALLPAPER = Theme("wallpaper", "My wallpaper", radius = 12,
            lightColors = { x -> fun s(id: Int) = x.getColor(id)
                Colors(s(android.R.color.system_neutral2_100), s(android.R.color.system_neutral1_10), s(android.R.color.system_accent2_200),
                    s(android.R.color.system_neutral1_900), s(android.R.color.system_neutral2_700), s(android.R.color.system_accent1_600), Color.WHITE,
                    s(android.R.color.system_neutral1_10), s(android.R.color.system_neutral2_200), s(android.R.color.system_accent1_100)) },
            darkColors = { x -> fun s(id: Int) = x.getColor(id)
                Colors(s(android.R.color.system_neutral1_900), s(android.R.color.system_neutral1_800), s(android.R.color.system_accent2_700),
                    s(android.R.color.system_neutral1_100), s(android.R.color.system_neutral2_300), s(android.R.color.system_accent1_200), s(android.R.color.system_accent1_800),
                    s(android.R.color.system_neutral1_800), s(android.R.color.system_neutral2_700), s(android.R.color.system_accent1_700)) })

        val ALL = listOf(CALM, WREN, INK, DUSK, CLAY, MIST) + if (Build.VERSION.SDK_INT >= 31) listOf(WALLPAPER) else emptyList()
        /** The theme with [id]; one this phone does not have (e.g. from a backup) falls back to Calm. */
        fun of(id: String) = ALL.firstOrNull { it.id == id } ?: CALM
    }
}

/** The colours in use. Follows the system light or dark mode unless the user picked one. */
class Palette(ctx: Context, val theme: Theme = Theme.of(Prefs(ctx).colors), dark: Boolean? = null) {
    val dark = dark ?: when (Prefs(ctx).theme) {
        "light" -> false
        "dark" -> true
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    private val colors = theme.colors(ctx, this.dark)
    val bg = colors.bg
    val key = colors.key
    val keyAlt = colors.keyAlt
    val text = colors.text
    val muted = colors.muted
    val accent = colors.accent
    val onAccent = colors.onAccent
    val action = colors.action
    val onAction = colors.onAction
    /** Cards on the settings screen. */
    val surface = colors.surface
    val divider = colors.divider
    /** Soft accent fill for secondary buttons and pills. */
    val accentSoft = colors.accentSoft
    private val density = ctx.resources.displayMetrics.density

    fun dp(v: Number) = (v.toFloat() * density).toInt()

    fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        strokeColor?.let { setStroke(dp(1), it) }
    }

    fun keyBg(color: Int, radiusDp: Int = theme.radius): RippleDrawable {
        val shape = rounded(color, radiusDp, colors.outline?.takeIf { color == key || color == keyAlt })
        return RippleDrawable(ColorStateList.valueOf(accent and 0x40FFFFFF), shape, null)
    }

    /** Background of a typing key ([alt]: shift, backspace and the like). */
    fun typingKeyBg(alt: Boolean): RippleDrawable =
        if (theme.flat && !alt) RippleDrawable(ColorStateList.valueOf(accent and 0x40FFFFFF), null, rounded(Color.WHITE, theme.radius))
        else keyBg(if (alt) keyAlt else key)
}

/** A small drawing of the keyboard in a theme's colours, for the theme picker. */
class ThemeThumb(ctx: Context, private val pal: Palette) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    init { background = pal.rounded(pal.bg, 10); clipToOutline = true }

    override fun onDraw(c: Canvas) {
        val gap = pal.dp(3).toFloat(); val pad = pal.dp(8).toFloat()
        val unit = (width - 2 * pad) / 10f; val h = (height - 2 * pad) / 4f
        fun key(col: Float, row: Int, span: Float, color: Int, letter: String? = null) {
            box.set(pad + col * unit + gap / 2, pad + row * h + gap / 2, pad + (col + span) * unit - gap / 2, pad + (row + 1) * h - gap / 2)
            val r = pal.dp(pal.theme.radius).toFloat() * 0.4f
            if (letter == null || !pal.theme.flat) {
                paint.style = Paint.Style.FILL; paint.color = color
                c.drawRoundRect(box, r, r, paint)
            }
            if (letter != null) {
                paint.style = Paint.Style.FILL; paint.color = pal.text
                paint.textAlign = Paint.Align.CENTER; paint.textSize = h * 0.5f
                c.drawText(letter, box.centerX(), box.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
            }
        }
        "qwertyuiop".forEachIndexed { i, l -> key(i.toFloat(), 0, 1f, pal.key, "$l") }
        "asdfghjkl".forEachIndexed { i, l -> key(i + 0.5f, 1, 1f, pal.key, "$l") }
        key(0f, 2, 1.5f, pal.keyAlt)
        "zxcvbnm".forEachIndexed { i, l -> key(i + 1.5f, 2, 1f, pal.key, "$l") }
        key(8.5f, 2, 1.5f, pal.keyAlt)
        key(0f, 3, 1.5f, pal.keyAlt); key(1.5f, 3, 7f, pal.key)
        key(8.5f, 3, 1.5f, if (pal.theme.fillEnter) pal.action else pal.keyAlt)
    }
}
