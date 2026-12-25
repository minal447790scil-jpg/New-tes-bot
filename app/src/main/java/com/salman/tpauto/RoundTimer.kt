package com.salman.tpauto

/**
 * Pure overlay timer state machine, no Android dependencies, so it can be
 * unit tested directly.
 *
 * The 5 second "Calculating" timer starts ONLY when a new round is
 * detected: all 3 pots visible and their total dropped below 60% of the
 * previous total. It never restarts on a saved result (seq growth) or
 * after 30 seconds. One prediction locks per round and is kept until the
 * next round is detected.
 *
 * If the 3 pots are not visible for 3 seconds while calculating (e.g.
 * the Record screen is open), the timer is cancelled and no prediction
 * is logged for that round. Returning to the same round does not start
 * a new timer or log a second prediction, because its pot total has not
 * dropped below 60% of the previous total.
 */
class RoundTimer {
    enum class Phase { WAITING, CALCULATING, LOCKED }
    enum class Event { NONE, STARTED, LOCK_NOW, CANCELLED }

    var phase: Phase = Phase.WAITING
        private set
    var calcStartAt: Long = 0L
        private set

    private var prevTotal: Int = 0
    private var potsMissingSince: Long = 0L

    /**
     * Feed one screen reading. [total] is the sum of the 3 pots when all
     * 3 are visible, or null when they are not. Returns what the caller
     * should do: STARTED = clear old prediction, LOCK_NOW = compute and
     * log the prediction once, CANCELLED = show "Waiting for round".
     */
    fun onPots(total: Int?, now: Long): Event {
        if (total == null) {
            if (phase == Phase.CALCULATING) {
                if (potsMissingSince == 0L) {
                    potsMissingSince = now
                } else if (now - potsMissingSince >= 3000) {
                    phase = Phase.WAITING
                    potsMissingSince = 0L
                    return Event.CANCELLED
                }
            }
            return Event.NONE
        }

        // pots wapas aye lekin 3 second se zyada gayab rahe thay:
        // timer cancel, is round ki prediction log nahi hogi
        if (phase == Phase.CALCULATING && potsMissingSince != 0L &&
            now - potsMissingSince >= 3000
        ) {
            phase = Phase.WAITING
            potsMissingSince = 0L
            if (total > prevTotal) prevTotal = total
            return Event.CANCELLED
        }
        potsMissingSince = 0L
        val newRound = prevTotal > 0 && total < prevTotal * 0.6
        if (newRound) {
            phase = Phase.CALCULATING
            calcStartAt = now
            prevTotal = total
            return Event.STARTED
        }
        if (total > prevTotal) prevTotal = total

        if (phase == Phase.CALCULATING && now - calcStartAt >= 5000) {
            phase = Phase.LOCKED
            return Event.LOCK_NOW
        }
        return Event.NONE
    }

    /** Seconds left on the Calculating timer, for display. */
    fun calculatingSecondsLeft(now: Long): Long {
        val elapsed = (now - calcStartAt) / 1000
        return maxOf(0L, 5L - elapsed)
    }
}
