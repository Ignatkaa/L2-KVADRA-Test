package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

/** Deterministic capture/callback replay. Milliseconds all use the same test clock. */
class CombatRotationTest {
    private val slots = setOf(1, 2, 3, 4)

    private fun AutoCombatController.frame(
        t: Long, hp: Int? = 98, visible: Set<Int> = slots,
        panel: Boolean = true, hud: Boolean = true, controls: Boolean = true,
        gate: TargetNameGate = TargetNameGate.UNRESTRICTED, name: String? = null,
        loot: Boolean = false, acquired: Long = t,
        action: TargetAction = when {
            !hud -> TargetAction.HUD_UNAVAILABLE
            !panel -> TargetAction.SEARCH
            hp == null || hp <= 0 -> TargetAction.VERIFY_TARGET
            else -> TargetAction.ATTACK
        }
    ) = onFrame(t, hud, controls, panel, hp, action, gate, visible, acquired, name, loot)

    /** Regardless of skill visibility, the first gesture must be a basic attack. */
    private fun watching(
        profile: String = "2:2,1:8", interval: Long = 500L,
        name: String? = null, visible: Set<Int> = slots
    ): AutoCombatController {
        val c = AutoCombatController()
        c.start(0, CombatSettings.safe(120, interval), CombatProfile.parse(profile))
        val gate = if (name == null) TargetNameGate.UNRESTRICTED else TargetNameGate.ALLOWED
        assertNull(c.frame(250, visible = visible, gate = gate, name = name).tap)
        assertNull(c.frame(500, visible = visible, gate = gate, name = name).tap)
        val attack = c.frame(1250, visible = visible, gate = gate, name = name)
        assertEquals(CombatTap.ATTACK, attack.tap)
        assertNull(attack.skillSlot)
        c.onGestureResult(1350, CombatTap.ATTACK, true, 98, attack.requestId)
        assertEquals(CombatMode.WATCH_ATTACK, c.mode)
        return c
    }

    @Test fun firstSkillNeedsTwoReducedHpReadingsThenPriorityAndIndependentCooldowns() {
        val c = watching()
        assertNull(c.frame(1500, 97).tap)
        assertNull(c.frame(1750, 95).tap)
        val first = c.frame(2000, 94)
        assertEquals(CombatTap.SKILL, first.tap)
        assertEquals(2, first.skillSlot)
        assertEquals(0, c.statistics(2000).skillTaps)
        assertNull(c.frame(2120, 93).tap) // Pending gesture: no queue.
        c.onGestureResult(2200, CombatTap.SKILL, true, 94, first.requestId)
        assertNull(c.frame(2400, 92).tap)
        val next = c.frame(2600, 91)
        assertEquals(1, next.skillSlot)
        c.onGestureResult(2700, CombatTap.SKILL, true, 91, next.requestId)
        assertNull(c.frame(3100, 90).tap)
        assertNull(c.frame(4199, 88).tap) // 2 s from completion, not request.
        assertEquals(2, c.frame(4200, 87).skillSlot)
        assertEquals(2, c.statistics(4200).skillTaps)
        assertEquals(1, c.statistics(4200).attackTaps)
        assertEquals(1, c.statistics(4200).damageObservations)
    }

    @Test fun missingOrUncalibratedSlotsNeverBlockBasicAttackOrTurnIntoExtraAttack() {
        for (profile in listOf("", "2:3", "2:3,2:4")) {
            val c = watching(profile, visible = emptySet())
            for (i in 1..10) assertNull(c.frame(1500L + i * 250L, 90 - i, setOf(1)).tap)
            assertEquals(1, c.sentGestures)
        }
    }

    @Test fun noSingleFrameMatchAndUnavailableTopPriorityDoesNotBlockAnotherSlot() {
        val c = watching()
        assertNull(c.frame(1550, 81, setOf(2)).tap)
        assertNull(c.frame(1800, 79, setOf(1)).tap)
        assertEquals(1, c.frame(2050, 77, setOf(1, 2)).skillSlot)
    }

    @Test fun unchangedTargetHpDoesNotCauseRepeatedSkillRequests() {
        val c = watching("1:1,2:1")
        assertNull(c.frame(1500, 90).tap)
        val first = c.frame(1750, 90)
        assertEquals(1, first.skillSlot)
        c.onGestureResult(1800, CombatTap.SKILL, true, 90, first.requestId)
        assertNull(c.frame(2050, 90).tap)
        val second = c.frame(2900, 90)
        assertEquals(2, second.skillSlot)
        c.onGestureResult(3000, CombatTap.SKILL, true, 90, second.requestId)
        for (i in 1..6) assertNull(c.frame(3000L + i * 500L, 90).tap)
        assertEquals(1, c.frame(6300, 89).skillSlot)
    }

    @Test fun evenReadySkillsRespectGlobalInterval() {
        for (gap in listOf(500L, 1000L, 2000L)) {
            val c = watching(interval = gap)
            assertNull(c.frame(1500, 91).tap)
            assertNull(c.frame(1250 + gap - 1, 89).tap)
            assertEquals(CombatTap.SKILL, c.frame(1250 + gap, 88).tap)
        }
    }

    @Test fun invalidOrInterruptedEvidenceCannotCompleteTwoFrameSkillConfirmation() {
        val interruptions: List<(AutoCombatController) -> CombatStep> = listOf(
            { it.frame(1750, 80, hud = false) },
            { it.frame(1750, 80, controls = false) },
            { it.frame(1750, null, panel = false) },
            { it.frame(1750, null) },
            { it.frame(1750, 0) },
            { it.frame(1750, 80, gate = TargetNameGate.WAIT) },
            { it.frame(1750, 80, action = TargetAction.VERIFY_TARGET) },
            { it.frame(1750, 80, action = TargetAction.ACQUIRING) },
            { it.frame(1750, 80, acquired = 1500) },
            { it.frame(1750, 80, acquired = 1800) },
            { it.frame(1750, 80, acquired = 700) }
        )
        for ((i, interrupt) in interruptions.withIndex()) {
            val c = watching()
            assertNull(c.frame(1500, 85).tap)
            assertNull("invalid frame $i", interrupt(c).tap)
            assertNull("first recovered frame $i", c.frame(2000, 79).tap)
            assertEquals("reconfirmed $i", CombatTap.SKILL, c.frame(2250, 78).tap)
        }
    }

    @Test fun suddenRiseRelativeToLastHpNotJustInitialHpPauses() {
        val c = watching()
        assertNull(c.frame(1550, 9).tap)
        assertNull(c.frame(1850, 98).tap)
        assertEquals(CombatMode.PAUSED, c.mode)
        assertEquals(1, c.sentGestures)
    }

    @Test fun differentPermittedNameOrRejectedNameStopsSkills() {
        for (gate in listOf(TargetNameGate.ALLOWED, TargetNameGate.REJECTED)) {
            val c = watching(name = "Orc")
            c.frame(1500, 88, gate = TargetNameGate.ALLOWED, name = " ORC ")
            assertNull(c.frame(1750, 85, gate = gate, name = "Orc Shaman").tap)
            assertEquals(CombatMode.PAUSED, c.mode)
            assertEquals(0, c.statistics(1750).skillTaps)
        }
    }

    @Test fun noSkillCallbackCanResetNinetySecondTargetWatchdog() {
        val c = watching("1:1")
        for (i in 1..89) {
            val time = 1350 + i * 1000L
            val step = c.frame(time, 98 - i)
            if (step.tap != null) {
                assertEquals(CombatTap.SKILL, step.tap)
                c.onGestureResult(time + 100, requireNotNull(step.tap), true, 98 - i, step.requestId)
            }
        }
        assertTrue(c.statistics(91349).skillTaps > 10)
        assertNull(c.frame(91350, 7).tap)
        assertEquals(CombatMode.PAUSED, c.mode)
    }

    @Test fun controlsTimeoutIsContinuousAbsenceNotTimeSinceAttack() {
        val c = watching("")
        c.frame(1500, 88)
        c.frame(1750, 84)
        assertNull(c.frame(22000, 70, controls = false).tap)
        assertTrue(c.running)
        c.frame(22250, 68)
        c.frame(22500, 68, controls = false)
        c.frame(37499, 68, controls = false)
        assertTrue(c.running)
        c.frame(37500, 68, controls = false)
        assertEquals(CombatMode.PAUSED, c.mode)
    }

    @Test fun duplicatePreGestureStaleAndFutureFramesCannotCreateTouches() {
        val c = AutoCombatController()
        c.start(500, CombatSettings.safe(1, 500))
        fun blank(t: Long, at: Long) = c.frame(t, null, panel = false, acquired = at)
        assertNull(blank(600, 490).tap)
        assertNull(blank(800, 700).tap)
        assertNull(blank(1100, 700).tap)
        assertNull(blank(1300, 1400).tap)
        assertNull(blank(3000, 1550).tap)
        assertNull(blank(3300, 3290).tap)
        val tap = blank(3550, 3540)
        assertEquals(CombatTap.TARGET, tap.tap)
        c.onGestureResult(3650, tap.tap!!, true, null, tap.requestId)
        assertNull(c.frame(3790, 88, acquired = 3600).tap)
        assertNull(c.frame(4050, 87).tap)
        assertNotEquals(CombatMode.READY_ATTACK, c.mode)
    }

    @Test fun stopAndRestartCannotAcceptOldCallbackOfSameType() {
        val c = AutoCombatController()
        c.start(0)
        c.frame(250, null, panel = false)
        val old = c.frame(500, null, panel = false)
        c.stop()
        c.onGestureResult(540, CombatTap.TARGET, true, null, old.requestId)
        assertEquals(CombatMode.OFF, c.mode)
        c.start(600)
        c.frame(850, null, panel = false)
        val current = c.frame(1100, null, panel = false)
        assertNotEquals(old.requestId, current.requestId)
        c.onGestureResult(1200, CombatTap.TARGET, true, null, old.requestId)
        assertEquals(0, c.statistics(1200).targetTaps)
        c.onGestureResult(1250, CombatTap.TARGET, true, null, current.requestId)
        c.onGestureResult(1300, CombatTap.TARGET, true, null, current.requestId)
        assertEquals(1, c.statistics(1300).targetTaps)
    }

    @Test fun expiredOrCancelledSkillIsNeverRetriedAndBackwardsClockPauses() {
        for (case in 0..2) {
            val c = watching()
            c.frame(1500, 80)
            val s = c.frame(1750, 78)
            assertEquals(CombatTap.SKILL, s.tap)
            when (case) {
                0 -> c.onGestureResult(1800, s.tap!!, false, 78, s.requestId)
                1 -> c.onGestureResult(5750, s.tap!!, true, 78, s.requestId)
                else -> c.timeCheck(1700)
            }
            assertEquals(CombatMode.PAUSED, c.mode)
            assertEquals(0, c.statistics(6100).skillTaps)
            assertNull(c.frame(6500, 70).tap)
        }
    }

    @Test fun twoHourEmptySearchHasNoAttemptCapOrGapViolations() {
        for (gap in listOf(500L, 1000L, 2000L)) {
            val c = AutoCombatController()
            c.start(0, CombatSettings.safe(120, gap), CombatProfile.parse("2:12,1:8"))
            var previous = -gap
            var count = 0
            for (t in 250L until 7_200_000L step 250L) {
                val s = c.frame(t, null, panel = false)
                assertTrue(c.running)
                if (s.tap == null) continue
                assertEquals(CombatTap.TARGET, s.tap)
                assertTrue(t - previous >= gap)
                previous = t
                count++
                c.onGestureResult(t + 80L, CombatTap.TARGET, true, null, s.requestId)
            }
            assertTrue(count > 2000)
            assertEquals(count, c.statistics(7_200_000).targetTaps)
            assertNull(c.frame(7_200_000, null, panel = false).tap)
            assertEquals(CombatMode.PAUSED, c.mode)
        }
    }

    @Test fun cooldownSurvivesTargetChangeButHpProgressIsPerTarget() {
        val c = watching("1:4")
        c.frame(1500, 40)
        val first = c.frame(1750, 37)
        assertEquals(1, first.skillSlot)
        c.onGestureResult(1850, CombatTap.SKILL, true, 37, first.requestId)
        c.frame(2100, null, panel = false)
        c.frame(2350, null, panel = false)
        c.frame(2600, 99)
        c.frame(2850, 99)
        val next = c.frame(3350, 99)
        assertEquals(CombatTap.ATTACK, next.tap)
        c.onGestureResult(3450, CombatTap.ATTACK, true, 99, next.requestId)
        assertNull(c.frame(3700, 92).tap)
        assertNull(c.frame(3950, 90).tap)
        assertNull(c.frame(5849, 88).tap)
        assertEquals(1, c.frame(5850, 87).skillSlot)
    }

    @Test fun frameOlderThanDispatchLimitAndLongBlindGapsResetAllConfirmations() {
        val c = watching()
        assertNull(c.frame(1500, 75).tap)
        assertNull(c.frame(2000, 74, acquired = 1599).tap)
        assertNull(c.frame(2250, 73).tap)
        assertNull(c.frame(4751, 72).tap)
        assertEquals(CombatTap.SKILL, c.frame(5001, 71).tap)
    }

    @Test fun stopDropsInFlightSkillAndOwnScreenResetsEvidence() {
        val c = watching()
        c.frame(1500, 75)
        c.onOwnUi(1600)
        assertNull(c.frame(1750, 74).tap)
        val skill = c.frame(2000, 73)
        assertEquals(CombatTap.SKILL, skill.tap)
        c.stop()
        c.onGestureResult(2100, CombatTap.SKILL, true, 73, skill.requestId)
        assertEquals(0, c.statistics(3000).skillTaps)
        assertEquals(CombatMode.OFF, c.mode)
        assertNull(c.frame(3500, 60).tap)
    }
}
