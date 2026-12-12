package com.bplus.autoclicker

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class ScreenTest {
    private val out = File("/tmp/ac/renders").apply { mkdirs() }
    private fun save(v: View, name: String) { v.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1480, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 720, 1480); val b = Bitmap.createBitmap(720, 1480, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    private fun seed(ar: Boolean) {
        val c = RuntimeEnvironment.getApplication()
        val p = Prefs(c); p.lang = if (ar) 1 else 2; p.theme = 2; p.autoUpdate = false; p.disclosed = true
        val st = Store(c)
        val d = Script("draft", "", mutableListOf(Pt(PT.TAP, 200, 500), Pt(PT.LONG, 120, 800), Pt(PT.SWIPE, 250, 1000, 100, 1200, 300)), 500, true, 0, 10, 0); st.saveDraft(d)
        st.put(Script("s1", "تسجيل يومي", mutableListOf(Pt(PT.TAP, 1, 1), Pt(PT.TAP, 2, 2), Pt(PT.TAP, 3, 3), Pt(PT.TAP, 4, 4)), 500, false, 0))
        st.put(Script("s2", "لعبة - جمع المكافأة", mutableListOf(Pt(PT.TAP, 1, 1), Pt(PT.TAP, 2, 2)), 300, true, 300, 0, System.currentTimeMillis() + 3600_000))
        st.addHistory(HistItem(System.currentTimeMillis() - 7200_000, "تسجيل يومي", 412, 205, "اكتمل التكرار"))
        st.addHistory(HistItem(System.currentTimeMillis() - 90_000_000, "تشغيل مباشر", 36, 18, "أوقفته"))
    }

    @Test fun mainScreensRenderAndDontCrash() {
        seed(true)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        listOf("1-home", "2-scripts", "3-history", "4-settings").forEachIndexed { i, n -> a.goTab(i); save(a.window.decorView, n) }
        a.goAbout(); save(a.window.decorView, "5-about")
        a.goTab(0)
        // every tab survives an English switch too
        Prefs(a).lang = 2
        (0..3).forEach { a.goTab(it) }; a.goAbout()
    }

    @Test fun panelStylesRender() {
        seed(true)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val c = a
        val wall = FrameLayout(c); wall.setBackgroundColor(Color.parseColor("#26325A"))
        val pts = listOf(Triple(1, PT.TAP, 560 to 360), Triple(2, PT.LONG, 460 to 760), Triple(3, PT.SWIPE, 600 to 1000))
        for ((style, nm) in listOf(0 to "A-bar", 1 to "B-column", 2 to "C-bubble")) {
            val box = FrameLayout(c); box.setBackgroundColor(Color.parseColor("#26325A")); box.layoutDirection = View.LAYOUT_DIRECTION_LTR
            val ui = PanelUi(c, style, PanelActions({}, {}, {}, {}, {}, { _, _ -> }, {}))
            ui.view.layoutDirection = View.LAYOUT_DIRECTION_LTR
            if (style == 2) ui.view.let { v -> (v as android.view.ViewGroup).getChildAt(1).visibility = View.VISIBLE }
            box.addView(ui.view, FrameLayout.LayoutParams(-2, -2).also { it.leftMargin = if (style == 1) 0 else 60; it.topMargin = if (style == 1) 500 else 120 })
            for ((n, t, xy) in pts) { val pv = PointView(c, n, t); box.addView(pv, FrameLayout.LayoutParams(pv.size, pv.size).also { it.leftMargin = xy.first / 2; it.topMargin = xy.second }) }
            val pe = PointView(c, 3, PT.SWIPE, true); box.addView(pe, FrameLayout.LayoutParams(pe.size, pe.size).also { it.leftMargin = 150; it.topMargin = 1300 })
            a.setContentView(box); save(a.window.decorView, "6-panel-$nm")
            ui.setRunning(true); a.window.decorView.measure(0, 0); save(a.window.decorView, "7-panel-$nm-running")
            // eye pressed: markers hidden, eye shows the slash
            ui.setRunning(false); ui.setMarkersHidden(true)
            for (i in box.childCount - 1 downTo 0) if (box.getChildAt(i) is PointView) box.getChildAt(i).visibility = View.INVISIBLE
            a.window.decorView.measure(0, 0); save(a.window.decorView, "9-panel-$nm-hidden")
        }
        val ed = EditorUi(c, Pt(PT.SWIPE, 1, 1, 2, 2, 300, 0), 3, {}, {}, {})
        val box = FrameLayout(c); box.setBackgroundColor(Color.parseColor("#26325A"))
        box.addView(ed.view, FrameLayout.LayoutParams(-1, -2).also { it.gravity = android.view.Gravity.BOTTOM; it.setMargins(30, 0, 30, 60) })
        a.setContentView(box); save(a.window.decorView, "8-editor")
    }

    @Test fun serviceRunsScriptWithGestures() {
        seed(true)
        val c = RuntimeEnvironment.getApplication()
        val st = Store(c)
        val d = st.draft(); d.pts.clear(); d.pts.add(Pt(PT.TAP, 100, 200)); d.pts.add(Pt(PT.WAIT, 0, 0, delay = 10)); d.pts.add(Pt(PT.SWIPE, 10, 20, 30, 40)); d.interval = 10; d.repeat = 2; d.jitter = false; d.stopMin = 0; st.saveDraft(d)
        val svc = Robolectric.buildService(ClickService::class.java).create().get()
        svc.onServiceConnected()
        svc.showPanel()
        assertTrue(svc.panelShown())
        svc.startRun()
        assertTrue(svc.running)
        val shadow = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowAccessibilityService>(svc)
        var done = 0
        for (i in 0 until 60) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            val g = shadow.gesturesDispatched
            while (done < g.size) { val x = g[done]; done++; x.callback()?.onCompleted(x.description()) }
            if (!svc.running) break
        }
        assertFalse("run should have finished", svc.running)
        assertEquals("tap+swipe twice", 4, shadow.gesturesDispatched.size)
        assertEquals(3, Store(c).history().size)
        assertEquals(4, Store(c).history()[0].clicks)
        Store(c).clearHistory()
        svc.stopRun(null); svc.hidePanel()
        assertFalse(svc.running)
    }

    @Test fun hiddenMarkersStillClickAtSamePlaces() {
        seed(true)
        val c = RuntimeEnvironment.getApplication()
        val st = Store(c)
        val d = st.draft(); d.pts.clear(); d.pts.add(Pt(PT.TAP, 100, 200)); d.pts.add(Pt(PT.TAP, 300, 400)); d.interval = 10; d.repeat = 1; d.jitter = false; d.stopMin = 0; st.saveDraft(d)
        val svc = Robolectric.buildService(ClickService::class.java).create().get()
        svc.onServiceConnected(); svc.showPanel()
        assertFalse(svc.markersHidden)
        svc.toggleMarkers()
        assertTrue(svc.markersHidden)
        svc.startRun()
        val shadow = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowAccessibilityService>(svc)
        var done = 0
        for (i in 0 until 60) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            val g = shadow.gesturesDispatched
            while (done < g.size) { val x = g[done]; done++; x.callback()?.onCompleted(x.description()) }
            if (!svc.running) break
        }
        assertEquals(2, shadow.gesturesDispatched.size)
        assertTrue("still hidden after run", svc.markersHidden)
        // saved points did not move
        val after = Store(c).draft().pts
        assertEquals(100, after[0].x); assertEquals(200, after[0].y); assertEquals(300, after[1].x); assertEquals(400, after[1].y)
        svc.toggleMarkers()
        assertFalse(svc.markersHidden)
        svc.hidePanel()
    }
    @Test fun finalWaitIsHonoredAndCancelledGestureIsNotSuccess() {
        seed(true)
        val c = RuntimeEnvironment.getApplication()
        val st = Store(c); st.clearHistory()
        st.saveDraft(Script("draft", "", mutableListOf(Pt(PT.WAIT, 0, 0, delay = 500)), repeat = 1))
        val svc = Robolectric.buildService(ClickService::class.java).create().get()
        svc.onServiceConnected(); svc.startRun()
        assertTrue(svc.running)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(499, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertTrue(svc.running)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertFalse(svc.running)
        st.saveDraft(Script("draft", "", mutableListOf(Pt(PT.TAP, 100, 200)), repeat = 1))
        svc.startRun()
        val shadow = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowAccessibilityService>(svc)
        val gesture = shadow.gesturesDispatched.last()
        gesture.callback()?.onCancelled(gesture.description())
        assertFalse(svc.running)
        assertEquals(0, st.history().first().clicks)
        assertTrue(st.history().first().why.contains("أُلغي"))
    }

    @Test fun runningBubbleKeepsEyeAccessible() {
        seed(true)
        var toggles = 0
        val ui = PanelUi(RuntimeEnvironment.getApplication(), 2, PanelActions({}, {}, {}, {}, {}, { _, _ -> }, {}, { toggles++ }))
        val row = (ui.view as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup
        val eye = row.getChildAt(1)
        assertEquals(View.GONE, eye.visibility)
        ui.setRunning(true)
        assertEquals(View.VISIBLE, eye.visibility)
        eye.performClick()
        assertEquals(1, toggles)
    }
}
