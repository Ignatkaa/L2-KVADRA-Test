package com.l2farm.kvadratest

import kotlin.math.abs
import kotlin.math.roundToInt

/** New gold-on-black L2Meta HUD seen on 2000×1200 KVADRA. The keys are
 * identified by independent pixel shapes; their existence is never presumed.
 * Touch is eligible only for a verified unscaled or pillarboxed viewport. */
object KvadraGoldHud {
    data class Viewport(val xScale: Double, val yScale: Double, val xOffset: Int,
                        val touchEligible: Boolean, val label: String) {
        fun x(x: Int) = xOffset + (x * xScale).roundToInt()
        fun y(y: Int) = (y * yScale).roundToInt()
    }
    data class Reading(val viewport: Viewport, val controls: GameControls?,
                       val panel: Boolean, val hp: Int?)
    private fun gold(c: Int): Boolean {
        val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
        return r >= 148 && g >= 104 && r > g*1.03 && g > b*1.17
    }
    private fun dark(c: Int): Boolean = (c shr 16 and 255)<72 &&
        (c shr 8 and 255)<72 && (c and 255)<72
    private fun red(c: Int): Boolean {
        val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
        return r >= 85 && g <= 100 && r > g*1.75 && r > b*1.65
    }
    private fun reticleLight(c: Int): Boolean {
        val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
        return r >= 155 && g >= 155 && b >= 155 && g >= r*.92 && b >= r*.93
    }
    private fun reticleBlue(c: Int): Boolean {
        val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
        return b >= 75 && b > g*1.14 && b >= r+27 && g >= r+7
    }
    private fun reticleRingColor(c: Int): Boolean = reticleLight(c) || reticleBlue(c)
    private fun reticleGap(c: Int): Boolean = (c shr 16 and 255)<72 &&
        (c shr 8 and 255)<82 && (c and 255)<110
    private fun reticleCenter(c: Int): Boolean {
        val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
        return reticleLight(c) || (b >= 145 && g >= 140 && r < g-25 && b >= g*.95)
    }
    // “Следующая цель” is the blue circular reticle. Never substitute the
    // red dual blades at (1502,1138) or the “Цель” settings at (1932,534).
    private val reticleVertical = intArrayOf(0,-29,0,-25,0,-19,0,-15,0,15,0,19,0,25,0,29)
    private val reticleHorizontal = intArrayOf(-27,0,-22,0,-16,0,17,0,22,0,27,0)
    private val reticleRing = intArrayOf(-9,-21,-5,-21,5,-21,9,-21,-9,21,-5,21,5,21,9,21,
        -21,-6,-21,-3,-21,3,-21,6,21,-6,21,-3,21,3,21,6)
    private val reticleHalo = intArrayOf(-24,-6,-18,-5,-8,-18,8,-18,18,-5,24,-6,
        -24,6,-18,6,-10,18,9,18,18,6,24,6,-3,-27,3,-27,-3,24,3,24,-3,3,3,3,-3,-3,3,-3)
    private val reticleGaps = intArrayOf(-8,-8,8,-8,-8,8,8,8,-10,-5,10,-5,-10,5,10,5)
    private val reticleCore = intArrayOf(0,0,-2,0,2,0,0,-2,0,2)
    private val swordGold = intArrayOf(25,-25, 20,-20, 15,-15, 10,-10, 10,-5,
        0,0,-5,5,-10,10,-15,15,-20,20,-25,25,-30,30)
    private val swordRed = intArrayOf(-30,-40,-20,-40,-30,-30,-20,0,-15,0,
        10,0,-5,15,0,15,20,40,25,40,30,30,35,20,40,10,30,35)
    private val info = intArrayOf(0,-15,0,-5,0,0,0,5,0,10)
    private val cross = intArrayOf(-5,-5,5,-5,0,0,-5,5,5,5)
    private val windowDark = intArrayOf(-22,-25,22,-25,-23,0,22,0,-21,23,22,23)

    fun detect(w: Int, h: Int, rgb: (Int,Int)->Int?): Reading? {
        if(w != 2000 || h !in setOf(1110,1200)) return null
        fun bar(x: Int) = listOf(160,355,610,870,1040).all { y ->
            rgb(x,y)?.let { ((it shr 16) and 255) <= 8 && ((it shr 8) and 255) <= 8 && (it and 255) <= 8 } ?: false
        }
        val candidates = if (h == 1200) listOf(Viewport(1.0,1.0,0,true,"full"))
            else buildList {
                if (listOf(14,55,1944,1985).all(::bar))
                    add(Viewport(.925,.925,75,true,"pillarbox"))
                add(Viewport(1.0,.925,0,false,"stretched"))
                add(Viewport(1.0,1.0,0,false,"top-crop"))
            }

        fun read(v: Viewport): Reading? {
            fun sample(x: Int,y: Int): Int {
                val px=v.x(x); val py=v.y(y)
                return if(px in 0 until w && py in 0 until h) rgb(px,py) ?: -1 else -1
            }
            fun count(points: IntArray, x: Int,y: Int,predicate: (Int)->Boolean): Int {
                var hits=0
                for(i in points.indices step 2)
                    if(predicate(sample(x+points[i],y+points[i+1]))) hits++
                return hits
            }
            // Maximize compact shape fit over a few pixels of resampling jitter.
            fun anchor(x: Int,y: Int,score: (Int,Int)->Int): Triple<Int,Int,Int> {
                var best=Triple(x,y,score(x,y))
                for(dy in -3..3) for(dx in -3..3) {
                    val s=score(x+dx,y+dy)
                    if(s>best.third) best=Triple(x+dx,y+dy,s)
                }
                return best
            }
            val key=anchor(1775,1143) { x,y ->
                val vertical=count(reticleVertical,x,y,::reticleLight)
                if (vertical<6) return@anchor 0
                val horizontal=count(reticleHorizontal,x,y,::reticleLight)
                if (horizontal<4) return@anchor 0
                val ring=count(reticleRing,x,y,::reticleRingColor)
                if (ring<11) return@anchor 0
                val blue=count(reticleHalo,x,y,::reticleBlue)
                if (blue<10) return@anchor 0
                val gaps=count(reticleGaps,x,y,::reticleGap)
                if (gaps<7) return@anchor 0
                val center=count(reticleCore,x,y,::reticleCenter)
                if (center<3) 0 else vertical+horizontal+ring+blue+gaps+center
            }
            val sword=anchor(1882,1027) { x,y ->
                val fg=count(swordGold,x,y,::gold)
                val rs=count(swordRed,x,y,::red)
                if(fg<8 || rs<10) 0 else fg+rs
            }
            if(sword.third == 0) return null
            val iButton=anchor(1378,86) { x,y ->
                if(count(windowDark,x,y,::dark)<5) 0 else count(info,x,y,::gold)
            }
            val xButton=anchor(1467,86) { x,y ->
                if(count(windowDark,x,y,::dark)<5) 0 else count(cross,x,y,::gold)
            }
            val panel=iButton.third>=4 && xButton.third>=4 &&
                abs(iButton.second-xButton.second)<=3 &&
                abs(iButton.first-xButton.first+89)<=3
            val hp=if(!panel) null else {
                val dx=iButton.first-1378
                val dy=iButton.second-86
                // Runs on independent rows outside the white numeral. No red
                // fill means unknown, not zero. No auto-loot for this skin.
                val lengths=intArrayOf(78,79,98,99).map { y ->
                    (1058..1326).takeWhile { x ->
                        red(sample(x+dx,y+dy))
                    }.size
                }.sorted()
                val longest=lengths[3]
                if (longest<6 || lengths[1]<longest-12) null
                else (longest*100.0/269).roundToInt().coerceIn(1,100)
            }
            // A positively identified gold attack sword can identify this HUD
            // without a target panel. With no reticle, don't expose coordinates
            // or fall through to an unrelated legacy layout.
            val controls = if(key.third == 0) null else GameControls(GameControlsLayout.KVADRA_GOLD,
                GameControlPoint(v.x(key.first),v.y(key.second)),
                GameControlPoint(v.x(sword.first),v.y(sword.second)),0,sword.third)
            return Reading(v,controls,panel,hp)
        }
        val matched=candidates.mapNotNull(::read)
        // Similar transforms must not disagree about where the controls are.
        val complete = matched.filter { it.controls != null }
        return if (complete.isNotEmpty()) complete.singleOrNull()
            else matched.singleOrNull()
    }
}
