package me.itishri.bolkey

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Emoji search and smart emoji (the strip), plus shots of the emoji panel and search. */
class EmojiTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    private val index by lazy { EmojiIndex.now(paparazzi.context) }

    @Test fun search() {
        assertEquals("🍕", index.search("pizza").first())
        assertTrue(index.search("heart").contains("❤️"))
        assertEquals("🇮🇳", index.search("india").first())
        assertTrue("thumbs up", "👍" in index.search("thumbs u").take(3))
        assertTrue(index.search("zzqx").isEmpty())
        System.err.println("SEARCH cat -> ${index.search("cat").take(8)}")
    }

    @Test fun smartEmoji() {
        assertEquals("🍕", index.forWord("pizza"))
        assertEquals("🍕", index.forWord("Pizzas"))
        assertEquals("❤️", index.forWord("love"))
        assertEquals("🚀", index.forWord("rocket"))
        assertEquals("🇮🇳", index.forWord("India"))
        for (w in listOf("the", "with", "and", "of", "in", "a", "i", "new", "man")) assertNull(w, index.forWord(w))
        // The user's own favourite wins among several.
        val many = listOf("smile", "dog", "coffee", "money", "birthday", "tree", "music", "rain", "car", "phone", "book", "train")
        System.err.println("SMART ${many.map { it to index.forWord(it) }}")
    }

    @Test fun counts() {
        val two = EmojiIndex(listOf("😆\tgrinning squinting face\tgrinning squinting face laugh", "😸\tgrinning cat\tgrinning cat"))
        assertEquals("😸", two.forWord("grinning"))
        assertEquals("😆", two.forWord("grinning", mapOf("😆" to 3)))
    }

    private fun act() = object : KeyActions {
        override fun type(text: String) {}
        override fun backspace() {}
        override fun deleteWord() {}
        override fun moveCursor(steps: Int) {}
        override fun enter() {}
        override fun showMic() {}
    }

    private fun box(v: android.view.View, h: Int): android.view.View {
        val pal = Palette(paparazzi.context)
        return android.widget.FrameLayout(paparazzi.context).apply { setBackgroundColor(pal.bg); addView(v, android.widget.FrameLayout.LayoutParams(-1, pal.dp(h))) }
    }

    @Test fun panelShot() {
        val ctx = paparazzi.context; val pal = Palette(ctx)
        val p = EmojiPanel(ctx, Keys(ctx, pal), pal, Prefs(ctx), act(), used = {}, search = {}) {}
        paparazzi.snapshot(box(p, 232), "emoji_panel")
    }

    @Test fun searchShot() {
        val ctx = paparazzi.context; val pal = Palette(ctx)
        index   // loaded before the panel asks
        val p = EmojiSearchPanel(ctx, Keys(ctx, pal), pal, Prefs(ctx), act(), used = {}) {}
        val shot = box(p, 276)
        paparazzi.snapshot(shot, "emoji_search_empty")
        p.searchFor("hea")
        paparazzi.snapshot(shot, "emoji_search_heart")
    }
}
