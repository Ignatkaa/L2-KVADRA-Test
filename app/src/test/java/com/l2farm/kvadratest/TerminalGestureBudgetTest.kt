package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class TerminalGestureBudgetTest {
    @Test fun townIsCountedAndCannotBypassCooldownOrStop() {
        val c=AutoCombatController()
        c.start(1000L,CombatSettings.safe(1,2000L))
        assertTrue(c.terminalGestureDue(1000L))
        assertTrue(c.reserveTerminalGesture(1000L))
        assertEquals(1,c.statistics(1000L).attemptedGestures)
        assertFalse(c.reserveTerminalGesture(2999L))
        assertTrue(c.terminalGestureDue(3000L))
        c.stop("stop")
        assertFalse(c.reserveTerminalGesture(3000L))
    }

    @Test fun expiredOrUnorderedSessionCannotReserveTerminalGesture() {
        val c=AutoCombatController()
        c.start(1000L,CombatSettings.safe(1,2000L))
        assertFalse(c.terminalGestureDue(999L))
        assertFalse(c.terminalGestureDue(61_000L))
        assertFalse(c.reserveTerminalGesture(61_000L))
        assertEquals(0,c.statistics(61_000L).attemptedGestures)
    }
}
