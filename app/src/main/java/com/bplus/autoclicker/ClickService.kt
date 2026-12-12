package com.bplus.autoclicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import android.app.KeyguardManager
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Draws the floating panel and point markers as accessibility overlays (no "draw over apps" permission) and performs the taps and swipes. */
class ClickService : AccessibilityService() {
    companion object {
        @Volatile var inst: ClickService? = null
        var onState: (() -> Unit)? = null

        fun enabled(ctx: Context): Boolean {
            val v = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val cn = ComponentName(ctx, ClickService::class.java)
            return v.split(':').any { it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true) }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var store: Store

    private var panel: PanelUi? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var editor: View? = null
    private val markers = ArrayList<Pair<PointView, WindowManager.LayoutParams>>()   // in order: per point start (+ end for swipes)
    private val markerOwner = ArrayList<Pair<Int, Boolean>>()                          // point index, isEnd
    private var lines: LinesView? = null

    var running = false; private set
    private var runId = 0
    private var run: Script? = null
    private var idx = 0; private var cycle = 0; private var clicks = 0; private var startT = 0L

    private val offReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (prefs.stopScreenOff && running) stopRun(L.t("انطفأت الشاشة", "Screen turned off")) }
    }

    public override fun onServiceConnected() {
        super.onServiceConnected()
        inst = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this); store = Store(this)
        applyLook()
        try { registerReceiver(offReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF)) } catch (e: Exception) { }
        onState?.invoke()
    }

    private fun applyLook() { L.mode = prefs.lang; L.resolve(this); Th.mode = prefs.theme; Th.resolve(this) }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!running || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg != packageName && pkg in prefs.stopApps) stopRun(L.t("فُتح تطبيق الإيقاف", "A stop-app was opened"))
    }

    override fun onInterrupt() { stopRun(L.t("تمت المقاطعة", "Interrupted")) }

    override fun onUnbind(intent: Intent?): Boolean {
        stopRun(null); hidePanel(); inst = null
        try { unregisterReceiver(offReceiver) } catch (e: Exception) { }
        onState?.invoke()
        return super.onUnbind(intent)
    }

    // ---------- windows ----------
    private fun lpBase(touchable: Boolean): WindowManager.LayoutParams {
        val type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (!touchable) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type, f, PixelFormat.TRANSLUCENT)
            .also { it.gravity = Gravity.TOP or Gravity.LEFT }
    }

    private fun screenW() = resources.displayMetrics.widthPixels
    private fun screenH() = resources.displayMetrics.heightPixels
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Eye button: markers are hidden on screen but the saved points stay and keep being clicked. */
    var markersHidden = false; private set
    private fun markerVis() = if (markersHidden || (prefs.hidePoints && running)) View.INVISIBLE else View.VISIBLE
    fun toggleMarkers() { setMarkersHidden(!markersHidden) }
    fun setMarkersHidden(v: Boolean) {
        markersHidden = v; if (v) closeEditor()
        markers.forEach { it.first.visibility = markerVis() }
        lines?.visibility = markerVis()
        panel?.setMarkersHidden(v)
    }

    fun panelShown() = panel != null

    fun showPanel() {
        applyLook()
        if (panel == null) {
            val ui = PanelUi(this, prefs.panel, PanelActions(
                onPlay = { if (running) stopRun(L.t("أوقفته", "You stopped it")) else startRun() },
                onAdd = { addPoint() }, onRemove = { removeLast() },
                onSettings = { openApp() }, onClose = { stopRun(null); hidePanel(); onState?.invoke() },
                onEye = { toggleMarkers() },
                onDrag = { dx, dy -> movePanel(dx, dy) },
                onDragEnd = { panelLp?.let { prefs.panelX = it.x; prefs.panelY = it.y } }
            ))
            val lp = lpBase(true)
            val defaultX = when (prefs.panel) { 1 -> 0; 2 -> Ui.dp(this, 8); else -> (screenW() - Ui.dp(this, 330)) / 2 }
            val defaultY = when (prefs.panel) { 1 -> screenH() / 4; else -> Ui.dp(this, 90) }
            lp.x = if (prefs.panelX >= 0) prefs.panelX else defaultX
            lp.y = if (prefs.panelY >= 0) prefs.panelY else defaultY
            ui.view.layoutDirection = View.LAYOUT_DIRECTION_LTR
            clampPanel(ui.view, lp)
            wm.addView(ui.view, lp); panel = ui; panelLp = lp
            ui.view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) ui.view.post { if (panel === ui) movePanel(0f, 0f) }
            }
            ui.setRunning(running); ui.setMarkersHidden(markersHidden)
        }
        refreshPoints()
        onState?.invoke()
    }

    fun hidePanel() {
        closeEditor(); clearMarkers()
        panel?.let { try { wm.removeView(it.view) } catch (e: Exception) { } }
        panel = null; panelLp = null
    }

    /** Called after the user changed the panel style in the app. */
    fun restylePanel() { if (panel != null) { val was = running; hidePanel(); showPanel(); panel?.setRunning(was) } }

    private fun clampPanel(v: View, lp: WindowManager.LayoutParams) {
        v.measure(View.MeasureSpec.makeMeasureSpec(screenW(), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(screenH(), View.MeasureSpec.AT_MOST))
        lp.x = lp.x.coerceIn(0, (screenW() - v.measuredWidth).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(0, (screenH() - v.measuredHeight).coerceAtLeast(0))
    }

    private fun movePanel(dx: Float, dy: Float) {
        val lp = panelLp ?: return; val v = panel?.view ?: return
        val beforeX = lp.x; val beforeY = lp.y
        lp.x += dx.toInt(); lp.y += dy.toInt(); clampPanel(v, lp)
        if (beforeX != lp.x || beforeY != lp.y) try { wm.updateViewLayout(v, lp) } catch (e: Exception) { }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running) stopRun(L.t("تغيّر عرض الشاشة", "Screen configuration changed"))
        movePanel(0f, 0f)
    }

    private fun openApp() {
        stopRun(null)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun clearMarkers() {
        markers.forEach { try { wm.removeView(it.first) } catch (e: Exception) { } }
        markers.clear(); markerOwner.clear()
        lines?.let { try { wm.removeView(it) } catch (e: Exception) { } }; lines = null
    }

    /** Rebuilds the marker windows from the saved script. */
    fun refreshPoints() {
        if (panel == null) return
        closeEditor(); clearMarkers()
        val d = store.draft()
        val ls = ArrayList<IntArray>()
        d.pts.forEachIndexed { i, p ->
            addMarker(i, false, p, p.x, p.y)
            if (p.type == PT.SWIPE) { addMarker(i, true, p, p.x2, p.y2); ls.add(intArrayOf(p.x, p.y, p.x2, p.y2)) }
        }
        if (ls.isNotEmpty()) {
            val lv = LinesView(this); lv.lines = ls
            val lp = lpBase(false); lp.width = WindowManager.LayoutParams.MATCH_PARENT; lp.height = WindowManager.LayoutParams.MATCH_PARENT; lp.x = 0; lp.y = 0
            wm.addView(lv, lp); lines = lv; lv.visibility = markerVis()
            // lines must sit under the markers: re-add markers after the lines layer
            val old = ArrayList(markers); old.forEach { try { wm.removeView(it.first) } catch (e: Exception) { }; wm.addView(it.first, it.second) }
            panel?.let { try { wm.removeView(it.view); wm.addView(it.view, panelLp) } catch (e: Exception) { } }
        }
    }

    private fun addMarker(index: Int, isEnd: Boolean, p: Pt, cx: Int, cy: Int) {
        val v = PointView(this, index + 1, p.type, isEnd)
        val lp = lpBase(!running); lp.width = v.size; lp.height = v.size
        lp.x = cx - v.size / 2; lp.y = cy - v.size / 2
        v.onDragStep = { dx, dy -> lp.x += dx.toInt(); lp.y += dy.toInt(); try { wm.updateViewLayout(v, lp) } catch (e: Exception) { } ; lines?.let { l -> syncLines(l) } }
        v.onMoved = { saveFromViews(); refreshLinesOnly() }
        v.onTap = { openEditor(index) }
        wm.addView(v, lp); markers.add(v to lp); markerOwner.add(index to isEnd)
        v.visibility = markerVis()
        // self-correct any offset between the requested and the real on-screen position
        v.post {
            if (v.width > 0) {
                val c = v.centerOnScreen(); val ex = c[0] - cx; val ey = c[1] - cy
                if (Math.abs(ex) > 2 || Math.abs(ey) > 2) { lp.x -= ex; lp.y -= ey; try { wm.updateViewLayout(v, lp) } catch (e: Exception) { } }
            }
        }
    }

    private fun currentCenters(): List<IntArray?> = markers.map { if (it.first.width > 0) it.first.centerOnScreen() else null }

    private fun syncLines(l: LinesView) {
        val d = store.draft(); val c = currentCenters(); val out = ArrayList<IntArray>()
        d.pts.forEachIndexed { i, p ->
            if (p.type == PT.SWIPE) {
                val s = markerOwner.indexOfFirst { it.first == i && !it.second }; val e = markerOwner.indexOfFirst { it.first == i && it.second }
                if (s >= 0 && e >= 0 && c[s] != null && c[e] != null) out.add(intArrayOf(c[s]!![0], c[s]!![1], c[e]!![0], c[e]!![1]))
            }
        }
        l.lines = out; l.invalidate()
    }
    private fun refreshLinesOnly() { lines?.let { syncLines(it) } }

    /** Writes the on-screen marker positions back into the saved script. */
    private fun saveFromViews(): Boolean {
        if (markers.isEmpty() || markersHidden) return true
        val d = store.draft(); val c = currentCenters()
        for (k in markers.indices) {
            val (i, end) = markerOwner[k]; val cc = c[k] ?: continue
            val p = d.pts.getOrNull(i) ?: continue
            if (end) { p.x2 = cc[0]; p.y2 = cc[1] } else { p.x = cc[0]; p.y = cc[1] }
        }
        return store.saveDraft(d)
    }

    private fun addPoint() {
        if (running) return
        if (!saveFromViews()) return
        val d = store.draft()
        if (prefs.mode == 0 && d.pts.size >= 1) { toast(L.t("وضع النقرة الواحدة: نقطة واحدة فقط", "Single tap mode: one point only")); return }
        if (d.pts.size >= 100) { toast(L.t("الحد الأقصى 100 نقطة", "Limit: 100 points")); return }
        if (markersHidden) setMarkersHidden(false)
        val n = d.pts.size
        d.pts.add(Pt(PT.TAP, screenW() / 2 + (n % 5) * Ui.dp(this, 20), screenH() / 3 + (n % 6) * Ui.dp(this, 18)))
        store.saveDraft(d); refreshPoints()
    }

    private fun removeLast() {
        if (running) return
        if (!saveFromViews()) return
        val d = store.draft()
        if (d.pts.isNotEmpty()) { d.pts.removeAt(d.pts.size - 1); store.saveDraft(d) }
        refreshPoints()
    }

    private fun closeEditor() { editor?.let { try { wm.removeView(it) } catch (e: Exception) { } }; editor = null }

    private fun openEditor(index: Int) {
        if (running) return
        saveFromViews()
        closeEditor()
        val d = store.draft(); val p = d.pts.getOrNull(index) ?: return
        val ed = EditorUi(this, p, index + 1,
            onChange = { store.saveDraft(d); },
            onDelete = { d.pts.removeAt(index); store.saveDraft(d); refreshPoints() },
            onClose = { store.saveDraft(d); refreshPoints() })
        val lp = lpBase(true); lp.width = (screenW() * 0.92).toInt(); lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; lp.y = Ui.dp(this, 24)
        // type change needs the markers redrawn: refresh when the editor closes
        wm.addView(ed.view, lp); editor = ed.view
    }

    // ---------- running ----------
    fun runScript(s: Script): Boolean {
        if (running || s.pts.isEmpty()) return false
        // never silently wipe the points the user has arranged: back up a non-empty draft first
        val cur = store.draft()
        if (cur.pts.isNotEmpty() && !store.put(cur.copy(store.newId(), L.t("نسخة احتياطية", "Backup") + " " + SimpleDateFormat("d/M HH:mm", Locale.getDefault()).format(Date())).also { it.schedule = 0; it.scheduleConfirmed = false })) return false
        if (!store.saveDraft(s.copy("draft", s.name))) return false
        if (s.pts.size > 1) prefs.mode = 1
        showPanel(); startRun(); return running
    }

    fun startRun() {
        if (running) return
        closeEditor(); if (!saveFromViews()) return
        val d = store.draft()
        if (d.pts.isEmpty()) { toast(L.t("أضف نقطة أولا (زر +)", "Add a point first (+ button)")); return }
        run = d; running = true; runId++; idx = 0; cycle = 0; clicks = 0; startT = SystemClock.elapsedRealtime()
        markers.forEach { (v, lp) ->
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            v.visibility = markerVis()
            try { wm.updateViewLayout(v, lp) } catch (e: Exception) { }
        }
        lines?.visibility = markerVis()
        panel?.setRunning(true); onState?.invoke()
        val id = runId
        if (d.stopMin > 0) h.postDelayed({ if (running && id == runId) stopRun(L.t("انتهت المدة", "Time is up")) }, d.stopMin * 60_000L)
        step(id)
    }

    private fun elapsedMs() = SystemClock.elapsedRealtime() - startT

    private fun step(id: Int) {
        if (!running || id != runId) return
        val d = run ?: return
        if (d.stopMin > 0 && elapsedMs() >= d.stopMin * 60_000L) { stopRun(L.t("انتهت المدة", "Time is up")); return }
        val p = d.pts[idx]
        val next = {
            idx++
            val last = idx >= d.pts.size
            if (last) { idx = 0; cycle++ }
            if (last && d.repeat > 0 && cycle >= d.repeat) stopRun(L.t("اكتمل التكرار", "Finished"))
            else if (p.type == PT.WAIT) step(id)
            else h.postDelayed({ step(id) }, Timing.delay(if (p.delay >= 0) p.delay else d.interval, d.jitter))
        }
        if (p.type == PT.WAIT) {
            h.postDelayed({ if (running && id == runId) next() }, Timing.delay(if (p.delay >= 0) p.delay else d.interval, d.jitter))
            return
        }
        val path = Path(); path.moveTo(p.x.toFloat(), p.y.toFloat())
        if (p.type == PT.SWIPE) path.lineTo(p.x2.toFloat(), p.y2.toFloat()) else path.lineTo(p.x.toFloat() + 0.1f, p.y.toFloat())
        val g = try { GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, p.holdMs().toLong().coerceAtLeast(1))).build() } catch (e: Exception) { null }
        if (g == null) { stopRun(L.t("تعذر تنفيذ النقرة", "Could not perform the tap")); return }
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gd: GestureDescription) { if (id == runId && running) { clicks++; buzz(); next() } }
            override fun onCancelled(gd: GestureDescription) { if (id == runId && running) stopRun(L.t("أُلغي تنفيذ النقرة", "Gesture cancelled")) }
        }, h)
        if (!ok) stopRun(L.t("تعذر تنفيذ النقرة", "Could not perform the tap"))
    }

    private fun buzz() {
        if (!prefs.vibrate) return
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE)) else @Suppress("DEPRECATION") v.vibrate(15)
        } catch (e: Exception) { }
    }

    /** why = null stops quietly (no toast, no history). */
    fun stopRun(why: String?) {
        if (!running) return
        running = false; runId++
        h.removeCallbacksAndMessages(null)
        val secs = (elapsedMs() / 1000).toInt()
        markers.forEach { (v, lp) ->
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv(); v.visibility = markerVis()
            try { wm.updateViewLayout(v, lp) } catch (e: Exception) { }
        }
        lines?.visibility = markerVis()
        panel?.setRunning(false)
        if (why != null) {
            store.addHistory(HistItem(System.currentTimeMillis(), run?.name?.ifBlank { null } ?: L.t("تشغيل مباشر", "Quick run"), clicks, secs, why))
            toast("$why  ($clicks)")
        }
        onState?.invoke()
    }
}

/** Exact alarms are optional special access, never a prerequisite for manual runs. */
object Alarms {
    private fun manager(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)
    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 31 || manager(ctx).canScheduleExactAlarms()
    private fun key(ctx: Context, id: String) = Intent(ctx, ScheduleReceiver::class.java)
        .setData(Uri.Builder().scheme("bplus-autoclicker").authority("schedule").appendPath(id).build())
    fun arm(ctx: Context, s: Script): Boolean {
        if (!allowed(ctx)) return false
        return try {
            val trigger = PendingIntent.getBroadcast(ctx, 0, key(ctx, s.id).putExtra("at", s.schedule), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager(ctx).setAlarmClock(AlarmManager.AlarmClockInfo(s.schedule, PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)), trigger)
            true
        } catch (e: SecurityException) { false } catch (e: IllegalStateException) { false }
    }
    fun cancel(ctx: Context, id: String) {
        val intent = PendingIntent.getBroadcast(ctx, 0, key(ctx, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
        if (intent != null) { manager(ctx).cancel(intent); intent.cancel() }
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.data?.lastPathSegment ?: return
        L.mode = Prefs(c).lang; L.resolve(c)
        val store = Store(c)
        val s = store.get(id) ?: return
        if (!s.scheduleConfirmed || s.schedule <= 0 || s.schedule != i.getLongExtra("at", 0) || s.schedule > System.currentTimeMillis()) return
        s.schedule = 0; s.scheduleConfirmed = false
        if (!store.put(s)) return
        val svc = ClickService.inst
        val reason = when {
            svc == null -> L.t("الخدمة كانت متوقفة", "the service was off")
            svc.running -> L.t("تشغيل آخر قيد التنفيذ", "another run was active")
            !c.getSystemService(PowerManager::class.java).isInteractive || c.getSystemService(KeyguardManager::class.java).isKeyguardLocked -> L.t("الشاشة مغلقة أو مقفلة", "the screen was off or locked")
            !svc.runScript(s) -> L.t("تعذّر بدء السكربت", "the script could not start")
            else -> return
        }
        val missed = L.t("فاتت الجدولة: $reason", "Missed schedule: $reason")
        store.addHistory(HistItem(System.currentTimeMillis(), s.name, 0, 0, missed))
        Toast.makeText(c, missed, Toast.LENGTH_LONG).show()
    }
}

/** Restore future alarms only. Never unexpectedly run an overdue script. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) return
        L.mode = Prefs(c).lang; L.resolve(c)
        val store = Store(c); val now = System.currentTimeMillis()
        store.list().filter { it.schedule > 0 }.forEach { s ->
            if (!s.scheduleConfirmed) return@forEach // Old builds could show schedules that were never armed.
            if (s.schedule > now) Alarms.arm(c, s)
            else {
                s.schedule = 0; s.scheduleConfirmed = false
                if (store.put(s)) store.addHistory(HistItem(now, s.name, 0, 0, L.t("فاتت الجدولة: لم يبدأ السكربت في موعده", "Missed schedule: the script did not start on time")))
            }
        }
    }
}
