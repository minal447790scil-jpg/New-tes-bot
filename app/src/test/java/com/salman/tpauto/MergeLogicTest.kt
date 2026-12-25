package com.salman.tpauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeLogicTest {

    @Test fun exactOverlapAppendsOnlyNewRounds() {
        val r = MergeLogic.merge("ABCAB", "CABCA")
        assertEquals("CA", r.fresh)
        assertFalse(r.gap)
        assertFalse(r.appendedAfterGap)
    }

    @Test fun oneOcrMistakeInOverlapStillMerges() {
        // overlap of 6 with one wrong character (X instead of A)
        val r = MergeLogic.merge("ABCABCA", "BCXBCAB")
        assertEquals("B", r.fresh)
        assertFalse(r.gap)
    }

    @Test fun noOverlapSavesNothingAndSetsGap() {
        val r = MergeLogic.merge("ABCABCA", "BBBB")
        assertEquals("", r.fresh)
        assertTrue(r.gap)
        assertEquals("BBBB", r.gapRecord)
        assertEquals(1, r.gapCount)
        assertFalse(r.appendedAfterGap)
    }

    @Test fun threeRepeatedNonOverlappingReadsAppendAfterGap() {
        var r = MergeLogic.merge("ABCABCA", "BBBB")
        assertEquals("", r.fresh)
        r = MergeLogic.merge("ABCABCA", "BBBB", r.gapRecord, r.gapCount, r.gap)
        assertEquals("", r.fresh)
        assertEquals(2, r.gapCount)
        r = MergeLogic.merge("ABCABCA", "BBBB", r.gapRecord, r.gapCount, r.gap)
        assertEquals("BBBB", r.fresh)
        assertTrue(r.gap)
        assertTrue(r.appendedAfterGap)
    }

    @Test fun identicalRecordAppendsNothing() {
        val r = MergeLogic.merge("ABCABCA", "ABCA")
        assertEquals("", r.fresh)
        assertFalse(r.gap)
        // an existing gap warning survives an identical read
        val r2 = MergeLogic.merge("ABCABCA", "ABCA", prevGap = true)
        assertEquals("", r2.fresh)
        assertTrue(r2.gap)
    }

    @Test fun normalMergeAfterGapClearsWarning() {
        val r = MergeLogic.merge("ABCABCABBBB", "BBBCAB", prevGap = true)
        assertEquals("CAB", r.fresh)
        assertFalse(r.gap)
    }
}
