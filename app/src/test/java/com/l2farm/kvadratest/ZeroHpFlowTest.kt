package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class ZeroHpFlowTest {
    private fun started(interval: Long = 500L): AutoCombatController =
        AutoCombatController().apply {
            start(0, CombatSettings.safe(10, interval), CombatProfile.parse("1:2"))
        }

    private fun AutoCombatController.read(
        now: Long, hp: Int? = 0, loot: Boolean = true, name: String? = "Orc",
        gate: TargetNameGate = TargetNameGate.ALLOWED, panel: Boolean = true,
        hud: Boolean = true, controls: Boolean = true, frameAt: Long = now,
        action: TargetAction = when {
            !panel -> TargetAction.SEARCH
            hp == null || hp <= 0 -> TargetAction.VERIFY_TARGET
            else -> TargetAction.ATTACK
        }
    ) = onFrame(now, hud, controls, panel, hp, action, gate, setOf(1), frameAt, name, loot)

    private fun attacking(interval: Long = 500L): AutoCombatController {
        val c = started(interval)
        c.read(250, 12)
        c.read(500, 10)
        val attack = c.read(1250, 9)
        assertEquals(CombatTap.ATTACK, attack.tap)
        c.onGestureResult(1350, CombatTap.ATTACK, true, 9, attack.requestId)
        return c
    }

    @Test fun consecutiveZerosAllowAtMostOneOptionalPickupThenTargetNoRepeat() {
        val c = attacking()
        assertNull(c.read(1500).tap)
        assertEquals(0, c.statistics(1500).zeroHpObservations)
        val loot = c.read(1750)
        assertEquals(CombatTap.LOOT, loot.tap)
        assertNull(loot.skillSlot)
        assertEquals(1, c.statistics(1750).zeroHpObservations)
        assertEquals(0, c.statistics(1750).lootTaps)
        assertNull(c.read(1830).tap)
        c.onGestureResult(1900, CombatTap.LOOT, true, 0, loot.requestId)
        assertNull(c.read(2100).tap)
        val target = c.read(2350)
        assertEquals(CombatTap.TARGET, target.tap)
        c.onGestureResult(2450, CombatTap.TARGET, true, 0, target.requestId)
        c.read(2650)
        assertEquals(CombatTap.TARGET, c.read(2900).tap)
        val stats = c.statistics(2900)
        assertEquals(1, stats.zeroHpObservations)
        assertEquals(1, stats.lootTaps)
        assertEquals(0, stats.lostPanels)
    }

    @Test fun withoutCalibrationTwoZerosSelectNextAndStillCountOnce() {
        val c = attacking()
        assertNull(c.read(1500, loot = false).tap)
        assertEquals(CombatTap.TARGET, c.read(1750, loot = false).tap)
        assertEquals(1, c.statistics(1750).zeroHpObservations)
        assertEquals(0, c.statistics(1750).lootTaps)
    }

    @Test fun unrelatedAlreadyZeroTargetMayBeSkippedButNotCountedOrLooted() {
        val c = started()
        assertNull(c.read(250).tap)
        assertEquals(CombatTap.TARGET, c.read(500).tap)
        assertEquals(0, c.statistics(500).zeroHpObservations)
    }

    @Test fun noGestureBeforeGlobalIntervalAndNoSecondCreditWhileWaiting() {
        val c = attacking(2000)
        for (t in 1500L..3000L step 250) assertNull(c.read(t).tap)
        assertEquals(1, c.statistics(3000).zeroHpObservations)
        assertEquals(CombatTap.LOOT, c.read(3250).tap)
        assertEquals(1, c.statistics(3250).zeroHpObservations)
    }

    @Test fun lostButtonEvenOnceWhileWaitingSuppressesLootNotSearch() {
        for (lostAt in listOf(1500L, 1750L, 2250L, 3250L)) {
            val c = attacking(2000)
            for (t in 1500L..3000L step 250) assertNull(c.read(t, loot = t != lostAt).tap)
            assertEquals(CombatTap.TARGET, c.read(3250, loot = lostAt != 3250L).tap)
            assertEquals(1, c.statistics(3250).zeroHpObservations)
        }
    }

    @Test fun lossUnknownOcrOrStaleFrameCannotYieldLoot() {
        val broken: List<(AutoCombatController) -> CombatStep> = listOf(
            { it.read(1750, null) },
            { it.read(1750, null, panel = false) },
            { it.read(1750, gate = TargetNameGate.WAIT, name = null) },
            { it.read(1750, frameAt = 1500) },
            { it.read(1750, hud = false) },
            { it.read(1750, controls = false) },
            { it.read(1750, action = TargetAction.ATTACK) }
        )
        for ((i, interrupt) in broken.withIndex()) {
            val c = attacking()
            assertNull(c.read(1500).tap)
            assertNull("invalid frame $i", interrupt(c).tap)
            assertNull("only one fresh zero $i", c.read(2000).tap)
            assertEquals("unrelated zero $i", CombatTap.TARGET, c.read(2250).tap)
            assertEquals(0, c.statistics(2250).zeroHpObservations)
        }
    }

    @Test fun unrelatedOrDeniedNamePausesWithoutCounting() {
        for (gate in listOf(TargetNameGate.ALLOWED, TargetNameGate.REJECTED)) {
            val c = attacking()
            assertNull(c.read(1500).tap)
            assertNull(c.read(1750, name = "Orc Shaman", gate = gate).tap)
            assertEquals(CombatMode.PAUSED, c.mode)
            assertEquals(0, c.statistics(1750).zeroHpObservations)
        }
    }

    @Test fun disappearingPanelAfterOneZeroDoesNotProveDefeat() {
        val c = attacking()
        assertNull(c.read(1500).tap)
        assertNull(c.read(1750, null, panel = false).tap)
        assertNull(c.read(2000, null, panel = false).tap)
        assertEquals(1, c.statistics(2000).lostPanels)
        assertEquals(0, c.statistics(2000).zeroHpObservations)
        assertEquals(CombatTap.TARGET, c.read(2250, null, panel = false).tap)
    }

    @Test fun pickupCancellationDoesNotRetry() {
        val c = attacking()
        c.read(1500)
        val loot = c.read(1750)
        c.onGestureResult(1850, CombatTap.LOOT, false, 0, loot.requestId)
        assertEquals(CombatMode.PAUSED, c.mode)
        assertNull(c.read(2500).tap)
        assertEquals(0, c.statistics(2500).lootTaps)
    }

    @Test fun losingContinuityBeforeDueCancelsAnyDeferredPickup() {
        val c = attacking(2000)
        c.read(1500)
        c.read(1750)
        assertEquals(1, c.statistics(1750).zeroHpObservations)
        c.read(2000, null, panel = false)
        c.read(2500)
        assertEquals(CombatTap.TARGET, c.read(3250).tap)
        assertEquals(1, c.statistics(3250).zeroHpObservations)
    }

    @Test fun noOcrWithoutFilterPermitsSearchButCannotTransferAnotherTargetsCredit() {
        val c = attacking()
        assertNull(c.read(1500, gate = TargetNameGate.UNRESTRICTED, name = null).tap)
        assertEquals(CombatTap.TARGET,
            c.read(1750, gate = TargetNameGate.UNRESTRICTED, name = null).tap)
        assertEquals(0, c.statistics(1750).zeroHpObservations)
    }

    @Test fun stallLongerThanWatchdogBetweenZeroReadingsNeverArmsLoot() {
        val c = attacking()
        assertNull(c.read(1500).tap)
        assertNull(c.read(4010).tap)
        assertEquals(CombatTap.TARGET, c.read(4260).tap)
        assertEquals(0, c.statistics(4260).zeroHpObservations)
    }
}
