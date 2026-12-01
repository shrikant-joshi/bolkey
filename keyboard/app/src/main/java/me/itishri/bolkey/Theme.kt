package me.itishri.bolkey

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList

/** Calm palette. Follows the system light or dark mode unless the user picked one. */
class Palette(ctx: Context) {
    val dark = when (Prefs(ctx).theme) {
        "light" -> false
        "dark" -> true
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    val bg = if (dark) Color.parseColor("#17191C") else Color.parseColor("#ECEFF1")
    val key = if (dark) Color.parseColor("#2A2E33") else Color.WHITE
    val keyAlt = if (dark) Color.parseColor("#3A3F45") else Color.parseColor("#CFD8DC")
    val text = if (dark) Color.parseColor("#E8EAED") else Color.parseColor("#1F2328")
    val muted = if (dark) Color.parseColor("#9AA0A6") else Color.parseColor("#5F6368")
    val accent = if (dark) Color.parseColor("#5FB3A8") else Color.parseColor("#2E7D73")
    val onAccent = Color.WHITE
    /** Cards on the settings screen. */
    val surface = if (dark) Color.parseColor("#22262B") else Color.WHITE
    val divider = if (dark) Color.parseColor("#33383E") else Color.parseColor("#E3E7EA")
    /** Soft accent fill for secondary buttons and pills. */
    val accentSoft = if (dark) Color.parseColor("#1E3A36") else Color.parseColor("#D9EFEB")
    private val density = ctx.resources.displayMetrics.density

    fun dp(v: Number) = (v.toFloat() * density).toInt()

    fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        strokeColor?.let { setStroke(dp(1), it) }
    }

    fun keyBg(color: Int, radiusDp: Int = 8): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }
        return RippleDrawable(ColorStateList.valueOf(accent and 0x40FFFFFF), shape, null)
    }
}
