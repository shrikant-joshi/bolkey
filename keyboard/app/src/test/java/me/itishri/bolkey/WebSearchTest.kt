package me.itishri.bolkey

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Web search: the one request it sends, which taps insert a link, and a shot of the panel. */
class WebSearchTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    @Test fun request() {
        assertEquals("https://lite.duckduckgo.com/lite/?q=monsoon+forecast+pune", WebSearch.url("  monsoon forecast pune ", dark = false))
        assertEquals("https://lite.duckduckgo.com/lite/?q=c%2B%2B+%26+rust&kae=d", WebSearch.url("c++ & rust", dark = true))
    }

    @Test fun links() {
        assertEquals("https://en.wikipedia.org/wiki/Pune", WebSearch.resultLink("https://en.wikipedia.org/wiki/Pune"))
        assertEquals("https://example.com/a?b=1",
            WebSearch.resultLink("https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1&rut=abc"))
        assertNull(WebSearch.resultLink("https://lite.duckduckgo.com/lite/?q=x"))       // next page: stays in the panel
        assertNull(WebSearch.resultLink("https://duckduckgo.com/settings"))
        assertNull(WebSearch.resultLink("javascript:alert(1)"))
        assertNull(WebSearch.resultLink("intent://x#Intent;end"))
        assertNull(WebSearch.resultLink("https://duckduckgo.com/l/?uddg=javascript%3Aalert(1)"))
    }

    @Test fun lastWord() {
        assertEquals("recieve", WebSearch.lastWord("how to recieve"))
        assertEquals("", WebSearch.lastWord(""))
        assertEquals("dont", WebSearch.lastWord("dont "))
    }

    @Test fun panelShot() {
        val ctx = paparazzi.context; val pal = Palette(ctx)
        val act = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
        }
        val p = WebSearchPanel(ctx, Keys(ctx, pal), pal, act, spell = { w -> if (w == "recieve") listOf("receive", "relieve") else emptyList() }) {}
        val shot = android.widget.FrameLayout(ctx).apply { setBackgroundColor(pal.bg); addView(p, android.widget.FrameLayout.LayoutParams(-1, pal.dp(276))) }
        paparazzi.snapshot(shot, "web_search_empty")
        p.open("how to recieve")
        paparazzi.snapshot(shot, "web_search_spelling")
    }
}
