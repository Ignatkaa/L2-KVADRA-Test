package com.l2farm.kvadratest

import kotlin.math.abs

/**
 * Diagnostic locator for the white name / green level pattern. Not an OCR
 * result or a classification of hostility. There is intentionally no tap point:
 * the relationship between a floating label and a character's body is unknown.
 */
object VisualMobCandidates {
    /** All positions are inclusive pixel coordinates in this capture, not the display. */
    data class Candidate(val nameLeft: Int, val nameTop: Int, val nameRight: Int,
                         val nameBottom: Int, val levelX: Int, val levelY: Int)

    @PublishedApi internal fun green(v: Int): Boolean {
        val r = v shr 16 and 255; val g = v shr 8 and 255; val b = v and 255
        return g >= 125 && g-r >= 36 && g-b >= 42
    }
    @PublishedApi internal fun white(v: Int): Boolean {
        val r = v shr 16 and 255; val g = v shr 8 and 255; val b = v and 255
        return minOf(r,g,b) >= 204 && maxOf(r,g,b)-minOf(r,g,b) <= 26
    }
    @PublishedApi internal fun dark(v: Int?): Boolean {
        if (v == null) return false
        return maxOf(v shr 16 and 255, v shr 8 and 255, v and 255) <= 76
    }

    /** Only the two observed capture sizes are supported. The central playfield
     * deliberately excludes most HUD, chat, joystick and quick actions. */
    inline fun detect(w: Int,h: Int,rgb: (Int,Int)->Int?): List<Candidate> {
        if (w != 2000 || (h != 1110 && h != 1200)) return emptyList()
        val left=400; val right=1560; val top=h*27/100; val bottom=h*79/100
        val tw=8; val th=6
        val cols=(right-left)/tw
        val rows=(bottom-top)/th
        val tiles=IntArray(cols*rows)
        for (ty in 0 until rows) for (tx in 0 until cols) {
            var n=0
            for (dy in 0 until th step 2) for (dx in 0 until tw step 2)
                if (green(rgb(left+tx*tw+dx,top+ty*th+dy) ?: 0)) n++
            if (n>=2) tiles[ty*cols+tx]=n
        }
        val queue=IntArray(tiles.size)
        val out=mutableListOf<Candidate>()
        var attempts=0
        for (i in tiles.indices) {
            if (tiles[i]==0) continue
            var tail=1; var head=0; queue[0]=i
            var count=tiles[i]; tiles[i]=0
            var l=cols; var t=rows; var r=0; var b=0
            while (head<tail) {
                val p=queue[head++]; val x=p%cols; val y=p/cols
                l=minOf(l,x); r=maxOf(r,x); t=minOf(t,y); b=maxOf(b,y)
                for (dy in -1..1) for (dx in -2..2) {
                    if (dy!=0 && abs(dx)>1) continue
                    if (x+dx !in 0 until cols || y+dy !in 0 until rows) continue
                    val j=(y+dy)*cols+x+dx
                    if (tiles[j]==0) continue
                    queue[tail++]=j; count+=tiles[j]; tiles[j]=0
                }
            }
            if (r-l !in 2..10 || b-t !in 1..5 || count !in 14..185) continue
            // Bound work even on noisy scenes; incomplete scans never drive input.
            if (++attempts>32) break
            val cx=left+(l+r+1)*tw/2
            val y=top+t*th
            val result=pair(cx,y,(b-t+1)*th,rgb) ?: continue
            if (result.nameLeft<left || result.nameRight>=right ||
                result.nameTop<top || result.levelY>=bottom) continue
            if (out.any { abs(it.nameLeft-result.nameLeft)<=8 &&
                    abs(it.nameTop-result.nameTop)<=4 }) continue
            out.add(result)
            if (out.size>=8) break
        }
        return out
    }

    @PublishedApi internal inline fun pair(cx: Int, top: Int, height: Int, rgb: (Int,Int)->Int?): Candidate? {
        var gx0=Int.MAX_VALUE; var gy0=Int.MAX_VALUE; var gx1=0; var gy1=0; var greenInk=0
        // Full-resolution pass also recovers the small gap before the level numeral.
        for (y in top-2 until top+height+2) for (x in cx-43..cx+43) {
            if (!green(rgb(x,y) ?: 0)) continue
            gx0=minOf(gx0,x); gx1=maxOf(gx1,x); gy0=minOf(gy0,y); gy1=maxOf(gy1,y)
            greenInk++
        }
        if (greenInk<42) return null
        val gw=gx1-gx0+1; val gh=gy1-gy0+1
        if (gw !in 22..82 || gh !in 6..25 || gw !in gh*2..gh*6 ||
            greenInk*10 !in gw*gh..gw*gh*6) return null
        val levelX=(gx0+gx1)/2
        var minX=Int.MAX_VALUE; var minY=Int.MAX_VALUE; var maxX=0; var maxY=0
        var ink=0; var outline=0; var solid=0
        // Start at the level and stop at the first gap in the closest name row
        // cluster. This keeps another player's title out of an overlapping label.
        for (y in gy0-2 downTo gy0-40) {
            var rowInk=0; var rowOutline=0; var rowMin=Int.MAX_VALUE; var rowMax=0
            for (x in levelX-69..levelX+69) {
                if (!white(rgb(x,y) ?: 0)) continue
                rowInk++; rowMin=minOf(rowMin,x); rowMax=maxOf(rowMax,x)
                if (dark(rgb(x-3,y)) || dark(rgb(x+3,y)) ||
                    dark(rgb(x,y+3)) || dark(rgb(x,y-3))) rowOutline++
            }
            if (rowInk < 2) {
                if (ink>0 || gy0-y>16) break
                continue
            }
            if (rowInk*10 > (rowMax-rowMin+1)*9) solid++
            minX=minOf(minX,rowMin); maxX=maxOf(maxX,rowMax)
            minY=minOf(minY,y); maxY=maxOf(maxY,y)
            ink+=rowInk; outline+=rowOutline
        }
        if (ink !in 62..1400) return null
        val nw=maxX-minX+1; val nh=maxY-minY+1
        if (nw !in 20..133 || nh !in 6..27 || abs(gh-nh)>6 ||
            gy0-maxY !in 3..16 || abs((minX+maxX)/2-levelX)>11 ||
            nw !in nh*2..nh*17 || ink*10 !in nw*nh..nw*nh*6 ||
            solid*2>=nh || outline*5<ink) return null
        return Candidate(minX,minY,maxX,maxY,levelX,(gy0+gy1)/2)
    }
}
