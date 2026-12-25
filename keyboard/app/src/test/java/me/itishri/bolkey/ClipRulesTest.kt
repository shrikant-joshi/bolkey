package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipRulesTest {
    private val min = 60_000L
    private val now = 1_000 * min

    @Test fun copiesClearAfterTheTime() {
        val r = ClipRules.prune(listOf("new", "old"), mapOf("new" to now - 19 * min, "old" to now - 20 * min), now, 20 * min)
        assertEquals(listOf("new"), r.clips); assertEquals(listOf("old"), r.gone); assertEquals(setOf("new"), r.times.keys)
    }

    @Test fun keptAndNeverStay() {
        assertEquals(listOf("dictation"), ClipRules.prune(listOf("dictation"), mapOf("dictation" to ClipRules.KEPT), now, 10 * min).clips)
        assertEquals(listOf("a"), ClipRules.prune(listOf("a"), mapOf("a" to 1L), now, 0).clips)
    }

    @Test fun olderHistoryAndMovedClockStartNow() {
        val r = ClipRules.prune(listOf("before update", "future"), mapOf("future" to now + 500 * min), now, 20 * min)
        assertEquals(mapOf("before update" to now, "future" to now), r.times)
    }

    @Test fun freshIsTheNewestCopyStillThere() {
        val t = mapOf("rescued" to ClipRules.KEPT, "copy 2" to now - 5, "copy 1, pasted since" to now)
        assertEquals("copy 2", ClipRules.fresh(listOf("rescued", "copy 2", "copy 1, pasted since"), t))
        assertNull(ClipRules.fresh(listOf("rescued"), t)); assertNull(ClipRules.fresh(emptyList(), t))
    }

    @Test fun nextCheck() {
        assertEquals(5 * min, ClipRules.nextIn(mapOf("a" to now - 15 * min, "b" to now, "k" to ClipRules.KEPT), now, 20 * min))
        assertNull(ClipRules.nextIn(mapOf("k" to ClipRules.KEPT), now, 20 * min)); assertNull(ClipRules.nextIn(mapOf("a" to now), now, 0))
    }
}
