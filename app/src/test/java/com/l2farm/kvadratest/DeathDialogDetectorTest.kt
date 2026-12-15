package com.l2farm.kvadratest

import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DeathDialogDetectorTest {
    private class Frame(val w:Int=2000,val h:Int=1200) {
        val pixels=IntArray(w*h)
        fun get(x:Int,y:Int)=pixels[y*w+x]
        fun set(x:Int,y:Int,c:Int) { pixels[y*w+x]=c }
        fun paint(x:Int,y:Int,w:Int,h:Int,c:Int) {
            for(py in y until y+h) for(px in x until x+w) set(px,py,c)
        }
        fun crop(top:Int)=Frame(2000,1110).also { pixels.copyInto(it.pixels,0,top*w,(top+1110)*w) }
    }
    private fun read(img: Frame) = DeathDialogDetector.detect(img.w,img.h,img::get)
    private fun image(name: String): Frame {
        val file=System.getenv(name)?.let(::File)
        assumeTrue("Optional RGB24 private replay: $name",file?.isFile == true)
        val bytes=file!!.readBytes()
        require(bytes.size==2000*1200*3)
        return Frame().also { frame ->
            for(i in frame.pixels.indices) {
                val j=i*3
                frame.pixels[i]=((bytes[j].toInt() and 255) shl 16) or
                    ((bytes[j+1].toInt() and 255) shl 8) or (bytes[j+2].toInt() and 255)
            }
        }
    }
    private fun fit(frame: Frame,width: Int,offset: Int): Frame {
        val result=Frame(2000,1110)
        for(y in 0 until 1110) for(x in 0 until width)
            result.set(x+offset,y,frame.get(((x+0.5)*2000/width-0.5).roundToInt(),
                ((y+0.5)*1200/1110-0.5).roundToInt()))
        return result
    }
    @Test fun unsupportedDimensionsAreRejectedWithoutReadingPixels() {
        for((w,h) in listOf(1980 to 1200, 2000 to 1080, 2000 to 1199, 0 to 0))
            assertNull(DeathDialogDetector.detect(w,h) { _,_ -> error("unsupported frame read") })
    }
    @Test fun blackGoldAndMissingPixelsNeverLookLikeDeath() {
        for(c in listOf(null,0x0,0x202830,0xc9a45a,0xffffff)) {
            assertNull(DeathDialogDetector.detect(2000,1200) { _,_ -> c })
            assertNull(DeathDialogDetector.detect(2000,1110) { _,_ -> c })
        }
    }
    @Test fun brightPanelRimsAndEmptyPlayerBarAreNotDeathWithoutTitle() {
        val img=Frame()
        val gold=0xc9a45a
        img.paint(761,492,478,3,gold);img.paint(761,703,478,3,gold)
        img.paint(761,492,3,214,gold);img.paint(1236,492,3,214,gold)
        img.paint(790,591,420,1,0x808080);img.paint(790,676,420,1,0x808080)
        img.paint(790,591,1,86,0x808080);img.paint(1209,591,1,86,0x808080)
        img.paint(85,110,333,24,0x631c29)
        val unknown=checkNotNull(read(img))
        assertFalse(unknown.deathDialog); assertFalse(unknown.townButton); assertNull(unknown.townPoint)
    }
    @Test fun fullAndTrustedProjectionRecognizeTheSameAction() {
        val frame=image("L2_DEATH_IMAGE")
        val full=checkNotNull(read(frame)); assertEquals("full",full.viewport)
        assertTrue(full.deathDialog); assertTrue(full.townButton)
        val p=checkNotNull(full.townPoint)
        assertTrue(p.x in 998..1002 && p.y in 633..637)
        val pill=checkNotNull(read(fit(frame,1850,75)))
        assertEquals("pillarbox",pill.viewport); assertTrue(pill.townButton)
        val t=checkNotNull(pill.townPoint)
        assertTrue(t.x in 998..1002 && t.y in 585..590)
    }
    @Test fun unsupportedMapGeometryAndCropsAreObserveOnly() {
        val frame=image("L2_DEATH_IMAGE")
        val pillarWithNonBlackGut=fit(frame,1850,75)
        pillarWithNonBlackGut.paint(0,0,75,1110,0x808080)
        for(im in listOf(fit(frame,2000,0), frame.crop(0),
                         frame.crop(45),pillarWithNonBlackGut)) {
            val ev=checkNotNull(read(im)); assertTrue(ev.deathDialog); assertTrue(ev.townButton)
            assertNull(ev.townPoint)
        }
    }
    @Test fun readableDeathWithObscuredButtonNeverProducesACommand() {
        val frame=image("L2_DEATH_IMAGE")
        frame.paint(915,607,170,57,0x191d23)
        val partial=checkNotNull(read(frame)); assertTrue(partial.deathDialog)
        assertFalse(partial.townButton); assertNull(partial.townPoint)
        frame.paint(862,520,280,50,0x10141b)
        val unknown=checkNotNull(read(frame))
        assertFalse(unknown.deathDialog); assertFalse(unknown.townButton); assertNull(unknown.townPoint)
    }
    @Test fun visibleTownButtonWithoutReadableTitleAlsoStopsCombatButCannotTap() {
        val frame=image("L2_DEATH_IMAGE")
        frame.paint(862,520,280,50,0x10141b)
        val partial=checkNotNull(read(frame))
        assertFalse(partial.deathDialog)
        assertTrue(partial.townButton)
        assertNull(partial.townPoint)
    }
    @Test fun livingPlayerDoesNotPermitTownEvenIfModalRemains() {
        val live=image("L2_LIVE_IMAGE"); assertNull(read(live))
        val dead=image("L2_DEATH_IMAGE")
        for(y in 106 until 135) for(x in 80 until 420) dead.set(x,y,live.get(x,y))
        val ev=checkNotNull(read(dead)); assertTrue(ev.deathDialog); assertTrue(ev.townButton)
        assertNull(ev.townPoint)
    }
}
