package com.salman.tpauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreTest {
    @Test fun predictionSumsToOne() {
        val p = Predictor.predict("ABCABCAABC", intArrayOf(100, 200, 300))
        assertEquals(1.0, p.sum(), 0.001)
    }
    @Test fun smallDataCapRespected() {
        val p = Predictor.predict("AAAAAAAAAA", null)
        assertTrue(p.max() <= 0.361)
    }
    @Test fun emptyDataIsFair() {
        val p = Predictor.predict("", null)
        p.forEach { assertEquals(1.0 / 3, it, 0.01) }
    }
}
