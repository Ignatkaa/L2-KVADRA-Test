package com.l2farm.kvadratest

import com.l2farm.kvadratest.DirectVisualSelection.*
import org.junit.Assert.*
import org.junit.Test

class DirectVisualSelectionTest {
    private val calibration = Calibration(17L,2000,1200,Box(400,300,1550,950))
    private fun policy() = DirectVisualSelection(setOf("GREMLIN","Wolf"),setOf("Wolf"),calibration)
    private fun mob(t:Long, x:Int=940, name:String?=" Gremlin ") =
        Candidate(Box(x-40,510,x+40,530),name,t,
            Body(Box(x-25,555,x+25,640),Point(x,590),17L,t))
    private fun f(t:Long, c:List<Candidate> = listOf(mob(t)), panel:Panel?=null) =
        Frame(t,calibration,true,true,emptyList(),c,panel)
    private fun request(p:DirectVisualSelection):Decision.Select {
        assertSame(Decision.Wait,p.observe(f(100),100))
        assertSame(Decision.Wait,p.observe(f(200),200))
        return p.observe(f(300),300) as Decision.Select
    }
    private fun panel(t:Long) = f(t,panel=Panel("Gremlin",t,98))
    @Test fun exactThreeFramesOneRequestTwoNewPanelReads() {
        val p=policy()
        val r=request(p)
        assertEquals(Decision.Select(Point(940,590),"gremlin",300),r)
        p.acknowledge(r,true,321)
        assertSame(Decision.Wait,p.observe(f(345),350))
        assertSame(Decision.Wait,p.observe(panel(410),420))
        assertEquals(Decision.Verified("gremlin",520),p.observe(panel(520),520))
        assertSame(Decision.Stopped,p.observe(panel(700),700))
    }
    @Test fun duplicatesOverlapAndUndeterminedBodiesAreNeverSelected() {
        for(i in 0..9) {
            val p=policy()
            for(t in listOf(100L,200L,300L,400L)) {
                val m=mob(t)
                val frame=when(i) {
                    0 -> f(t,listOf(m,mob(t,1190)))
                    1 -> f(t,listOf(m,mob(t,965,null)))
                    2 -> f(t,listOf(m.copy(body=null)))
                    3 -> f(t,listOf(m.copy(name="Gremlins")))
                    4 -> f(t,listOf(m.copy(name="Wolf")))
                    5 -> f(t,listOf(m.copy(ocrAt=t-1)))
                    6 -> f(t,listOf(m.copy(body=m.body!!.copy(calibrationVersion=22L))))
                    7 -> f(t,listOf(m.copy(body=m.body!!.copy(frameAt=t-2))))
                    8 -> f(t,listOf(m.copy(body=m.body!!.copy(point=Point(960,530)))))
                    else -> f(t).copy(ui=listOf(Box(945,601,1000,780)))
                }
                assertSame("case=$i",Decision.Wait,p.observe(frame,t))
            }
        }
    }
    @Test fun noAllowListNoPanelReplacementNoReplayedFrames() {
        assertSame(Decision.Stopped,DirectVisualSelection(emptySet(),emptySet(),calibration)
            .observe(f(100),100))
        for(frame in listOf(panel(100), f(100).copy(gameplayConfirmed=false),
            f(100).copy(completeScan=false),f(100).copy(geometry=calibration.copy(version=23)))) {
            assertSame(Decision.Stopped,policy().observe(frame,100))
        }
        val p=policy()
        p.observe(f(100),100)
        assertSame(Decision.Stopped,p.observe(f(100),101))
        assertSame(Decision.Stopped,policy().observe(f(100),501))
    }
    @Test fun movementOrDropoutRestartsEvidence() {
        val p=policy()
        for((i,x) in listOf(940,942,951,952,0,951,951).withIndex()){
            val t=(i+1)*100L
            val frame=if(x==0)f(t,emptyList()) else f(t,listOf(mob(t,x)))
            assertSame(Decision.Wait,p.observe(frame,t))
        }
        assertTrue(p.observe(f(800,listOf(mob(800,951))),800) is Decision.Select)
    }
    @Test fun noRetryWhenGestureUnconfirmedOrWrong() {
        for(i in 0..3) {
            val p=policy()
            val r=request(p)
            when(i) {
                0 -> p.acknowledge(r,false,324)
                1 -> p.acknowledge(r.copy(frameAt=310),true,354)
                2 -> p.acknowledge(r,true,710)
                else -> assertSame(Decision.Wait,p.observe(panel(490),490))
            }
            assertSame(Decision.Stopped,p.observe(panel(801),801))
        }
    }
    @Test fun staleUnknownMismatchOrDeadPanelNeverConfirmed() {
        for(panel in listOf(Panel(null,null,null),Panel("GREMLIN",399,80),
            Panel("Gremlin Guard",400,80),Panel("Wolf",400,79),Panel("Gremlin",400,0),
            Panel("Gremlin",400,101))) {
            val p=policy()
            p.acknowledge(request(p),true,325)
            assertSame(Decision.Stopped,p.observe(f(400,panel=panel),400))
        }
        val p=policy()
        p.acknowledge(request(p),true,325)
        assertSame(Decision.Wait,p.observe(panel(400),400))
        assertSame(Decision.Stopped,p.observe(f(500),500))
    }
    @Test fun timeoutAndCompetingPanelNamesStopWithoutAttack() {
        val p=policy()
        p.acknowledge(request(p),true,325)
        assertSame(Decision.Stopped,p.observe(panel(3200),3200))
        val q=policy()
        q.acknowledge(request(q),true,325)
        val frame=panel(450).copy(candidates=listOf(mob(450),mob(450,1200)))
        assertSame(Decision.Stopped,q.observe(frame,450))
    }
}
