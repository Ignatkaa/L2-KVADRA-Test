package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class FarmRecoveryTest {
    private fun frame(t: Long, death: Boolean = false, town: Boolean = death,
                      alive: Boolean = false, where: String? = null,
                      foreground: Boolean = true, now: Long = t) =
        FarmRecovery.Evidence(t,now,foreground,death,town,alive,where)

    @Test fun followsVerifiedRouteOnceInOrder() {
        val r = FarmRecovery(listOf("town","gate","farm"))
        assertNull(r.observe(frame(100,death=true,town=false)))
        assertNull(r.observe(frame(200,death=true)))
        assertEquals(FarmRecovery.Intent.ToTown,r.observe(frame(300,death=true)))
        assertNull(r.observe(frame(400,death=true)))
        assertNull(r.observe(frame(500,alive=true,where="town")))
        assertEquals(FarmRecovery.Intent.FollowSegment("town","gate"),r.observe(frame(600,alive=true,where="town")))
        assertNull(r.observe(frame(700,alive=true,where="town")))
        assertNull(r.observe(frame(800,alive=true,where="gate")))
        assertEquals(FarmRecovery.Intent.FollowSegment("gate","farm"),r.observe(frame(900,alive=true,where="gate")))
        assertNull(r.observe(frame(1000,alive=true,where="farm")))
        assertNull(r.observe(frame(1100,alive=true,where="farm")))
        assertEquals(FarmRecovery.Phase.ARRIVED,r.phase)
    }

    @Test fun staleDuplicateAndContradictoryEvidenceDoesNotIssueTown() {
        val r=FarmRecovery(listOf("town","farm"))
        assertNull(r.observe(frame(100,death=true)))
        assertNull(r.observe(frame(100,death=true)))
        assertNull(r.observe(frame(200,death=true,now=601)))
        assertNull(r.observe(frame(700,death=true,alive=true)))
        assertNull(r.observe(frame(800,death=true)))
        assertEquals(FarmRecovery.Intent.ToTown,r.observe(frame(900,death=true)))
    }

    @Test fun routeMismatchTimeoutAndLostForegroundPause() {
        for (f in listOf(frame(300,alive=true,where="wrong"),frame(1300),frame(300,foreground=false))) {
            val r=FarmRecovery(listOf("town","farm"),1_000)
            r.observe(frame(100,death=true))
            r.observe(frame(200,death=true))
            assertNull(r.observe(f))
            assertEquals(FarmRecovery.Phase.PAUSED,r.phase)
        }
    }

    private fun ready(
        townTimeoutMs: Long = 45_000L,
        segmentTimeoutMs: Long = 30_000L
    ): FarmRecovery {
        val r = FarmRecovery(listOf("town","gate","farm"),
            townTimeoutMs=townTimeoutMs,segmentTimeoutMs=segmentTimeoutMs)
        assertNull(r.observe(frame(100,death=true)))
        assertEquals(FarmRecovery.Intent.ToTown,r.observe(frame(200,death=true)))
        return r
    }

    private fun reachTown(r: FarmRecovery): FarmRecovery.Intent.FollowSegment {
        assertNull(r.observe(frame(300,alive=true,where="town")))
        val command=FarmRecovery.Intent.FollowSegment("town","gate")
        assertEquals(command,r.observe(frame(400,alive=true,where="town")))
        return command
    }

    @Test fun noFalseReturnFromOneFrameHostileHpOrAmbiguousDialog() {
        val r=FarmRecovery(listOf("town","farm"))
        for (f in listOf(frame(100,town=true), frame(200), frame(300,death=true),
                frame(310,death=true),frame(320,death=true,alive=true),
                frame(400,death=true),frame(500,death=true,town=false),
                frame(600,death=true),frame(3200,death=true))) {
            assertNull(r.observe(f))
        }
        assertEquals(FarmRecovery.Phase.WATCHING,r.phase)
        assertNull(r.observe(frame(3300,death=true).copy(blockedScene=true)))
        assertEquals(FarmRecovery.PauseReason.AMBIGUOUS_SCENE,r.pauseReason)
        assertNull(r.observe(frame(3500,death=true)))
    }

    @Test fun watchdogWorksWithoutNewFramesAndRejectsBackwardClock() {
        val r = ready()
        r.timeCheck(2700)
        assertEquals(FarmRecovery.Phase.WAIT_TOWN,r.phase)
        r.timeCheck(2701)
        assertEquals(FarmRecovery.PauseReason.STALE_STREAM,r.pauseReason)
        assertNull(r.observe(frame(2800,alive=true,where="town")))
        val c = ready()
        c.timeCheck(199)
        assertEquals(FarmRecovery.PauseReason.CLOCK,c.pauseReason)
        val d = ready()
        assertNull(d.observe(frame(1000,now=900,alive=true,where="town")))
        assertNull(d.observe(frame(1100,alive=true,where="town")))
        assertEquals(FarmRecovery.Phase.WAIT_TOWN,d.phase)
    }

    @Test fun aDelayedFrameCannotConfirmAPostRequestTransition() {
        val r=FarmRecovery(listOf("town","farm"))
        r.observe(frame(100,death=true))
        assertEquals(FarmRecovery.Intent.ToTown,r.observe(frame(200,death=true,now=500)))
        assertNull(r.observe(frame(300,now=550,alive=true,where="town")))
        assertNull(r.observe(frame(600,alive=true,where="town")))
        assertEquals(FarmRecovery.Phase.WAIT_TOWN,r.phase)
        assertEquals(FarmRecovery.Intent.FollowSegment("town","farm"),
            r.observe(frame(700,alive=true,where="town")))
    }

    @Test fun oneRequestPerLegEvenWhenVisualStateDoesNotChange() {
        val r=ready()
        assertEquals("town",r.expectedCheckpoint)
        for(t in 3L..8L) assertNull(r.observe(frame(t*100,death=true)))
        r.observe(frame(900,alive=true,where="town"))
        assertEquals(FarmRecovery.Intent.FollowSegment("town","gate"),
            r.observe(frame(1000,alive=true,where="town")))
        assertEquals("gate",r.expectedCheckpoint)
        for(t in 11L..21L) assertNull(r.observe(frame(t*100,alive=true,where="town")))
        assertNull(r.observe(frame(2200,alive=true,where="farm")))
        assertEquals(FarmRecovery.PauseReason.UNEXPECTED_LANDMARK,r.pauseReason)
        assertNull(r.expectedCheckpoint)
    }

    @Test fun isolatedTownAndLegTimeoutAreTerminal() {
        val town=ready(townTimeoutMs=1_000L)
        town.timeCheck(1200)
        assertEquals(FarmRecovery.PauseReason.TOWN_TIMEOUT,town.pauseReason)
        val r=ready(segmentTimeoutMs=1_000L)
        reachTown(r)
        r.timeCheck(1400)
        assertEquals(FarmRecovery.PauseReason.SEGMENT_TIMEOUT,r.pauseReason)
        assertNull(r.observe(frame(1500,alive=true,where="gate")))
        assertNull(r.observe(frame(1600,alive=true,where="gate")))
    }

    @Test fun terminalOnCancellationSecondDeathOrContradictoryLife() {
        val r=ready()
        reachTown(r)
        assertNull(r.observe(frame(500,death=true)))
        assertEquals(FarmRecovery.PauseReason.DIED_AGAIN,r.pauseReason)
        val a=ready()
        assertNull(a.observe(frame(300,town=true,alive=true,where="town")))
        assertEquals(FarmRecovery.PauseReason.AMBIGUOUS_SCENE,a.pauseReason)
        val b=ready()
        b.stop()
        assertNull(b.observe(frame(400,alive=true,where="town")))
        assertNull(b.observe(frame(500,alive=true,where="town")))
        assertEquals(FarmRecovery.PauseReason.STOP,b.pauseReason)
    }

    @Test fun rejectionOfCurrentCommandStopsButOldResultIsIgnored() {
        val town=ready()
        town.reject(FarmRecovery.Intent.ToTown)
        assertEquals(FarmRecovery.PauseReason.REQUEST_FAILED,town.pauseReason)
        val r=ready()
        val segment=reachTown(r)
        r.reject(FarmRecovery.Intent.ToTown)
        assertEquals(FarmRecovery.Phase.RETURNING,r.phase)
        r.reject(segment)
        assertEquals(FarmRecovery.PauseReason.REQUEST_FAILED,r.pauseReason)
    }

    @Test fun invalidRoutesAreRefusedAndMutableRoutesAreSnapshotted() {
        for(route in listOf(emptyList(),listOf("farm"),listOf("town"," "),
                listOf("Town","town"),listOf("town","farm "),List(31) { "p$it" })) {
            assertThrows(IllegalArgumentException::class.java) { FarmRecovery(route) }
        }
        val copy=mutableListOf("town","farm")
        val r=FarmRecovery(copy)
        copy.clear()
        r.observe(frame(100,death=true))
        r.observe(frame(200,death=true))
        assertEquals("town",r.expectedCheckpoint)
    }
}
