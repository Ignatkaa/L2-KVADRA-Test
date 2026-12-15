package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class KvadraGoldHudTest {
    private val target = intArrayOf(-20,-14,-18,-10,-14,-6,-10,-4,-8,0,
        -4,4,0,6,6,8,10,12,14,14,20,-12,18,-8,14,-6,12,-4,10,-2,
        6,2,2,4,-4,8,-10,12,-10,16)
    private val targetRed = intArrayOf(-6,-14,0,-14,4,-14,-4,-10,4,-10,
        -34,-6,-32,0,-34,6,-34,12,34,-4,32,0,34,6,32,12,0,22,0,28)
    private val settingsGlyph = intArrayOf(0,-35, 15,-35, 0,-25, -10,-25, 20,-25,
        -15,-20, 20,-20, 0,-10, 0,-5, -15,0, 10,0, -5,5, 0,10, 0,15)
    private val sword = intArrayOf(25,-25, 20,-20, 15,-15, 10,-10, 10,-5,
        0,0,-5,5,-10,10,-15,15,-20,20,-25,25,-30,30)
    private val ring = intArrayOf(-30,-40,-20,-40,-30,-30,-20,0,-15,0,
        10,0,-5,15,0,15,20,40,25,40,30,30,35,20,40,10,30,35)
    private val info = intArrayOf(0,-15,0,-5,0,0,0,5,0,10)
    private val cross = intArrayOf(-5,-5,5,-5,0,0,-5,5,5,5)

    private fun read(label: String, hasTarget: Boolean = true, hasSword: Boolean = true,
                     panel: Boolean = true, fill: Int = 269): KvadraGoldHud.Reading? {
        val width=2000
        val height=if(label=="full") 1200 else 1110
        val v=when(label) {
            "pillarbox" -> KvadraGoldHud.Viewport(.925,.925,75,true,label)
            "stretch" -> KvadraGoldHud.Viewport(1.0,.925,0,false,label)
            else -> KvadraGoldHud.Viewport(1.0,1.0,0,label=="full",label)
        }
        val points=mutableMapOf<Int,Int>()
        fun point(x: Int,y: Int,c: Int) {
            if(v.x(x) in 0 until width && v.y(y) in 0 until height)
                points[v.y(y)*width+v.x(x)]=c
        }
        fun draw(x: Int,y: Int,p: IntArray,c: Int) {
            for(i in p.indices step 2) point(x+p[i],y+p[i+1],c)
        }
        draw(1932,534,settingsGlyph,0xd4b565)
        if(hasTarget) {
            draw(1502,1138,target,0xd4b565)
            draw(1502,1138,targetRed,0xa10a17)
        }
        if(hasSword) {
            draw(1882,1027,sword,0xd4b565)
            draw(1882,1027,ring,0xa10a17)
        }
        if(panel) {
            draw(1378,86,info,0xd4b565)
            draw(1467,86,cross,0xd4b565)
            for(y in 77..100) for(x in 1058 until 1058+fill) point(x,y,0xa10a17)
        }
        return KvadraGoldHud.detect(width,height) { x,y ->
            points[y*width+x] ?: if(label=="pillarbox" && (x<75 || x>=1925)) 0 else 0x20201f
        }
    }

    @Test fun exactFrameAndLetterboxMapToRealButtons() {
        for(label in listOf("full","pillarbox")) {
            val r=checkNotNull(read(label))
            assertTrue(r.viewport.touchEligible)
            val h=if(label=="full") 1200 else 1110
            val t=checkNotNull(TouchCoordinateMapper.map(checkNotNull(r.controls).target,2000,h,2000,1200))
            val a=checkNotNull(TouchCoordinateMapper.map(checkNotNull(r.controls).attack,2000,h,2000,1200))
            assertEquals(ScreenTapPoint(1502,1138),t.point)
            assertEquals(ScreenTapPoint(1882,1027),a.point)
            assertEquals(100,r.hp)
        }
    }
    @Test fun alternateProjectionIsObservationOnly() {
        for(label in listOf("stretch","crop")) {
            val r=checkNotNull(read(label))
            assertFalse(r.viewport.touchEligible)
            assertEquals(100,r.hp)
            if(label=="crop") assertNull(r.controls)
        }
    }
    @Test fun missingKeyDoesNotProduceCoordinates() {
        val settingsOnly = checkNotNull(read("full",hasTarget=false))
        assertEquals(100,settingsOnly.hp)
        assertNull(settingsOnly.controls)
        assertNull(read("full",hasSword=false))
        assertNull(KvadraGoldHud.detect(1280,720) { _,_ -> 0x202020 })
    }
    @Test fun absenceAndZeroAreNotAssumed() {
        val no=checkNotNull(read("full",panel=false))
        assertFalse(no.panel)
        assertNull(no.hp)
        val empty=checkNotNull(read("full",fill=0))
        assertTrue(empty.panel)
        assertNull(empty.hp)
        assertEquals(50,read("full",fill=135)?.hp)
    }
}
