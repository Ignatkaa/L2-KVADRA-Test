package com.l2farm.kvadratest

import kotlin.math.roundToInt

/** Positive detection of the L2Meta Russian player-death modal, not enemy HP.
 * Requires the four-sided frame and matching glyphs. This class emits no gestures.
 * A point is available only in the full or independently corroborated pillarbox
 * viewport, with the confirmed button and empty player HP strip. The caller must
 * still verify physical display, authorization, frame freshness and persistence.
 */
object DeathDialogDetector {
    data class Evidence(val deathDialog: Boolean, val townButton: Boolean,
                        val townPoint: GameControlPoint?, val viewport: String)
    private data class View(val sx: Double, val sy: Double, val ox: Int, val oy: Int,
                            val label: String, val input: Boolean) {
        fun x(x: Int) = ox + (x * sx).roundToInt()
        fun y(y: Int) = oy + (y * sy).roundToInt()
    }
    private data class Glyphs(val x: Int, val y: Int, val dx: Int, val dy: Int, val rows: List<String>)
    // Sparse gold ink / anti-ink masks of the words, not copies of a screenshot.
    private val title = Glyphs(872,531,5,4,listOf(
        "-.++.--------------------------------+++------------",
        "-...+.------------------------------+.--------------",
        "-..-..-+---..---++++--++.-+++-+--++-+..---+++-+--++-",
        "-.+++--+---..---+--+-+.-+-+---+--++-+.++-..-+-+--++-",
        "-...+.-+..-..---+--+-+--+-+---+-+-+-+--+-..-+-+-+-+-",
        "-..--+-+..+..---+--+-+--+-+---+-.-+-+--+-+--+-+-+-+-",
        "-..-.+-+--+..---+--+-+.-+-+---++--+-+-.+-+--+-++--+-",
        "-.+++--+++-..---+--+--++.-+---++--+-.++-++--+-++--+-"))
    private val button = Glyphs(932,622,4,4,listOf(
        "--+++.-----------------------------",
        "--+--+-----------------------------",
        "--+--+---.+..-+.+--+.+.-+.++--+..--",
        "--+++.---.+--+--..-+--+-+--+-.+-.--",
        "--+--+.--.+--+--..-+--+-+--+-..-.--",
        "--+-.+---.+--.+-+--+-..-+-.+-+--.--",
        "--...----..---...--+..---..-+.....-",
        "-------------------+--------+---..-"))
    private val interior = intArrayOf(800,520,1140,515,980,574,1000,575,
        1150,660,1000,690,819,675,1180,681)
    private fun r(c: Int) = c shr 16 and 255
    private fun g(c: Int) = c shr 8 and 255
    private fun b(c: Int) = c and 255
    private fun hi(c: Int) = maxOf(r(c),g(c),b(c))
    private fun lo(c: Int) = minOf(r(c),g(c),b(c))
    private fun gold(c: Int, floor: Int = 148, gFloor: Int = 110): Boolean {
        val r=r(c); val g=g(c); val b=b(c)
        return r >= floor && g >= gFloor && r * 100 >= g * 104 && g * 100 > b * 118
    }
    private fun isRim(c: Int, inner: Int) = hi(c) >= 50 && hi(c)-hi(inner) >= 13 && hi(c)-lo(c)<=72
    private val gutterY = intArrayOf(60,180,360,540,720,900,1040)

    fun detect(w: Int,h: Int,rgb: (Int,Int) -> Int?): Evidence? {
        if(w != 2000 || (h != 1200 && h != 1110)) return null
        fun pixel(x: Int,y: Int): Int = if(x in 0 until w && y in 0 until h) rgb(x,y) ?: -1 else -1
        fun gutter(x: Int) = gutterY.all { hi(pixel(x,it)) <= 10 }
        fun contentEdge(x: Int) = gutterY.count { hi(pixel(x,it)) >= 15 } >= 3
        val views = if(h == 1200) listOf(View(1.0,1.0,0,0,"full",true))
        else buildList {
            val pillar = intArrayOf(10,42,66,1933,1957,1989).all(::gutter) &&
                contentEdge(91) && contentEdge(1908)
            add(View(.925,.925,75,0,if(pillar) "pillarbox" else "unknown-pillarbox",pillar))
            add(View(1.0,.925,0,0,"stretched",false))
            add(View(1.0,1.0,0,0,"top-crop",false))
            add(View(1.0,1.0,0,-45,"center-crop",false))
        }
        val matches = views.mapNotNull { v ->
            inspect(v) { x,y -> pixel(v.x(x),v.y(y)) }
        }
        return if(matches.size > 1) Evidence(true,false,null,"ambiguous") else matches.singleOrNull()
    }

    private fun inspect(view: View,p: (Int,Int) -> Int): Evidence? {
        fun emptyPlayerHp(): Boolean {
            // Examine the beginning of the player's separate CP/HP/MP HUD,
            // avoiding its centrally overlaid text and all of the enemy panel.
            for(y in intArrayOf(111,120,128)) {
                val darkRed = (89..155 step 6).count { x ->
                    val c=p(x,y); val r=r(c); val g=g(c); val b=b(c)
                    r in 48..137 && g >= 9 && r * 100 > g * 154 && r * 100 > b * 128
                }
                if(darkRed < 9) return false
            }
            for(y in intArrayOf(111,119,126)) for(x in 86..149) {
                val c=p(x,y); val r=r(c)
                if(r >= 143 && r*100 > g(c)*155 && r*100 > b(c)*133) return false
            }
            return true
        }
        for (dy in intArrayOf(0,-1,1,-2,2,-3,3,-4,4)) for(dx in intArrayOf(0,-1,1,-2,2,-3,3,-4,4)) {
            fun at(x: Int,y: Int) = p(x+dx,y+dy)
            fun hBorder(y: Int) = (797..1213 step 29).count { x ->
                (-2..2).any { d -> gold(at(x,y+d),118,95) }
            }
            fun vBorder(x: Int) = (520..681 step 16).count { y ->
                (-2..2).any { d -> gold(at(x+d,y),118,95) }
            }
            if(hBorder(493)<12 || hBorder(704)<12 || vBorder(762)<9 || vBorder(1237)<9) continue
            if((interior.indices step 2).count { hi(at(interior[it],interior[it+1]))<90 }<6) continue
            fun glyph(shape: Glyphs): Boolean {
                var good=0; var ink=0; var wrong=0; var background=0
                for((j,row) in shape.rows.withIndex()) for((i,mark) in row.withIndex()) {
                    if(mark == '.') continue
                    val isInk = gold(at(shape.x+i*shape.dx,shape.y+j*shape.dy))
                    if(mark == '+') { ink++; if(isInk) good++ }
                    else { background++; if(isInk) wrong++ }
                }
                return good*100 >= ink*82 && wrong*100 <= background*8
            }
            val titleFound = glyph(title)
            fun hRim(y: Int,iny: Int)=(820..1180 step 30).count { x ->
                (-1..1).any { k -> isRim(at(x,y+k),at(x,y+iny+k)) }
            }
            fun vRim(x: Int,inx: Int)=(612..664 step 8).count { y ->
                (-1..1).any { k -> isRim(at(x+k,y),at(x+inx+k,y)) }
            }
            val buttonFound = glyph(button) && hRim(591,4)>=9 && hRim(676,-4)>=9 &&
                vRim(790,4)>=5 && vRim(1209,-4)>=5
            if (!titleFound && !buttonFound) {
                if (emptyPlayerHp()) return Evidence(false,false,null,view.label)
                continue
            }
            val target = if(titleFound && buttonFound && view.input && emptyPlayerHp())
                GameControlPoint(view.x(1000+dx),view.y(635+dy)) else null
            return Evidence(titleFound,buttonFound,target,view.label)
        }
        return null
    }
}
