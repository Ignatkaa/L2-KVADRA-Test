package com.l2farm.kvadratest

import org.junit.Test
import org.junit.Assert.*

class SkillTemplateTest {
    private fun sample(x: Int, y: Int) = (((x + 2*y) % 70) * 0x030303) and 0xffffff
    private fun template() = requireNotNull(SkillTemplate.fromPixels(2000,1110,1500,1000,::sample))

    @Test fun roundTripAndIdenticalIcon() {
        val t = template()
        val saved = SkillTemplate.parse(t.encode())
        assertEquals(t,saved)
        assertTrue(saved!!.matches(2000,1110,::sample))
    }

    @Test fun cannotTapOnDifferentResolutionOrUnrecognizedIcon() {
        val t = template()
        assertFalse(t.matches(2000,1200,::sample))
        assertFalse(t.matches(2000,1110) { _,_ -> 0xEEEEEE })
        assertFalse(t.matches(2000,1110) { x,y -> if (x==1500) null else sample(x,y) })
    }

    @Test fun rejectsFlatPatchAndOffBounds() {
        assertNull(SkillTemplate.fromPixels(2000,1110,1500,1000) { _,_ -> 0x222222 })
        assertNull(SkillTemplate.fromPixels(2000,1110,10,1095,::sample))
        assertNull(SkillTemplate.fromPixels(2000,1110,1300,400,::sample))
        assertNull(SkillTemplate.parse("2000,1110,1500,1000:10,20,30"))
    }
}
