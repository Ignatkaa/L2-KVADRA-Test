package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class TownReturnGateTest {
    private val point = GameControlPoint(1000,587)
    private fun f(at: Long, p: GameControlPoint? = point, dead: Boolean = true,
                  width: Int = 2000, height: Int = 1110) =
        TownReturnGate.Frame(at,dead,p,width,height)
    private fun g(enabled: Boolean = true, expiry: Long = 10_000L) =
        TownReturnGate().apply { assertEquals(enabled,start(1,100,expiry,enabled)) }

    @Test fun noActionWithoutCurrentExplicitConsent() {
        val optOut=g(false)
        assertNull(optOut.observe(1,250,f(250)))
        assertNull(optOut.observe(1,350,f(350)))
        assertFalse(optOut.start(1,500,5000,true))
        val new=g()
        assertNull(new.observe(0,200,f(200)))
        assertNull(new.observe(2,300,f(300)))
        assertNull(new.observe(1,400,f(400)))
    }
    @Test fun exactlyOneAndUsesTheCurrentPoint() {
        val gate=g()
        assertNull(gate.observe(1,200,f(200)))
        val updated=GameControlPoint(1008,579)
        assertEquals(TownReturnGate.ToTown(1,300,updated,2000,1110),
            gate.observe(1,300,f(300,updated)))
        assertNull(gate.observe(1,500,f(500)))
        assertFalse(gate.start(1,600,7000,true))
        assertTrue(gate.start(2,600,7000,true))
        assertNull(gate.observe(2,601,f(601)))
        assertNotNull(gate.observe(2,701,f(701)))
    }
    @Test fun twoDistinctFramesAndMinimumSpacing() {
        val gate=g()
        assertNull(gate.observe(1,200,f(200)))
        assertNull(gate.observe(1,201,f(200)))
        assertNull(gate.observe(1,299,f(299)))
        assertNull(gate.observe(1,398,f(398)))
        assertNotNull(gate.observe(1,399,f(399)))
    }
    @Test fun freshnessAndMaximumSpacingUseInclusiveBoundaries() {
        val gate=g()
        assertNull(gate.observe(1,600,f(200)))
        assertNotNull(gate.observe(1,2100,f(1700)))
        val longGap=g()
        assertNull(longGap.observe(1,200,f(200)))
        assertNull(longGap.observe(1,1701,f(1701)))
        assertNotNull(longGap.observe(1,1801,f(1801)))
        val stale=g()
        assertNull(stale.observe(1,200,f(200)))
        assertNull(stale.observe(1,701,f(300)))
        assertNull(stale.observe(1,750,f(750)))
        assertNotNull(stale.observe(1,850,f(850)))
    }
    @Test fun falseDeathDisplacedButtonOrDifferentGeometryNeverCombine() {
        for (invalid in listOf(f(300,dead=false),f(300,null),f(300,GameControlPoint(2000,587)),
            f(300,GameControlPoint(1009,587)),f(300,width=1999),f(400))) {
            val gate=g()
            assertNull(gate.observe(1,200,f(200)))
            assertNull(gate.observe(1,300,invalid))
            assertNull(gate.observe(1,400,f(400)))
            assertNotNull(gate.observe(1,500,f(500)))
        }
    }
    @Test fun interruptionExpiryAndClockRegressionAreTerminalForThisId() {
        val stopped=g()
        stopped.observe(1,200,f(200))
        stopped.interrupt(1)
        assertNull(stopped.observe(1,300,f(300)))
        assertNull(stopped.observe(1,400,f(400)))
        val expired=g(expiry=300)
        expired.observe(1,200,f(200))
        assertNull(expired.observe(1,300,f(300)))
        val rewind=g()
        rewind.observe(1,280,f(200))
        assertNull(rewind.observe(1,270,f(260)))
        assertNull(rewind.observe(1,400,f(400)))
    }
}
