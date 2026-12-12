package com.bplus.autoclicker

import android.app.AlarmManager
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Tests for the code-review fixes: data-loss guards, missed schedules, boot re-arm, confirms. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi", shadows = [TestAlarmManager::class])
class ReviewTest {
    private val out = File("/tmp/ac/renders").apply { mkdirs() }
    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun texts(v: View, acc: MutableList<TextView>) {
        if (v is TextView) acc.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), acc)
    }
    private fun clickText(root: View, t: String): Boolean {
        val l = ArrayList<TextView>(); texts(root, l)
        val tv = l.firstOrNull { it.text.toString() == t } ?: return false
        tv.performClick(); return true
    }
    private fun saveDialog(d: Dialog, name: String) {
        val v = d.window!!.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1480, View.MeasureSpec.AT_MOST))
        val h = v.measuredHeight.coerceAtMost(1480)
        v.layout(0, 0, 720, h)
        val b = Bitmap.createBitmap(720, 1480, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(b)
        cv.drawColor(0xFF26325A.toInt())
        cv.save(); cv.translate(0f, (1480 - h).toFloat()); v.draw(cv); cv.restore()
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun activity(): MainActivity {
        val c = ctx; val p = Prefs(c); p.lang = 1; p.theme = 2; p.autoUpdate = false; p.disclosed = true
        Store(c).saveDraft(Script("draft", "", mutableListOf(Pt(PT.TAP, 200, 500), Pt(PT.LONG, 120, 800), Pt(PT.SWIPE, 250, 1000, 100, 1200, 300))))
        return Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    @Test fun storeSurvivesCorruption() {
        val st = Store(ctx)
        st.clearHistory()
        st.put(Script("a", "A", mutableListOf(Pt(PT.TAP, 1, 2))))
        assertEquals(1, st.list().size)
        File(ctx.filesDir, "data/scripts.json").writeText("{broken")
        assertTrue("corrupt scripts read as empty, not crash", st.list().isEmpty())
        assertTrue("backup copy kept", File(ctx.filesDir, "data/scripts.json.bak").exists())
        st.put(Script("b", "B", mutableListOf(Pt(PT.TAP, 3, 4))))
        assertEquals(1, st.list().size)

        st.saveDraft(Script("draft", "", mutableListOf(Pt(PT.TAP, 5, 6))))
        File(ctx.filesDir, "data/draft.json").writeText("garbage")
        assertTrue(st.draft().pts.isEmpty())
        assertTrue(File(ctx.filesDir, "data/draft.json.bak").exists())

        st.addHistory(HistItem(1, "n", 1, 1, "w"))
        File(ctx.filesDir, "data/history.json").writeText("][")
        assertTrue(st.history().isEmpty())
        assertTrue(File(ctx.filesDir, "data/history.json.bak").exists())
    }

    @Test fun scheduleMissedIsRecorded() {
        ClickService.inst = null
        Prefs(ctx).lang = 1
        val st = Store(ctx); st.clearHistory()
        st.put(Script("sch1", "مجدول", mutableListOf(Pt(PT.TAP, 1, 1)), schedule = System.currentTimeMillis() - 1, scheduleConfirmed = true))
        val scheduled = st.get("sch1")!!.schedule
        val delivery = Intent().setData(android.net.Uri.parse("bplus-autoclicker://schedule/sch1"))
        ScheduleReceiver().onReceive(ctx, delivery.putExtra("at", scheduled - 1))
        assertEquals(scheduled, st.get("sch1")!!.schedule)
        ScheduleReceiver().onReceive(ctx, delivery.putExtra("at", scheduled))
        assertEquals(0L, Store(ctx).get("sch1")!!.schedule)
        val h = Store(ctx).history()
        assertEquals(1, h.size); assertEquals(0, h[0].clicks); assertEquals("مجدول", h[0].name)
        assertTrue(h[0].why.contains("فاتت"))
    }

    @Test fun bootReceiverRearmsAndMarksMissed() {
        Prefs(ctx).lang = 1
        val st = Store(ctx); st.clearHistory()
        val future = System.currentTimeMillis() + 3600_000
        st.put(Script("fut", "قادم", mutableListOf(Pt(PT.TAP, 1, 1)), schedule = future, scheduleConfirmed = true))
        st.put(Script("past", "فائت", mutableListOf(Pt(PT.TAP, 2, 2)), schedule = System.currentTimeMillis() - 1000, scheduleConfirmed = true))
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        TestAlarmManager.allowed = true
        BootReceiver().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(future, Store(ctx).get("fut")!!.schedule)
        assertEquals(0L, Store(ctx).get("past")!!.schedule)
        assertTrue(Store(ctx).history().any { it.name == "فائت" && it.why.contains("فاتت") })
        assertNotNull("alarm re-armed after boot", Shadows.shadowOf(am).nextScheduledAlarm)
    }

    @Test fun loadScriptKeepsDraftUntilConfirmed() {
        val a = activity()
        val st = Store(ctx)
        st.list().toList().forEach { st.delete(it.id) }
        val s = Script("s9", "محفوظ", mutableListOf(Pt(PT.TAP, 7, 7))); st.put(s)
        val m = MainActivity::class.java.getDeclaredMethod("loadScript", Script::class.java).apply { isAccessible = true }

        m.invoke(a, s)
        var dlg = ShadowDialog.getLatestDialog()
        assertTrue("guard dialog shown", dlg.isShowing)
        assertEquals("draft untouched while asking", 3, Store(ctx).draft().pts.size)
        saveDialog(dlg, "r1-load-guard")
        assertTrue(clickText(dlg.window!!.decorView, "إلغاء"))
        assertEquals("cancel keeps the draft", 3, Store(ctx).draft().pts.size)
        assertEquals("no backup created on cancel", 1, Store(ctx).list().size)

        m.invoke(a, s)
        dlg = ShadowDialog.getLatestDialog()
        assertTrue(clickText(dlg.window!!.decorView, "حفظها كسكربت ثم التحميل"))
        assertEquals("loaded after confirm", 1, Store(ctx).draft().pts.size)
        assertEquals(7, Store(ctx).draft().pts[0].x)
        assertTrue("backup script created", Store(ctx).list().any { it.name.startsWith("قبل التحميل") && it.pts.size == 3 })

        m.invoke(a, s)
        dlg = ShadowDialog.getLatestDialog()
        assertTrue(clickText(dlg.window!!.decorView, "استبدال بدون حفظ"))
        assertEquals(1, Store(ctx).draft().pts.size)
    }

    @Test fun singleTapModeAsksBeforeDeleting() {
        val a = activity()
        Prefs(a).mode = 1; a.goTab(1); a.goTab(0)  // re-render home with multi-point selected
        assertTrue(clickText(a.window.decorView, "نقرة واحدة"))
        val dlg = ShadowDialog.getLatestDialog()
        assertTrue("confirm shown", dlg.isShowing)
        assertEquals("points intact while asking", 3, Store(ctx).draft().pts.size)
        saveDialog(dlg, "r2-mode-confirm")
        assertTrue(clickText(dlg.window!!.decorView, "حذف والتبديل"))
        assertEquals(0, Prefs(a).mode)
        assertEquals(1, Store(ctx).draft().pts.size)
    }

    @Test fun clearPointsAsksFirst() {
        val a = activity()
        assertTrue(clickText(a.window.decorView, "مسح"))
        val dlg = ShadowDialog.getLatestDialog()
        assertTrue(dlg.isShowing)
        assertEquals(3, Store(ctx).draft().pts.size)
        saveDialog(dlg, "r3-clear-confirm")
        assertTrue(clickText(dlg.window!!.decorView, "مسح"))
        assertTrue(Store(ctx).draft().pts.isEmpty())
    }
    @Test fun missingAlarmAccessDoesNotScheduleAndShowsSettingsChoice() {
        val a = activity()
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        TestAlarmManager.allowed = false
        val s = Script("exact", "مجدول", mutableListOf(Pt(PT.TAP, 1, 1)))
        Store(ctx).put(s)
        val m = MainActivity::class.java.getDeclaredMethod("schedule", Script::class.java).apply { isAccessible = true }
        m.invoke(a, s)
        val dlg = ShadowDialog.getLatestDialog()
        assertTrue(dlg.isShowing)
        saveDialog(dlg, "review-alarm-access-ar")
        assertTrue(clickText(dlg.window!!.decorView, "إلغاء"))
        assertEquals(0L, Store(ctx).get("exact")!!.schedule)
        assertNull(Shadows.shadowOf(am).nextScheduledAlarm)
    }

    @Test fun legacyScheduleIsNotSilentlyRearmed() {
        val s = Script("legacy", "Old schedule", mutableListOf(Pt(PT.TAP, 1, 1)), schedule = System.currentTimeMillis() + 3600000)
        Store(ctx).put(s)
        BootReceiver().onReceive(ctx, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertNull(Shadows.shadowOf(am).nextScheduledAlarm)
        assertEquals(s.schedule, Store(ctx).get(s.id)!!.schedule)
        assertFalse(Store(ctx).get(s.id)!!.scheduleConfirmed)
    }

    @Test fun updateMetadataOnlyAllowsTheExpectedNewerApp() {
        assertTrue(Updater.isUpgrade("app", 2, "app", 3, "1.0.2", "1.0.2"))
        assertFalse(Updater.isUpgrade("app", 2, "other", 3, "1.0.2", "1.0.2"))
        assertFalse(Updater.isUpgrade("app", 2, "app", 2, "1.0.2", "1.0.2"))
        assertFalse(Updater.isUpgrade("app", 2, "app", 3, "1.0.1", "1.0.2"))
    }

    @Test fun failedStorageWriteCannotReportSuccess() {
        val directory = File(ctx.filesDir, "data")
        directory.deleteRecursively()
        assertTrue(directory.createNewFile())
        try { assertFalse(Store(ctx).put(Script("x", "cannot write"))) }
        finally { directory.delete() }
    }
}

@org.robolectric.annotation.Implements(AlarmManager::class)
class TestAlarmManager : org.robolectric.shadows.ShadowAlarmManager() {
    companion object {
        var allowed = true
        @JvmStatic @org.robolectric.annotation.Resetter fun resetAccess() { allowed = true }
    }
    @org.robolectric.annotation.Implementation
    override fun canScheduleExactAlarms(): Boolean = allowed
}
