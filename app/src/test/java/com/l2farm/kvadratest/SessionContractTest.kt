package com.l2farm.kvadratest

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/**
 * JVM-only acceptance checks. No platform calls, no touch injection.
 * These run against the actual target tracker and controller, not a model.
 */
class SessionContractTest {
    @Test fun noActionInMonitorOnlyModeOrAfterStopEvenWithLateCallbacks() {
        val c = AutoCombatController()
        repeat(5) { i ->
            assertNull(c.onFrame(1500L+i*500, true, true, true, 70, TargetAction.ATTACK).tap)
        }
        c.start(5000, CombatSettings.safe(3,500))
        c.onFrame(5250,true,true,false,null,TargetAction.SEARCH)
        val tap = c.onFrame(5500,true,true,false,null,TargetAction.SEARCH).tap
        assertEquals(CombatTap.TARGET,tap)
        c.stop()
        c.onGestureResult(5600,tap!!,true,null)
        for (now in 5750L..8500L step 250) {
            assertNull(c.onFrame(now,true,true,true,98,TargetAction.ATTACK,TargetNameGate.ALLOWED).tap)
        }
        assertEquals(CombatMode.OFF,c.mode)
        assertEquals(0,c.statistics(9000).targetTaps)
    }

    @Test fun noSilentThreeAttemptLimitOrGestureOverflowForTwoHoursAtEveryPreset() {
        for (interval in listOf(500L,1000L,2000L,3500L,10000L)) {
            val c = AutoCombatController()
            val cfg = CombatSettings.safe(120, interval)
            val start = 1_000_000L
            val period = if (interval <= 1000L) 250L else 750L
            c.start(start,cfg)
            var last = 0L
            var count = 0
            for (now in (start + period) until (start+cfg.durationMs) step period) {
                val step = c.onFrame(now,true,true,false,null,TargetAction.SEARCH)
                assertTrue("interval=$interval; now=$now; ${c.status}", c.running)
                if (step.tap == null) continue
                assertEquals(CombatTap.TARGET,step.tap)
                assertTrue(now-last >= interval)
                last = now
                c.onGestureResult(now+80L,requireNotNull(step.tap),true,null)
                count++
            }
            assertTrue(count>100)
            assertTrue(count <= cfg.maxGestures)
            val end = start+cfg.durationMs
            assertNull(c.onFrame(end,true,true,false,null,TargetAction.SEARCH).tap)
            assertFalse(c.running)
            assertEquals(7200L, c.statistics(end+1_000_000).elapsedSeconds)
            assertEquals(count,c.statistics(end).targetTaps)
            assertEquals(0,c.statistics(end).attackTaps)
        }
    }

    @Test fun replayDarkHudMissingButtonsAndAlternatingNamesWithoutUnsafeGestures() {
        val rng = Random(534915)
        for (session in 1..160) {
            val c = AutoCombatController()
            val t = TargetCombatTracker()
            val interval = (1 + session%20)*500L
            c.start(1000L, CombatSettings.safe(120, interval))
            var last = -100000L
            var now = 1000L
            repeat(400) {
                now += rng.nextLong(110L,950L)
                val hud = rng.nextInt(50)!=0
                val buttons = hud && rng.nextInt(8)!=0
                val panel = rng.nextInt(4)!=0
                val hp = if (!panel || rng.nextInt(8)==0) null else rng.nextInt(1,101)
                val name = TargetNameGate.values().random(rng)
                val decision = t.update(hud,panel,hp).action
                val step = c.onFrame(now,hud,buttons,panel,hp,decision,name)
                val tap = step.tap
                if (tap != null) {
                    assertTrue(c.running)
                    assertTrue("touch without complete HUD",hud && buttons)
                    assertTrue("global delay",now-last >= interval)
                    last = now
                    if (tap != CombatTap.TARGET) {
                        assertTrue("no invalid name",name==TargetNameGate.ALLOWED || name==TargetNameGate.UNRESTRICTED)
                        assertTrue("live selected target",panel && hp != null && hp>0)
                        assertEquals(TargetAction.ATTACK,decision)
                    }
                    c.onGestureResult(now+80,tap,true,hp)
                }
                if (!c.running) {
                    c.start(now+80,CombatSettings.safe(120,interval))
                    t.reset()
                    last = -100000L
                }
            }
        }
    }

    @Test fun callbackTimeoutForbidsMoreGesturesUntilManualStart() {
        val c = AutoCombatController()
        c.start(1000,CombatSettings.safe(120,500))
        c.onFrame(1250,true,true,false,null,TargetAction.SEARCH)
        val tap = c.onFrame(1500,true,true,false,null,TargetAction.SEARCH).tap
        assertEquals(CombatTap.TARGET,tap)
        for (now in 1750L..5750L step 250) {
            assertNull(c.onFrame(now,true,true,true,99,TargetAction.ATTACK).tap)
        }
        c.onGestureResult(5800,tap!!,true,null)
        assertEquals(CombatMode.PAUSED,c.mode)
        assertEquals(0,c.statistics(6000).targetTaps)
    }
}
