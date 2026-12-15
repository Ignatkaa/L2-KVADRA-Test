package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class TargetZeroDetectorTest {
    private val pos = TargetBarPosition.RIGHT_980

    // Synthetic outlines, not archived game artwork.
    private fun sample(x: Int, y: Int): Int {
        val dx = x - 1141
        val dy = y - 75
        val zero = (dx in -11..-4 && (dy == 0 || dy == 12)) ||
            ((dx == -11 || dx == -4) && dy in 1..11)
        val upper = (dx in 0..3 && (dy == 0 || dy == 6)) ||
            ((dx == 0 || dx == 3) && dy in 1..5)
        val lower = (dx in 8..12 && (dy == 6 || dy == 12)) ||
            ((dx == 8 || dx == 12) && dy in 7..11)
        val slash = dy in 0..12 && dx == 9 - (dy + 1) / 2
        return if (zero || upper || lower || slash) 0xeeeeee else 0x591722
    }

    @Test fun explicitZeroRequiresBothTroughAndGlyphs() {
        assertTrue(TargetZeroDetector.matches(2000,1110,pos,::sample))
        assertTrue(TargetZeroDetector.matches(2000,1110,TargetBarPosition.LEFT_755) { x,y ->
            sample(x+225,y)
        })
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { _,_ -> 0x591722 })
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { x,y ->
            if (x >= 1140 && y>=75) 0x591722 else sample(x,y)
        })
    }

    @Test fun positiveOrAmbiguousHpNeverCountsAsZero() {
        // The first pixel of the fill, missing sample, a crossed zero or a
        // wider two-digit value all veto a candidate.
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { x,y ->
            if (x==981 && y==72) 0xb9041f else sample(x,y)
        })
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { x,y ->
            if (x==1030 && y==73) null else sample(x,y)
        })
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { x,y ->
            if (x in 1131..1136 && y==81) 0xffffff else sample(x,y)
        })
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { x,y ->
            if (x==1125 && y in 75..87) 0xffffff else sample(x,y)
        })
    }

    @Test fun noPanelOrUnsupportedDimensionsNeverGuessZero() {
        assertFalse(TargetZeroDetector.matches(2000,1110,null,::sample))
        assertFalse(TargetZeroDetector.matches(2000,1200,pos,::sample))
        assertFalse(TargetZeroDetector.matches(1110,2000,pos,::sample))
        assertFalse(TargetZeroDetector.matches(2000,1110,pos) { _,_ -> 0 })
    }
}
