package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class TargetNamePolicyTest {
    @Test fun exactNamesOnlyAndEmptyListRetainsExistingMode() {
        val allowed=TargetNamePolicy.parse(" Ol Mahum Recruit ; Hot Springs Yeti\n")
        assertEquals(TargetNameGate.ALLOWED,TargetNamePolicy.decide(allowed,"OL  MAHUM Recruit"))
        assertEquals(TargetNameGate.REJECTED,TargetNamePolicy.decide(allowed,"Ol Mahum Guard"))
        assertEquals(TargetNameGate.REJECTED,TargetNamePolicy.decide(allowed,"Ol Mahum"))
        assertEquals(TargetNameGate.WAIT,TargetNamePolicy.decide(allowed,null))
        assertEquals(TargetNameGate.UNRESTRICTED,TargetNamePolicy.decide(emptySet(),null))
    }

    @Test fun unknownNamesNeverAuthorizeAttack() {
        val c=AutoCombatController()
        c.start(1000L)
        for(t in listOf(1500L,2500L,3500L,4500L))
            assertNull(c.onFrame(t,true,true,true,99,TargetAction.ATTACK,TargetNameGate.WAIT).tap)
        assertEquals(CombatMode.PAUSED,
            c.onFrame(14500L,true,true,true,99,TargetAction.ATTACK,TargetNameGate.WAIT).mode)
        assertEquals(0,c.sentGestures)
    }

    @Test fun rejectedTargetSelectsAnotherRatherThanAttacking() {
        val c=AutoCombatController()
        c.start(1000L)
        assertNull(c.onFrame(1500L,true,true,true,99,TargetAction.ATTACK,TargetNameGate.REJECTED).tap)
        val s=c.onFrame(2500L,true,true,true,99,TargetAction.ATTACK,TargetNameGate.REJECTED)
        assertEquals(CombatTap.TARGET,s.tap)
    }

    @Test fun confirmedAllowedTargetCanBeAttacked() {
        val c=AutoCombatController()
        c.start(1000L)
        c.onFrame(1500L,true,true,true,99,TargetAction.ATTACK,TargetNameGate.ALLOWED)
        c.onFrame(2500L,true,true,true,99,TargetAction.ATTACK,TargetNameGate.ALLOWED)
        val s=c.onFrame(3500L,true,true,true,99,TargetAction.ATTACK,TargetNameGate.ALLOWED)
        assertEquals(CombatTap.ATTACK,s.tap)
    }
}
