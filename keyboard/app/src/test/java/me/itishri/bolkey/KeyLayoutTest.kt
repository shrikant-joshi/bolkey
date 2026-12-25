package me.itishri.bolkey

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The layouts hold every everyday symbol, and pictures of each page for review. */
class KeyLayoutTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    private fun chars(l: KeyLayout, nr: Boolean) =
        ((1..2).flatMap { p -> l.rows(p, nr).flatMap { it.toList() } + l.mid(p).toList() } + "${l.comma2}${l.dot2}.,".toList()).toSet()
            .let { keys -> keys + keys.flatMap { l.holds[it].orEmpty() }.map { it[0] } }

    /** No layout may lose a character that a US computer keyboard can type (holding a symbol key counts). */
    @Test fun complete() {
        val ascii = (33..126).map { it.toChar() }.filter { !it.isLetter() && it != '$' }
        for (l in KeyLayout.ALL) for (nr in listOf(false, true)) {
            val c = chars(l, nr)
            assertEquals("${l.id} numberRow=$nr", emptyList<Char>(), ascii.filter { it !in c })
            assertTrue("${l.id}: currency key", KeyLayout.LOCAL in c)
        }
    }

    @Test fun shape() {
        for (l in KeyLayout.ALL) {
            assertEquals(l.id, 16, l.letterSymbols.size)
            l.topSymbols?.let { assertEquals(l.id, 10, it.length) }
            for (nr in listOf(false, true)) assertEquals(l.id, l.rows(1, nr).size, l.rows(2, nr).size)
        }
        assertEquals(KeyLayout.BOLKEY, KeyLayout.byId("something newer"))
    }

    /** The slip that started this: ? is the last key before Backspace, as on Gboard. */
    @Test fun gboardQuestionMark() = assertEquals('?', KeyLayout.GBOARD.mid1.last())

    private fun shot(l: KeyLayout) {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val act = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
            override val openEmoji: (() -> Unit) = {}
        }
        for (nr in listOf(false, true)) {
            val all = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
            for (p in 0..2) all.addView(QwertyView(ctx, Keys(ctx, pal), pal, act, l, nr).apply { showPage(p) },
                android.widget.LinearLayout.LayoutParams(-1, pal.dp(if (nr) 290 else 232)).apply { topMargin = pal.dp(if (nr) 2 else 12) })
            paparazzi.snapshot(all, "layout_${l.id}" + if (nr) "_numbers" else "")
        }
    }

    @Test fun bolkey() = shot(KeyLayout.BOLKEY)
    @Test fun gboard() = shot(KeyLayout.GBOARD)
    @Test fun swiftkey() = shot(KeyLayout.SWIFTKEY)
    @Test fun samsung() = shot(KeyLayout.SAMSUNG)
    @Test fun iphone() = shot(KeyLayout.IPHONE)
}
