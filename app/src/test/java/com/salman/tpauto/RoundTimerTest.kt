package com.salman.tpauto

import org.junit.Assert.assertEquals
import org.junit.Test

class RoundTimerTest {

    /** Drive a timer into LOCKED for a round starting at t=1000. */
    private fun lockedTimer(): RoundTimer {
        val t = RoundTimer()
        assertEquals(RoundTimer.Event.NONE, t.onPots(9000, 0))       // first sight, no timer
        assertEquals(RoundTimer.Event.STARTED, t.onPots(1000, 1000)) // total dropped, new round
        assertEquals(RoundTimer.Event.NONE, t.onPots(2000, 3000))
        assertEquals(RoundTimer.Event.LOCK_NOW, t.onPots(3000, 6000)) // 5s after start
        return t
    }

    @Test fun timerStartsOnlyOnNewRoundDrop() {
        val t = RoundTimer()
        // app opened mid-round: pots visible but no drop, no timer
        assertEquals(RoundTimer.Event.NONE, t.onPots(9000, 0))
        assertEquals(RoundTimer.Phase.WAITING, t.phase)
        assertEquals(RoundTimer.Event.NONE, t.onPots(9500, 10000))
        assertEquals(RoundTimer.Phase.WAITING, t.phase)
        // new round: total below 60% of previous
        assertEquals(RoundTimer.Event.STARTED, t.onPots(1000, 20000))
        assertEquals(RoundTimer.Phase.CALCULATING, t.phase)
    }

    @Test fun locksOnceAfterFiveSeconds() {
        val t = lockedTimer()
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
        // further readings in the same round never lock/log again
        assertEquals(RoundTimer.Event.NONE, t.onPots(4000, 7000))
        assertEquals(RoundTimer.Event.NONE, t.onPots(5000, 20000))
    }

    @Test fun noRestartAfterThirtySeconds() {
        val t = lockedTimer()
        // 30+ seconds later, same round pots still visible and growing
        assertEquals(RoundTimer.Event.NONE, t.onPots(6000, 40000))
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
        assertEquals(RoundTimer.Event.NONE, t.onPots(7000, 90000))
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
    }

    @Test fun potsMissingThreeSecondsCancelsTimer() {
        val t = RoundTimer()
        t.onPots(9000, 0)
        assertEquals(RoundTimer.Event.STARTED, t.onPots(1000, 1000))
        // Record screen: pots not visible
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 2000))
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 4000))
        assertEquals(RoundTimer.Event.CANCELLED, t.onPots(null, 5000))
        assertEquals(RoundTimer.Phase.WAITING, t.phase)
    }

    @Test fun returningToSameRoundAfterCancelDoesNotRestartOrLog() {
        val t = RoundTimer()
        t.onPots(9000, 0)
        t.onPots(1000, 1000)
        t.onPots(null, 2000)
        assertEquals(RoundTimer.Event.CANCELLED, t.onPots(null, 5000))
        // back to the same round, pot has grown, no drop: no new timer
        assertEquals(RoundTimer.Event.NONE, t.onPots(2500, 6000))
        assertEquals(RoundTimer.Phase.WAITING, t.phase)
        assertEquals(RoundTimer.Event.NONE, t.onPots(3000, 12000))
        assertEquals(RoundTimer.Phase.WAITING, t.phase)
    }

    @Test fun returningToSameRoundAfterLockDoesNotLogSecondPrediction() {
        val t = lockedTimer()
        // Record screen for a while, then back to the same round
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 7000))
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 15000))
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
        assertEquals(RoundTimer.Event.NONE, t.onPots(4500, 16000))
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
    }

    @Test fun briefPotsMissingDoesNotCancel() {
        val t = RoundTimer()
        t.onPots(9000, 0)
        t.onPots(1000, 1000)
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 3000))
        // back within 3 seconds, timer completes and locks
        assertEquals(RoundTimer.Event.NONE, t.onPots(2000, 5500))
        assertEquals(RoundTimer.Event.LOCK_NOW, t.onPots(2200, 6000))
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
    }

    @Test fun nextRoundStartsNewTimerAndLocksAgain() {
        val t = lockedTimer()
        assertEquals(RoundTimer.Event.STARTED, t.onPots(800, 35000))
        assertEquals(RoundTimer.Phase.CALCULATING, t.phase)
        assertEquals(RoundTimer.Event.LOCK_NOW, t.onPots(1500, 40000))
        assertEquals(RoundTimer.Phase.LOCKED, t.phase)
    }

    @Test fun waitingScreenNeverStartsTimer() {
        val t = RoundTimer()
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 0))
        assertEquals(RoundTimer.Event.NONE, t.onPots(null, 10000))
        assertEquals(RoundTimer.Phase.WAITING, t.phase)
    }
}
