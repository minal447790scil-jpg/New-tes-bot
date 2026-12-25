package com.salman.tpauto

/**
 * Pure merge logic for Record readings, no Android Context, so it can be
 * unit tested directly.
 *
 * fresh: rounds to append to the stored sequence ("" = append nothing).
 * gap: value for the "merge_gap" warning pref after this merge.
 * gapRecord/gapCount: tracking of a non-overlapping record read repeatedly.
 * appendedAfterGap: the record was appended after a real gap, so a pending
 * prediction must not be scored against it.
 */
data class MergeResult(
    val fresh: String,
    val gap: Boolean,
    val gapRecord: String,
    val gapCount: Int,
    val appendedAfterGap: Boolean
)

object MergeLogic {
    fun merge(
        stored: String,
        record: String,
        prevGapRecord: String = "",
        prevGapCount: Int = 0,
        prevGap: Boolean = false
    ): MergeResult {
        if (record.isEmpty()) return MergeResult("", prevGap, prevGapRecord, prevGapCount, false)
        if (stored.isEmpty()) return MergeResult(record, false, "", 0, false)
        // identical record: nothing new, keep any existing gap warning
        if (stored.endsWith(record)) return MergeResult("", prevGap, "", 0, false)

        // largest exact overlap, at least min(3, stored.length)
        val minK = minOf(3, stored.length)
        for (k in minOf(stored.length, record.length) downTo minK) {
            if (stored.endsWith(record.take(k))) {
                return MergeResult(record.drop(k), false, "", 0, false)
            }
        }
        // one OCR mistake allowed in an overlap of 5 or more
        for (k in minOf(stored.length, record.length) downTo 5) {
            val tail = stored.takeLast(k)
            val head = record.take(k)
            var diff = 0
            for (i in 0 until k) if (tail[i] != head[i]) diff++
            if (diff == 1) return MergeResult(record.drop(k), false, "", 0, false)
        }

        // no overlap: save nothing and warn, unless the same record is
        // read 3 times in a row, which means a real gap in the data
        val count = if (record == prevGapRecord) prevGapCount + 1 else 1
        return if (count >= 3) {
            MergeResult(record, true, "", 0, true)
        } else {
            MergeResult("", true, record, count, false)
        }
    }
}
