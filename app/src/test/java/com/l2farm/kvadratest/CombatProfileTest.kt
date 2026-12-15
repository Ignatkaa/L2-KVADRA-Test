package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class CombatProfileTest {
    @Test fun orderAndCooldownAreExplicitAndRoundTrip() {
        val profile = CombatProfile.parse(" 2 : 12, 1:8; 4:3600\n3:1 ")
        assertEquals("2:12,1:8,4:3600,3:1", profile.encode())
        assertEquals(listOf(2, 1, 4, 3), profile.skills.map { it.slot })
        assertEquals(listOf(12, 8, 3600, 1), profile.skills.map { it.cooldownSeconds })
        assertEquals(profile.skills, CombatProfile.parse(profile.encode()).skills)
        assertTrue(CombatProfile.parseOrNull(" \n ")!!.skills.isEmpty())
    }

    @Test fun invalidSettingsDisableAllSlotsRatherThanPartiallyEnablingThem() {
        for (raw in listOf(
            "0:1", "5:1", "1:0", "1:-5", "1:3601", "1:9999999999999", "2:4,5:4",
            "1:8;1:10", "1:10,,2:2", "1:5,", "1:1.5", "foo:7", "1:5" + " ".repeat(257)
        )) {
            assertNull(raw, CombatProfile.parseOrNull(raw))
            assertTrue(raw, CombatProfile.parse(raw).skills.isEmpty())
        }
    }

    @Test fun deniedExactNamesOverrideAllowListAndDenyOnlyStillNeedsFreshOcr() {
        val denied = TargetNamePolicy.parse("Orc; Hot SPRINGS Yeti\n")
        val allowed = TargetNamePolicy.parse("Orc, Orc Shaman")
        assertEquals(TargetNameGate.REJECTED, TargetNamePolicy.decide(allowed, "ORC", denied))
        assertEquals(TargetNameGate.ALLOWED, TargetNamePolicy.decide(allowed, "Orc Shaman", denied))
        assertEquals(TargetNameGate.REJECTED, TargetNamePolicy.decide(allowed, "Goblin", denied))
        assertEquals(TargetNameGate.ALLOWED, TargetNamePolicy.decide(emptySet(), "Goblin", denied))
        assertEquals(TargetNameGate.WAIT, TargetNamePolicy.decide(emptySet(), null, denied))
        assertEquals(TargetNameGate.WAIT, TargetNamePolicy.decide(emptySet(), "   ", denied))
        assertEquals(TargetNameGate.REJECTED,
            TargetNamePolicy.decide(emptySet(), "  hot  springs yeti ", denied))
    }

    @Test fun slotReadinessCannotBeReusedFromMutableCallerSet() {
        val r = SkillRotation(CombatProfile.parse("1:1,2:2"))
        val visible = mutableSetOf(1)
        assertNull(r.observe(100, visible, 90))
        visible.clear()
        visible.add(2)
        assertNull(r.observe(200, visible, 90))
        assertEquals(2, r.observe(300, visible, 90))
    }
}
