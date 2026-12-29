package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.hud.NavigationSource.*
import org.junit.Assert.*
import org.junit.Test

class CamryNavigationTest {
    @Test fun bothOrdersAndLateEnds() {
        for ((a,b) in listOf(AMAP to CARPLAY, CARPLAY to AMAP)) {
            val r = CamryRoutes()
            val old = r.start(a)
            val other = r.start(b)
            assertEquals(a, r.owner)
            val question = r.choice!!
            assertEquals(b, question.suggested)
            r.answer(question, null)
            assertEquals(a, r.owner)
            assertEquals(other, r.start(b))
            assertNull(r.choice)
            r.finish(a, old)
            r.start(a)
            r.answer(question, a)
            assertEquals(b, r.owner)
            r.answer(r.choice!!, a)
            r.finish(a, old)
            r.finish(b, other)
            assertEquals(a, r.owner)
        }
    }

    @Test fun oneDeadlineAndManualOverride() {
        val start = CamryStartup(10)
        assertEquals(StartupAction.WAIT, start.decide(15009,false,false,false,false,false))
        assertEquals(StartupAction.WAIT, start.decide(15010,true,false,false,false,false))
        assertEquals(StartupAction.SHOW_MAP, start.decide(45010,true,false,false,false,false))
        assertEquals(StartupAction.CANCEL, start.decide(46010,true,true,false,false,false))
        assertEquals(StartupAction.SHOW_MAP, CamryStartup(0).decide(15000,false,false,false,false,false))
        assertEquals(StartupAction.SHOW_MAP, CamryStartup(0).decide(1,true,false,true,false,false))
        assertEquals(StartupAction.CANCEL, CamryStartup(0).decide(1,true,true,false,true,false))
        val blocked = CamryStartup(0)
        assertEquals(StartupAction.WAIT, blocked.decide(3,true,true,false,false,true))
        assertEquals(StartupAction.SHOW_PHONE, blocked.decide(5,true,true,false,false,false))
    }

    @Test fun recoveryBoundaries() {
        val t = InterruptedTrip("A", true, 10)
        assertEquals(ResumeAction.AUTO, t.decide(1800010,false,false))
        assertEquals(ResumeAction.ASK, t.decide(1800011,false,false))
        assertEquals(ResumeAction.ASK, t.decide(14400010,false,false))
        assertEquals(ResumeAction.ASK_WITH_DURATION, t.decide(14400011,false,false))
        assertEquals(ResumeAction.ASK_WITH_DURATION, t.decide(86400010,false,false))
        assertEquals(ResumeAction.HISTORY, t.decide(86400011,false,false))
        assertEquals(ResumeAction.ASK, t.decide(100,true,false))
        assertEquals(ResumeAction.ASK_WITH_DURATION, t.decide(4,false,false))
        assertEquals(ResumeAction.IGNORE, t.decide(100,false,true))
        assertEquals(ResumeAction.IGNORE, t.copy(unfinished=false).decide(100,false,false))
        assertEquals(ResumeAction.RECONNECT, t.decide(100,false,false,true))
        assertEquals(ResumeAction.ASK, t.decide(100,false,false,true,true))
        assertEquals(ResumeAction.CRUISE, t.copy(trusted=false).decide(100,false,false,true,true))
    }
}
