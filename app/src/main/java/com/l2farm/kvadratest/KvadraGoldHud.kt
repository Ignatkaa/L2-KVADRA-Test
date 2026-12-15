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
    // Two diagonals and the red crest around them. The labeled “Цель” menu
    // at (1932,534) is not sampled and can never serve as a target key.
    private val forwardBlade = intArrayOf(-20,-14,-18,-10,-14,-6,-10,-4,-8,0,
        -4,4,0,6,6,8,10,12,14,14)
    private val reverseBlade = intArrayOf(20,-12,18,-8,14,-6,12,-4,10,-2,
        6,2,2,4,-4,8,-10,12,-10,16)
    private val crestRed = intArrayOf(-6,-14,0,-14,4,-14,-4,-10,4,-10,
        -34,-6,-32,0,-34,6,-34,12,34,-4,32,0,34,6,32,12,0,22,0,28)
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
            val key=anchor(1502,1138) { x,y ->
                val fg=count(forwardBlade,x,y,::gold)
                val bg=count(reverseBlade,x,y,::gold)
                val rs=count(crestRed,x,y,::red)
                if (fg<7 || bg<7 || rs<10) 0 else fg+bg+rs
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
            // The gray panel can still be read when the next-target key is
            // cropped out. Never supply even the attack coordinates alone.
            if (key.third == 0 && !panel) return null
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
