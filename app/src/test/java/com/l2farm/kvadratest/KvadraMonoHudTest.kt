package com.l2farm.kvadratest

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class KvadraMonoHudTest {
    private val width = 2000
    private val height = 1110
    private fun readFrame(): IntArray {
        val file = System.getenv("L2_MONO_IMAGE")?.let(::File)
        assumeTrue("Optional RGB24 private replay",file?.isFile == true)
        val bytes = file!!.readBytes()
        require(bytes.size == width*height*3)
        return IntArray(width*height) { i ->
            ((bytes[i*3].toInt() and 255) shl 16) or
            ((bytes[i*3+1].toInt() and 255) shl 8) or (bytes[i*3+2].toInt() and 255)
        }
    }
    private fun inspect(frame: IntArray) =
        KvadraGoldHud.detect(width,height) { x,y -> frame.getOrNull(y*width+x) }

    @Test fun recognizesNewSkinOnTabletWithoutInventingTargetOrHp() {
        val r = checkNotNull(inspect(readFrame()))
        val c = checkNotNull(r.controls)
        assertEquals(GameControlsLayout.KVADRA_MONO,c.layout)
        assertEquals("pillarbox",r.viewport.label)
        assertTrue(r.viewport.touchEligible)
        assertTrue(c.target.x in 1714..1719 && c.target.y in 1054..1060)
        assertTrue(c.attack.x in 1813..1819 && c.attack.y in 945..951)
        assertFalse(r.panel)
        assertNull(r.hp)
    }

    @Test fun rejectsIncompleteShapesAndUntrustedViewport() {
        val f = readFrame()
        val forbidden = listOf(
            intArrayOf(1685,1025,1750,1090), // no reticle; cyan settings remain
            intArrayOf(1776,909,1856,981), // no crossed blades
            intArrayOf(1830,24,1895,90), // no cyan menu
            intArrayOf(1830,455,1895,511), // no cyan settings anchor
            intArrayOf(0,0,75,height) // no verified letterbox
        )
        for (box in forbidden) {
            val changed=f.clone()
            for(y in box[1] until box[3]) for(x in box[0] until box[2])
                changed[y*width+x]=0x808080
            assertNull(inspect(changed)?.controls)
        }
    }
}
