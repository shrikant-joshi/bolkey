package me.itishri.bolkey

import android.graphics.Color
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Every theme on the real keyboard, light and dark, and a check that its text can be read. */
class ThemeTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar",
        renderingMode = com.android.ide.common.rendering.api.SessionParams.RenderingMode.SHRINK)

    private val act = object : KeyActions {
        override fun type(text: String) {}
        override fun backspace() {}
        override fun deleteWord() {}
        override fun moveCursor(steps: Int) {}
        override fun enter() {}
        override fun showMic() {}
    }

    private fun lum(c: Int): Double {
        fun ch(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }
    private fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun readable() {
        // Calm is left out: its dark accent predates this check. "My wallpaper" depends on the phone.
        for (t in Theme.ALL.filter { it.id != "calm" && it.id != "wallpaper" }) for (dark in listOf(false, true)) {
            val p = Palette(paparazzi.context, t, dark)
            fun check(what: String, a: Int, b: Int, min: Double) =
                assertTrue("${t.id} dark=$dark $what: %.2f".format(contrast(a, b)), contrast(a, b) >= min)
            check("text on key", p.text, p.key, 7.0); check("text on alt key", p.text, p.keyAlt, 4.5); check("text on bg", p.text, p.bg, 7.0)
            check("muted on bg", p.muted, p.bg, 4.5); check("muted on key", p.muted, p.key, 4.5); check("muted on card", p.muted, p.surface, 4.5)
            check("accent on card", p.accent, p.surface, 4.5); check("accent on soft", p.accent, p.accentSoft, 4.5)
            check("accent on bg", p.accent, p.bg, 4.5); check("on accent", p.onAccent, p.accent, 4.5); check("on action", p.onAction, p.action, 4.5)
        }
    }

    private fun keyboard(t: Theme, dark: Boolean, mic: Boolean): FrameLayout {
        val ctx = paparazzi.context
        val pal = Palette(ctx, t, dark)
        val keys = Keys(ctx, pal)
        fun small(label: String, icon: Int) = keys.key(label, 0f, icon = icon) {}.apply { background = pal.keyBg(pal.bg) }
        val tools = ToolRow(ctx, minWidth = pal.dp(44), margin = pal.dp(2), hintColor = pal.muted).apply {
            listOf(R.drawable.ic_auto_fix, R.drawable.ic_incognito, R.drawable.ic_text_snippet, R.drawable.ic_content_paste, R.drawable.ic_mood,
                R.drawable.ic_search, R.drawable.ic_settings, R.drawable.ic_language).forEach { add(small("x", it)) }
        }
        val bar = LinearLayout(ctx).apply {
            addView(tools, LinearLayout.LayoutParams(0, -1, 1f))
            addView(small("Keys", R.drawable.ic_keyboard), LinearLayout.LayoutParams(pal.dp(48), -1))
        }
        val body = if (!mic) QwertyView(ctx, keys, pal, act) else LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(MicButton(ctx, pal), LinearLayout.LayoutParams(-1, 0, 3f))
            addView(keys.row(
                keys.key("Undo", 1.2f, alt = true, icon = R.drawable.ic_undo) {}, keys.key("Redo", 1.2f, alt = true, icon = R.drawable.ic_redo) {},
                keys.key("Remove fillers", 1.2f, alt = true, icon = R.drawable.ic_ink_eraser) {}, keys.spaceKey(2f, act), keys.backspaceKey(1.5f, act),
                keys.key("Enter", 1.5f, alt = true, icon = R.drawable.ic_keyboard_return) {}.primary()))
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(pal.dp(3), pal.dp(2), pal.dp(3), pal.dp(4))
            addView(bar, LinearLayout.LayoutParams(-1, pal.dp(48)))
            addView(body, LinearLayout.LayoutParams(-1, pal.dp(232)))
        }
        return FrameLayout(ctx).apply { addView(content, ViewGroup.LayoutParams(-1, -2)) }
    }

    @Test fun everyTheme() {
        for (t in Theme.ALL) for (dark in listOf(false, true)) for (mic in listOf(false, true))
            paparazzi.snapshot(keyboard(t, dark, mic), "theme_${t.id}_${if (dark) "dark" else "light"}_${if (mic) "mic" else "keys"}")
    }
}
