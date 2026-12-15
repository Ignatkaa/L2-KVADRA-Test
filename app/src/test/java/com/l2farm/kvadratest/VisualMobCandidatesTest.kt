package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class VisualMobCandidatesTest {
    private val white=0xffffff
    private val green=0x99e38a
    private val bg=0x0c0c0c

    private fun frame(name: Boolean, level: Boolean, foliage: Boolean=false) =
        VisualMobCandidates.detect(2000,1200) { x,y ->
            when {
                level && y in 718..733 && x in 1353..1404 && x%8<3 -> green
                name && y in 690..705 && x in 1337..1428 && x%8<3 -> white
                foliage && y in 685..780 && x in 1290..1450 -> green
                else -> bg
            }
        }

    @Test fun findsPairedPattern() {
        val c=frame(true,true).single()
        assertTrue(c.levelX in 1374..1384)
        assertEquals(690,c.nameTop)
    }

    @Test fun missingOrLargeGreenAreaIsNotAnObservation() {
        assertTrue(frame(true,false).isEmpty())
        assertTrue(frame(false,true).isEmpty())
        assertTrue(frame(true,false,foliage=true).isEmpty())
    }

    private fun nameLabel(x: Int,y: Int): Int? = when {
        y in 0..15 && x in -44..44 && (x+48)%8<3 -> white
        y in 28..43 && x in -26..26 && (x+32)%8<3 -> green
        else -> null
    }

    @Test fun rejectsLabelsUnderTheHudAndKeepsDistinctCandidates() {
        val found=VisualMobCandidates.detect(2000,1110) { x,y ->
            nameLabel(x-530,y-493) ?: nameLabel(x-1328,y-684) ?:
                nameLabel(x-1005,y-63) ?: nameLabel(x-144,y-640) ?:
                nameLabel(x-650,y-920) ?: nameLabel(x-1903,y-420) ?: bg
        }
        assertEquals(listOf(493,684),found.map { it.nameTop }.sorted())
    }

    @Test fun playerTitleAboveDoesNotBecomePartOfTheNearestName() {
        val found=VisualMobCandidates.detect(2000,1200) { x,y ->
            when {
                y in 604..613 && x in 912..983 && x%6<3 -> white
                y in 622..630 && x in 900..1000 && x%6<3 -> white
                y in 636..644 && x in 935..966 && x%6<3 -> green
                else -> bg
            }
        }
        val c=found.single()
        assertEquals(622,c.nameTop)
        assertEquals(630,c.nameBottom)
    }

    @Test fun solidBarsAreNotTextAndTransparentDataIsUnknown() {
        val found=VisualMobCandidates.detect(2000,1200) { x,y ->
            when {
                y in 690..705 && x in 1337..1428 -> white
                y in 718..733 && x in 1353..1404 -> green
                else -> bg
            }
        }
        assertTrue(found.isEmpty())
        assertTrue(VisualMobCandidates.detect(2000,1200) { _,_ -> null }.isEmpty())
    }

    @Test fun rejectsUnknownGeometryWithoutReadingAndCapsWork() {
        for ((w,h) in listOf(1999 to 1200,2000 to 1120,1200 to 2000)) {
            assertTrue(VisualMobCandidates.detect(w,h) { _,_ -> error("no read") }.isEmpty())
        }
        var samples=0
        val found=VisualMobCandidates.detect(2000,1200) { x,y ->
            samples++
            check(x in 0 until 2000 && y in 0 until 1200)
            if ((x%76)<48 && (y%42)<18 && x%8<3) green else bg
        }
        assertTrue(found.isEmpty())
        assertTrue("Unexpected work on clutter: $samples",samples<500000)
    }
}
