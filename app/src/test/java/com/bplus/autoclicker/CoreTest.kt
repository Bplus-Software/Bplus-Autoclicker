package com.bplus.autoclicker

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun scriptJsonRoundTrip() {
        val s = Script("a", "Test", mutableListOf(Pt(PT.TAP, 10, 20), Pt(PT.SWIPE, 1, 2, 3, 4, 250, 400), Pt(PT.WAIT, 0, 0, delay = 1000)), 300, true, 5, 2, 0)
        val r = Script.from(org.json.JSONObject(s.toJson().toString()))
        assertEquals(3, r.pts.size); assertEquals(PT.SWIPE, r.pts[1].type); assertEquals(3, r.pts[1].x2); assertEquals(400, r.pts[1].holdMs())
        assertEquals(300, r.interval); assertTrue(r.jitter); assertEquals(5, r.repeat); assertEquals(2, r.stopMin)
    }

    @Test fun defaultsHoldTimes() { assertEquals(50, Pt(PT.TAP, 0, 0).holdMs()); assertEquals(600, Pt(PT.LONG, 0, 0).holdMs()); assertEquals(300, Pt(PT.SWIPE, 0, 0).holdMs()) }

    @Test fun badJsonIsClamped() {
        val r = Script.from(org.json.JSONObject("""{"interval":-5,"repeat":-2,"pts":[{"t":99,"x":1,"y":2,"h":-3}]}"""))
        assertEquals(1, r.interval); assertEquals(0, r.repeat); assertEquals(3, r.pts[0].type); assertEquals(0, r.pts[0].hold)
    }

    @Test fun jitterStaysInRange() {
        val rnd = Random(1)
        repeat(1000) { val d = Timing.delay(1000, true, rnd); assertTrue(d in 800..1200) }
        assertEquals(500, Timing.delay(500, false)); assertEquals(1, Timing.delay(0, false))
    }

    @Test fun storeDraftScriptsHistory() {
        val st = Store(ctx)
        val d = st.draft(); assertEquals("draft", d.id); assertTrue(d.pts.isEmpty())
        d.pts.add(Pt(PT.TAP, 5, 6)); d.interval = 123; st.saveDraft(d)
        assertEquals(123, st.draft().interval); assertEquals(1, st.draft().pts.size)
        val s = d.copy(st.newId(), "X"); st.put(s); st.put(s.copy(s.id, "Y"))
        assertEquals(1, st.list().size); assertEquals("Y", st.list()[0].name)
        st.delete(s.id); assertEquals(0, st.list().size)
        st.addHistory(HistItem(1, "n", 3, 4, "w")); assertEquals(1, st.history().size); st.clearHistory(); assertEquals(0, st.history().size)
    }

    @Test fun exportImport() {
        val st = Store(ctx)
        val s = Script("id1", "Name", mutableListOf(Pt(PT.TAP, 1, 2)), schedule = 99)
        val back = st.import(st.export(s))!!
        assertNotEquals("id1", back.id); assertEquals("Name", back.name); assertEquals(0L, back.schedule); assertEquals(1, back.pts.size)
        assertNull(st.import("not json")); assertNull(st.import("""{"name":"x"}"""))
    }

    @Test fun versionCompare() {
        assertTrue(Updater.newer("1.0.1", "1.0.0")); assertFalse(Updater.newer("1.0.0", "1.0.0")); assertTrue(Updater.newer("v1.1.0", "1.0.9")); assertFalse(Updater.newer("1.0.9", "1.1.0"))
    }

    @Test fun prefsDefaults() {
        val p = Prefs(ctx)
        assertEquals(1, p.panel); assertTrue(p.stopScreenOff); assertTrue(p.autoUpdate); assertTrue(p.prerelease); assertFalse(p.vibrate); assertEquals(0, p.mode)
    }
}
