package com.bplus.autoclicker

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.OnBackPressedCallback
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : androidx.activity.ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    lateinit var prefs: Prefs
    lateinit var store: Store
    var tab = 0
    private var sub: (() -> View)? = null
    private lateinit var content: FrameLayout
    private lateinit var tabBar: LinearLayout

    private val intervals = intArrayOf(10, 20, 50, 100, 200, 300, 500, 750, 1000, 1500, 2000, 3000, 5000, 10000, 30000, 60000)
    private val repeats = intArrayOf(0, 1, 5, 10, 20, 50, 100, 300, 500, 1000, 5000)
    private val stops = intArrayOf(0, 1, 5, 10, 30, 60, 120, 360)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this); store = Store(this)
        applyLook()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (sub != null) { sub = null; render() } else if (tab != 0) { tab = 0; render() } else finish() }
        })
        build(); render()
        if (prefs.autoUpdate && System.currentTimeMillis() - prefs.lastCheck > 6 * 3600_000L) checkUpdate(true)
    }

    override fun onResume() { super.onResume(); ClickService.onState = { ui.post { if (!isFinishing && sub == null) render() } }; if (::content.isInitialized) render() }
    override fun onPause() { super.onPause(); ClickService.onState = null }

    private fun applyLook() {
        L.mode = prefs.lang; L.resolve(this); Th.mode = prefs.theme; Th.resolve(this)
        window.decorView.layoutDirection = if (L.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        window.statusBarColor = Th.bg; window.navigationBarColor = Th.bar
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (Th.dark) 0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or 0x10)
    }

    override fun setContentView(view: View) {
        val box = FrameLayout(this)
        box.addView(view, FrameLayout.LayoutParams(-1, -1))
        box.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION")
            v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            ins
        }
        super.setContentView(box)
        box.requestApplyInsets()
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun rtlD(d: AlertDialog) { d.window?.decorView?.layoutDirection = if (L.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }

    // ---------------- frame: content + tab bar ----------------
    private fun build() {
        val root = Ui.col(this); root.setBackgroundColor(Th.bg)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        tabBar = Ui.row(this)
        root.addView(tabBar, LinearLayout.LayoutParams(-1, Ui.dp(this, 58)))
        setContentView(root)
    }

    private fun render() {
        applyLook()
        (content.parent as? View)?.setBackgroundColor(Th.bg)
        tabBar.removeAllViews(); tabBar.setBackgroundColor(Th.bar)
        listOf(L.t("الرئيسية", "Home"), L.t("السكربتات", "Scripts"), L.t("السجل", "History"), L.t("الإعدادات", "Settings")).forEachIndexed { i, n ->
            val t = Ui.tv(this, n, 13f, if (i == tab && sub == null) Th.accent else Th.muted, i == tab)
            t.gravity = Gravity.CENTER; t.setOnClickListener { tab = i; sub = null; render() }
            tabBar.addView(t, LinearLayout.LayoutParams(0, -1, 1f))
        }
        content.removeAllViews()
        content.addView(sub?.invoke() ?: when (tab) { 0 -> homeView(); 1 -> scriptsView(); 2 -> historyView(); else -> settingsView() }, FrameLayout.LayoutParams(-1, -1))
    }

    fun goTab(i: Int) { tab = i; sub = null; render() }
    fun goAbout() { sub = { aboutView() }; render() }

    private fun scrollPage(title: String, onBack: (() -> Unit)?): Pair<LinearLayout, LinearLayout> {
        val page = Ui.page(this, title, onBack)
        val sv = ScrollView(this); val l = Ui.col(this); l.setPadding(0, 0, 0, Ui.dp(this, 16)); sv.addView(l); page.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        return page to l
    }

    private fun step(arr: IntArray, cur: Int, dir: Int): Int {
        var b = 0; for (i in arr.indices) if (Math.abs(arr[i] - cur) < Math.abs(arr[b] - cur)) b = i
        if (arr[b] != cur && ((dir > 0 && arr[b] > cur) || (dir < 0 && arr[b] < cur))) return arr[b]
        return arr[(b + dir).coerceIn(0, arr.size - 1)]
    }

    private fun askNumber(title: String, cur: Int, unit: String, min: Int, max: Int, onOk: (Int) -> Unit) {
        Sheet.ask(this, title, if (cur > 0) cur.toString() else "", L.t("حفظ", "Save")) { s ->
            val n = s.trim().toIntOrNull(); if (n == null || n < min || n > max) toast(L.t("أدخل رقما بين $min و $max $unit", "Enter a number from $min to $max $unit")) else onOk(n)
        }
    }

    // ---------------- Home ----------------
    private fun disclosure(then: () -> Unit) {
        if (prefs.disclosed) { then(); return }
        val b = Ui.col(this)
        b.addView(Ui.tv(this, L.t("يحتاج التطبيق إلى تفعيل خدمة «إمكانية الوصول» ليتمكن من تنفيذ النقرات والسحبات التي تحددها أنت على الشاشة وعرض اللوحة العائمة فوق التطبيقات.", "The app needs the Accessibility service turned on so it can perform the taps and swipes you set up and show the floating panel over other apps."), 15f, Th.text).apply { setPadding(0, 0, 0, Ui.dp(this@MainActivity, 8)) })
        b.addView(Ui.tv(this, L.t("لا يقرأ التطبيق محتوى شاشتك ولا كلمات المرور ولا يجمع أي بيانات، ولا يرسل أي شيء من جهازك إلا فحص التحديثات من GitHub. يمكنك إيقاف الخدمة في أي وقت من إعدادات الجهاز.", "It does not read your screen, passwords or other content, and sends nothing from your phone except the update check on GitHub. You can turn the service off any time in the phone settings."), 13f, Th.muted))
        var dlg: android.app.Dialog? = null
        b.addView(Sheet.primary(this, L.t("موافق، فتح الإعدادات", "Agree and open settings")) { prefs.disclosed = true; dlg?.dismiss(); then() }, Ui.lp(-1, -2, 0f, 0, this).also { it.topMargin = Ui.dp(this, 16) })
        b.addView(Sheet.quiet(this, L.t("ليس الآن", "Not now"), Th.muted) { dlg?.dismiss() })
        dlg = Sheet.show(this, L.t("تفعيل الخدمة", "Turn on the service"), b)
    }

    private fun openA11y() { try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (e: Exception) { toast(L.t("افتح إعدادات إمكانية الوصول يدويا", "Open Accessibility settings manually")) } }

    private fun homeView(): View {
        val c = this
        val (page, l) = scrollPage("B+ AutoClicker", null)
        val d = store.draft(); val on = ClickService.enabled(c); val svc = ClickService.inst
        val st = Ui.card(c)
        val r1 = Ui.row(c)
        r1.addView(Ui.tv(c, L.t("الحالة", "Status"), 15f, Th.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        val status = when {
            !on -> L.t("الخدمة متوقفة", "Service off")
            svc == null -> L.t("الخدمة غير متصلة", "Service not connected")
            else -> L.t("الخدمة مفعّلة", "Service on")
        }
        r1.addView(Ui.tv(c, status, 13f, 0xFFFFFFFF.toInt(), true).apply {
            background = Ui.bg(if (on && svc != null) 0xFF1D6B3C.toInt() else 0xFFB3412F.toInt(), 14, c); setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4)) })
        st.addView(r1)
        if (!on) {
            st.addView(Ui.tv(c, L.t("فعّل «B+ AutoClicker» من إمكانية الوصول لتعمل النقرات.", "Turn on \u201cB+ AutoClicker\u201d in Accessibility so taps can run."), 13f, Th.muted).apply { setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6)) })
            st.addView(Ui.btn(c, L.t("تفعيل الخدمة", "Turn on the service"), true) { disclosure { openA11y() } })
        }
        l.addView(st)
        l.addView(Sheet.chips(c, listOf(L.t("نقرة واحدة", "Single tap"), L.t("نقاط متعددة", "Multi point")), prefs.mode) { m ->
            if (m == 0 && d.pts.size > 1) {
                Sheet.confirm(c, L.t("وضع النقرة الواحدة يستخدم نقطة واحدة فقط؛ سيُحذف ${d.pts.size - 1} نقطة إضافية.", "Single tap mode uses one point only; ${d.pts.size - 1} extra point(s) will be deleted."), L.t("حذف والتبديل", "Delete and switch"), true, onCancel = { render() }) {
                    while (d.pts.size > 1) d.pts.removeAt(d.pts.size - 1)
                    if (store.saveDraft(d)) { prefs.mode = 0; svc?.refreshPoints() }
                    render()
                }
            } else { prefs.mode = m; render() }
        })
        val pc = Ui.card(c)
        pc.addView(Ui.stepRow(c, L.t("الفاصل بين النقرات", "Interval"), Timing.label(d.interval),
            { d.interval = step(intervals, d.interval, -1); store.saveDraft(d); render() },
            { d.interval = step(intervals, d.interval, 1); store.saveDraft(d); render() },
            { askNumber(L.t("الفاصل بالمللي ثانية", "Interval in ms"), d.interval, "ms", 1, 3_600_000) { n -> d.interval = n; store.saveDraft(d); render() } }))
        pc.addView(Ui.stepRow(c, L.t("عدد التكرار", "Repeat"), if (d.repeat == 0) L.t("بلا حد", "Endless") else "${d.repeat}\u00D7",
            { d.repeat = step(repeats, d.repeat, -1); store.saveDraft(d); render() },
            { d.repeat = step(repeats, d.repeat, 1); store.saveDraft(d); render() },
            { askNumber(L.t("عدد التكرار (0 = بلا حد)", "Repeat count"), d.repeat, "", 0, 1_000_000) { n -> d.repeat = n; store.saveDraft(d); render() } }))
        pc.addView(Ui.stepRow(c, L.t("إيقاف بعد", "Stop after"), if (d.stopMin == 0) L.t("بلا", "Never") else "${d.stopMin} " + L.t("د", "min"),
            { d.stopMin = step(stops, d.stopMin, -1); store.saveDraft(d); render() },
            { d.stopMin = step(stops, d.stopMin, 1); store.saveDraft(d); render() },
            { askNumber(L.t("إيقاف بعد (دقائق، 0 = بلا)", "Stop after (minutes)"), d.stopMin, "", 0, 100_000) { n -> d.stopMin = n; store.saveDraft(d); render() } }))
        val jr = Ui.switchRow(c, L.t("عشوائية بسيطة في التوقيت", "Slight timing randomness"), L.t("±20% على كل فاصل", "\u00B120% on each delay"), d.jitter) { v -> d.jitter = v; if (!store.saveDraft(d)) render() }
        (jr.layoutParams as LinearLayout.LayoutParams).setMargins(0, Ui.dp(c, 6), 0, 0); jr.setBackgroundColor(0); pc.addView(jr)
        l.addView(pc)
        val pts = Ui.card(c)
        val ptRow = Ui.row(c)
        ptRow.addView(Ui.tv(c, L.t("النقاط الحالية: ${d.pts.size}", "Current points: ${d.pts.size}"), 15f, Th.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        ptRow.addView(Ui.tv(c, L.t("مسح", "Clear"), 14f, 0xFFFF7A7A.toInt(), true).apply { setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6)); setOnClickListener {
            if (d.pts.isNotEmpty()) Sheet.confirm(c, L.t("مسح كل النقاط الحالية (${d.pts.size})؟", "Clear all current points (${d.pts.size})?"), L.t("مسح", "Clear"), true) { d.pts.clear(); store.saveDraft(d); svc?.refreshPoints(); render() }
        } })
        pts.addView(ptRow)
        pts.addView(Ui.tv(c, L.t("أضف النقاط بزر + في اللوحة العائمة، واسحبها لمكانها، واضغطها لتعديل نوعها.", "Add points with + on the floating panel, drag them into place, tap one to edit its type."), 12f, Th.muted))
        l.addView(pts)
        val shown = svc?.panelShown() == true
        l.addView(Sheet.primary(c, if (shown) L.t("إغلاق اللوحة العائمة", "Close floating panel") else L.t("تشغيل اللوحة العائمة", "Show floating panel")) {
            if (!ClickService.enabled(c) || svc == null) disclosure { openA11y() }
            else if (shown) { svc.stopRun(null); svc.hidePanel(); render() }
            else { svc.showPanel(); toast(L.t("افتح التطبيق المطلوب ثم اضغط زر التشغيل في اللوحة", "Open the target app, then press play on the panel")); render() }
        }, Ui.lp(-1, -2, 0f, 6, c))
        l.addView(Ui.btn(c, L.t("حفظ كسكربت", "Save as script")) {
            if (d.pts.isEmpty()) toast(L.t("لا توجد نقاط لحفظها", "No points to save"))
            else Sheet.ask(c, L.t("اسم السكربت", "Script name"), "", L.t("حفظ", "Save")) { n ->
                if (store.put(store.draft().copy(store.newId(), n.trim().ifBlank { L.t("سكربت", "Script") }.take(60)))) toast(L.t("تم الحفظ", "Saved"))
            }
        }, Ui.lp(-1, -2, 0f, 6, c))
        return page
    }

    // ---------------- Scripts ----------------
    private fun loadScript(s: Script) {
        // never silently wipe the points the user has arranged on Home: ask first, offering to save them
        if (store.draft().pts.isNotEmpty()) {
            val body = Ui.col(this)
            body.addView(Ui.tv(this, L.t("لديك نقاط غير محفوظة في الرئيسية. تحميل «${s.name}» سيستبدلها.", "You have unsaved points on Home. Loading \u201c${s.name}\u201d will replace them."), 15f, Th.text))
            var dlg: android.app.Dialog? = null
            body.addView(Sheet.primary(this, L.t("حفظها كسكربت ثم التحميل", "Save them as a script, then load")) {
                if (store.put(store.draft().copy(store.newId(), L.t("قبل التحميل", "Before load") + " " + when1(System.currentTimeMillis())).also { it.schedule = 0; it.scheduleConfirmed = false })) {
                    dlg?.dismiss(); loadScriptNow(s)
                } })
            body.addView(Sheet.quiet(this, L.t("استبدال بدون حفظ", "Replace without saving"), 0xFFFF7A7A.toInt()) { dlg?.dismiss(); loadScriptNow(s) })
            body.addView(Sheet.quiet(this, L.t("إلغاء", "Cancel"), Th.muted) { dlg?.dismiss() })
            dlg = Sheet.show(this, L.t("استبدال النقاط الحالية؟", "Replace current points?"), body)
            return
        }
        loadScriptNow(s)
    }

    private fun loadScriptNow(s: Script) {
        if (!store.saveDraft(s.copy("draft", s.name))) return
        prefs.mode = if (s.pts.size > 1) 1 else prefs.mode
        ClickService.inst?.refreshPoints()
        toast(L.t("تم التحميل. شغّل اللوحة العائمة ثم اضغط تشغيل.", "Loaded. Show the floating panel and press play."))
        tab = 0; sub = null; render()
    }

    private fun when1(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    private fun schedule(s: Script) {
        if (s.pts.isEmpty()) { toast(L.t("لا توجد نقاط في السكربت", "The script has no points")); return }
        if (!Alarms.allowed(this)) {
            Sheet.confirm(this, L.t("اسمح بالمنبّهات والتذكيرات لبدء السكربت في الموعد، ثم ارجع وحدد الوقت. التشغيل اليدوي لا يحتاج هذا الإذن.", "Allow Alarms & reminders for an exact start, then return and choose a time. Manual runs do not need this access."), L.t("فتح الإعدادات", "Open settings"), false) {
                try { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) }
                catch (e: Exception) { toast(L.t("افتح المنبّهات والتذكيرات في إعدادات الجهاز", "Open Alarms & reminders in system settings")) }
            }
            return
        }
        val now = Calendar.getInstance()
        TimePickerDialog(this, { _, hh, mm ->
            val t = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hh); set(Calendar.MINUTE, mm); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1) }
            val current = store.get(s.id) ?: return@TimePickerDialog
            val candidate = current.copy().also { it.schedule = t.timeInMillis; it.scheduleConfirmed = true }
            if (!Alarms.arm(this, candidate)) {
                toast(L.t("تعذّرت الجدولة، تحقّق من إذن المنبّهات", "Could not schedule; check Alarms & reminders")); return@TimePickerDialog
            }
            if (!store.put(candidate)) {
                Alarms.cancel(this, s.id)
                if (current.scheduleConfirmed && current.schedule > System.currentTimeMillis()) Alarms.arm(this, current)
                return@TimePickerDialog
            }
            toast(L.t("سيبدأ التشغيل ${when1(t.timeInMillis)} (شغّل الخدمة والشاشة)", "Will start at ${when1(t.timeInMillis)} (service must be on, screen awake)")); render()
        }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), false).show()
    }

    private fun scriptMenu(s: Script) {
        val items = mutableListOf<Triple<String, Int, () -> Any?>>()
        items.add(Triple(L.t("تغيير الاسم", "Rename"), Th.text) { Sheet.ask(this, L.t("اسم السكربت", "Script name"), s.name, L.t("حفظ", "Save")) { n -> s.name = n.trim().ifBlank { s.name }.take(60); store.put(s); render() } })
        items.add(Triple(L.t("جدولة بدء التشغيل", "Schedule start"), Th.text) { schedule(s) })
        if (s.schedule > 0) items.add(Triple(L.t("إلغاء الجدولة", "Cancel schedule"), Th.text) {
            if (store.put((store.get(s.id) ?: s).copy().also { it.schedule = 0; it.scheduleConfirmed = false })) Alarms.cancel(this, s.id); render() })
        items.add(Triple(L.t("نسخ", "Duplicate"), Th.text) { store.put(s.copy(store.newId(), s.name + " 2").also { it.schedule = 0; it.scheduleConfirmed = false }); render() })
        items.add(Triple(L.t("مشاركة / تصدير", "Share / export"), Th.text) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, store.export(s)), L.t("مشاركة", "Share"))) })
        items.add(Triple(L.t("حذف", "Delete"), 0xFFFF7A7A.toInt()) { Sheet.confirm(this, L.t("حذف «${s.name}»؟", "Delete \u201c${s.name}\u201d?"), L.t("حذف", "Delete"), true) {
            if (store.delete(s.id)) Alarms.cancel(this, s.id); render() } })
        Sheet.menu(this, s.name, items)
    }

    private fun scriptsView(): View {
        val c = this
        val (page, l) = scrollPage(L.t("السكربتات", "Scripts"), null)
        val list = store.list()
        if (list.isEmpty()) l.addView(Ui.tv(c, L.t("لا توجد سكربتات محفوظة بعد. جهّز نقاطك في الرئيسية ثم «حفظ كسكربت».", "No saved scripts yet. Set up your points on Home, then \u201cSave as script\u201d."), 14f, Th.muted).apply { setPadding(Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16)) })
        list.forEach { s ->
            val card = Ui.card(c)
            val r = Ui.row(c)
            r.addView(Ui.tv(c, s.name, 16f, Th.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(Ui.tv(c, L.t("${s.pts.size} نقطة", "${s.pts.size} pts") + " \u00B7 " + (if (s.repeat == 0) "\u221E" else "${s.repeat}\u00D7"), 12f, Th.text).apply { background = Ui.bg(if (Th.dark) 0xFF243055.toInt() else 0xFFE4E9F5.toInt(), 14, c); setPadding(Ui.dp(c, 10), Ui.dp(c, 3), Ui.dp(c, 10), Ui.dp(c, 3)) })
            card.addView(r)
            val sched = when {
                s.schedule == 0L -> Timing.label(s.interval)
                !s.scheduleConfirmed -> L.t("جدولة من نسخة سابقة: حدّد الموعد من جديد", "Schedule from an older version: choose a new time")
                s.schedule <= System.currentTimeMillis() -> L.t("لم يُؤكّد بدء الجدولة", "Scheduled start not confirmed")
                !Alarms.allowed(c) -> L.t("الجدولة معلّقة: إذن المنبّهات غير متاح", "Schedule paused: alarms access is off")
                else -> L.t("مجدول: ${when1(s.schedule)}", "Scheduled: ${when1(s.schedule)}")
            }
            card.addView(Ui.tv(c, sched, 12f, Th.muted).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 8)) })
            val br = Ui.row(c)
            br.addView(Ui.btn(c, L.t("تحميل", "Load"), true) { loadScript(s) }, Ui.lp(0, -2, 1f, 2, c))
            br.addView(Ui.btn(c, L.t("خيارات", "Options")) { scriptMenu(s) }, Ui.lp(0, -2, 1f, 2, c))
            card.addView(br); l.addView(card)
        }
        l.addView(Ui.btn(c, L.t("استيراد سكربت من الحافظة", "Import script from clipboard")) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val txt = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
            val s = store.import(txt)
            if (s == null) toast(L.t("لا يوجد سكربت صالح في الحافظة", "No valid script in the clipboard")) else if (store.put(s)) { toast(L.t("تم الاستيراد", "Imported")); render() }
        }, Ui.lp(-1, -2, 0f, 6, c))
        return page
    }

    // ---------------- History ----------------
    private fun historyView(): View {
        val c = this
        val (page, l) = scrollPage(L.t("السجل", "History"), null)
        val h = store.history()
        if (h.isEmpty()) l.addView(Ui.tv(c, L.t("لا توجد تشغيلات بعد.", "No runs yet."), 14f, Th.muted).apply { setPadding(Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16)) })
        val f = SimpleDateFormat("d/M HH:mm", Locale.getDefault())
        h.forEach {
            val card = Ui.card(c)
            card.addView(Ui.tv(c, it.name, 15f, Th.text, true))
            card.addView(Ui.tv(c, L.t("${it.clicks} نقرة", "${it.clicks} clicks") + " \u00B7 ${it.secs} " + L.t("ث", "s") + " \u00B7 ${f.format(Date(it.time))}", 12f, Th.muted))
            card.addView(Ui.tv(c, it.why, 12f, Th.muted)); l.addView(card)
        }
        if (h.isNotEmpty()) l.addView(Ui.btn(c, L.t("مسح السجل", "Clear history")) { Sheet.confirm(c, L.t("مسح كل السجل؟", "Clear the whole history?"), L.t("مسح", "Clear"), true) { store.clearHistory(); render() } }, Ui.lp(-1, -2, 0f, 6, c))
        return page
    }

    // ---------------- Settings ----------------
    private fun choice(title: String, items: List<String>, cur: Int, onPick: (Int) -> Unit) {
        Sheet.menu(this, title, items.mapIndexed { i, n -> Triple((if (i == cur) "\u2713  " else "") + n, if (i == cur) Th.accent else Th.text) { onPick(i) } })
    }

    private fun pickApps() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val sel = prefs.stopApps.toMutableSet()
        val col = Ui.col(this); val sv = ScrollView(this); sv.addView(col)
        var dlg: android.app.Dialog? = null
        apps.forEach { (pkg, name) ->
            val t = Slot(this, name, pkg in sel); t.setOnClickListener { if (pkg in sel) sel.remove(pkg) else sel.add(pkg); t.on = pkg in sel }; col.addView(t)
        }
        val box = Ui.col(this)
        box.addView(sv, LinearLayout.LayoutParams(-1, Ui.dp(this, 380)))
        box.addView(Sheet.primary(this, L.t("تم", "Done")) { prefs.stopApps = sel; dlg?.dismiss(); render() }, Ui.lp(-1, -2, 0f, 0, this).also { it.topMargin = Ui.dp(this, 10) })
        dlg = Sheet.show(this, L.t("أوقف التشغيل عند فتح:", "Stop when this app opens:"), box)
    }

    private class Slot(c: Context, name: String, on0: Boolean) : TextView(c) {
        var on = on0; set(v) { field = v; text = (if (v) "\u2713  " else "      ") + name }
        private val name = name
        init { textSize = 16f; setTextColor(Th.text); setPadding(Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12)); text = (if (on0) "\u2713  " else "      ") + name }
    }

    private fun settingsView(): View {
        val c = this
        val (page, l) = scrollPage(L.t("الإعدادات", "Settings"), null)
        fun relook() { render() }
        val langs = listOf(L.t("لغة الجهاز", "Device language"), "العربية", "English")
        l.addView(Ui.panelRow(c, L.t("اللغة", "Language"), langs[prefs.lang]) { choice(L.t("اللغة", "Language"), langs, prefs.lang) { prefs.lang = it; relook() } })
        val themes = listOf(L.t("مظهر الجهاز", "Device"), L.t("فاتح", "Light"), L.t("داكن", "Dark"))
        l.addView(Ui.panelRow(c, L.t("المظهر", "Theme"), themes[prefs.theme]) { choice(L.t("المظهر", "Theme"), themes, prefs.theme) { prefs.theme = it; relook() } })
        val panels = listOf(L.t("شريط أفقي", "Horizontal bar"), L.t("عمود جانبي (الافتراضي)", "Side column (default)"), L.t("دائرة B+ تتوسع", "B+ bubble"))
        l.addView(Ui.panelRow(c, L.t("شكل اللوحة العائمة", "Floating panel style"), panels[prefs.panel]) { choice(L.t("شكل اللوحة العائمة", "Floating panel style"), panels, prefs.panel) { prefs.panel = it; prefs.panelX = -1; prefs.panelY = -1; ClickService.inst?.restylePanel(); relook() } })
        l.addView(Ui.switchRow(c, L.t("اهتزاز عند كل نقرة", "Vibrate on each tap"), "", prefs.vibrate) { prefs.vibrate = it })
        l.addView(Ui.switchRow(c, L.t("إيقاف تلقائي عند إطفاء الشاشة", "Stop when the screen turns off"), "", prefs.stopScreenOff) { prefs.stopScreenOff = it })
        l.addView(Ui.switchRow(c, L.t("إخفاء النقاط أثناء التشغيل", "Hide points while running"), "", prefs.hidePoints) { prefs.hidePoints = it })
        val n = prefs.stopApps.size
        l.addView(Ui.panelRow(c, L.t("إيقاف عند فتح تطبيق محدد", "Stop when a chosen app opens"), if (n == 0) L.t("لا شيء", "None") else L.t("$n تطبيق", "$n apps")) { pickApps() })
        l.addView(Ui.switchRow(c, L.t("تحديث تلقائي من GitHub", "Auto-check updates (GitHub)"), "", prefs.autoUpdate) { prefs.autoUpdate = it })
        l.addView(Ui.switchRow(c, L.t("يشمل النسخ التجريبية", "Include pre-releases"), "", prefs.prerelease) { prefs.prerelease = it })
        l.addView(Ui.panelRow(c, L.t("التحديث", "Update"), L.t("التحقق من تحديث جديد", "Check for a new version")) { checkUpdate(false) })
        l.addView(Ui.panelRow(c, L.t("حول", "About"), L.t("الإصدار والمطور", "Version and developer")) { sub = { aboutView() }; render() })
        return page
    }

    // ---------------- About ----------------
    private fun link(u: String) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (e: Exception) { } }

    private fun aboutView(): View {
        val c = this
        val ver = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        val (page, l) = scrollPage(L.t("حول", "About"), { sub = null; render() })
        val ic = ImageView(c); ic.setImageResource(R.mipmap.ic_launcher); l.addView(ic, LinearLayout.LayoutParams(Ui.dp(c, 84), Ui.dp(c, 84)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(c, 10) })
        l.addView(Ui.tv(c, "B+ AutoClicker", 20f, Th.text, true).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER })
        l.addView(Ui.tv(c, L.t("الإصدار $ver", "Version $ver"), 13f, Th.muted).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER })
        l.addView(Ui.btn(c, L.t("التحقق من تحديث", "Check for update"), true) { checkUpdate(false) }, Ui.lp(-1, -2, 0f, 6, c))
        val dev = Ui.col(c); dev.background = Ui.bg(Th.panel, 16, c); dev.setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 14))
        dev.addView(Ui.tv(c, L.t("المطور", "Developer"), 13f, Th.muted))
        dev.addView(Ui.tv(c, L.t("باسم حلمي (أبو عمر)", "Basem Helmy (Abu Omar)"), 18f, Th.text, true).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 2)) })
        dev.addView(Ui.tv(c, "Bplus Software", 14f))
        dev.addView(Ui.tv(c, "basem.sadoun@gmail.com", 14f, Th.muted).apply { setPadding(0, Ui.dp(c, 2), 0, 0); textDirection = View.TEXT_DIRECTION_LTR })
        l.addView(dev, Ui.lp(-1, -2, 0f, 4, c).also { it.topMargin = Ui.dp(c, 14); it.bottomMargin = Ui.dp(c, 10) })
        val contacts = Ui.row(c)
        listOf(L.t("البريد", "Email") to "mailto:basem.sadoun@gmail.com", L.t("فيسبوك", "Facebook") to "https://www.facebook.com/share/1Dc1WUNHUF/",
            L.t("يوتيوب", "YouTube") to "https://youtube.com/@basem.sadoun", L.t("جيت هب", "GitHub") to "https://github.com/Bplus-Software").forEach { (nm, u) ->
            contacts.addView(Ui.btn(c, nm) { link(u) }.apply { textSize = 13f; setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0) }, Ui.lp(0, -2, 1f, 4, c))
        }
        l.addView(contacts)
        l.addView(Ui.tv(c, L.t("الرجاء الدعاء لوالدي (حلمي سعدون) بالرحمة والمغفرة.", "Please pray for mercy and forgiveness for my late father (Helmi Saadoun)."), 14f, Th.muted).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16)); background = Ui.bg(Th.panel, 16, c); layoutParams = Ui.lp(-1, -2, 0f, 4, c).also { it.topMargin = Ui.dp(c, 14) } })
        return page
    }

    // ---------------- Updates ----------------
    private var checkingUpdate = false
    private var downloadingUpdate = false
    private fun mb(b: Long) = String.format(Locale.US, "%.1f", b / 1048576.0)

    /** silent = launch-time check: stays quiet unless a newer version exists. */
    private fun checkUpdate(silent: Boolean) {
        if (checkingUpdate || downloadingUpdate) { if (!silent) toast(L.t("التحقق أو التنزيل جارٍ بالفعل", "An update check or download is already running")); return }
        checkingUpdate = true
        val dlg = if (silent) null else AlertDialog.Builder(this).setMessage(L.t("جاري التحقق...", "Checking...")).setCancelable(false).create().also { rtlD(it) }.also { it.show() }
        thread {
            val cur = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
            val check = runCatching { Updater.latest(prefs.prerelease) }
            ui.post {
                checkingUpdate = false
                val r = check.getOrNull()
                if (isFinishing || isDestroyed) return@post
                dlg?.dismiss()
                prefs.lastCheck = System.currentTimeMillis()
                if (r == null) {
                    if (!silent) toast(if (check.isFailure) L.t("تعذّر التحقق من التحديث", "Could not check for updates") else L.t("لم يُعثر على إصدار متاح لقناة التحديث الحالية", "No release found for the current update channel"))
                    return@post
                }
                if (!Updater.newer(r.version, cur)) { if (!silent) toast(L.t("أنت على آخر إصدار ($cur)", "You are on the latest version ($cur)")); return@post }
                if (r.sha256.isEmpty()) { if (!silent) toast(L.t("هذا الإصدار بدون بصمة تحقق، لن يتم تثبيته", "This release has no checksum, it will not be installed")); return@post }
                val body = Ui.col(this)
                body.addView(Ui.tv(this, "$cur  >  ${r.version}", 22f, Th.text, true).apply { setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4)) })
                body.addView(Ui.tv(this, "${mb(r.size)} ${L.t("ميجا", "MB")}", 14f, Th.muted))
                body.addView(Ui.tv(this, L.t("سكربتاتك وإعداداتك تبقى كما هي.", "Your scripts and settings stay."), 14f, Th.muted).apply { setPadding(0, Ui.dp(this@MainActivity, 6), 0, Ui.dp(this@MainActivity, 18)) })
                var sh: android.app.Dialog? = null
                body.addView(Sheet.primary(this, L.t("تنزيل وتثبيت", "Download and install")) { sh?.dismiss(); doUpdate(r) })
                body.addView(Sheet.quiet(this, L.t("لاحقًا", "Later"), Th.muted) { sh?.dismiss() })
                sh = Sheet.show(this, L.t("تحديث جديد متاح", "Update available"), body)
            }
        }
    }

    private fun doUpdate(r: Release) {
        if (downloadingUpdate) return
        downloadingUpdate = true
        val body = Ui.col(this)
        val pct = Ui.tv(this, "0%", 22f, Th.text, true)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); bar.max = 100
        bar.progressTintList = android.content.res.ColorStateList.valueOf(Th.accent)
        body.addView(pct); body.addView(bar, Ui.lp(-1, -2, 0f, 0, this).also { it.topMargin = Ui.dp(this, 10); it.bottomMargin = Ui.dp(this, 10) })
        val dlg = Sheet.show(this, L.t("جاري التنزيل", "Downloading"), body); dlg.setCancelable(false)
        thread {
            val res = Updater.download(this, r) { p -> ui.post { if (!isFinishing && !isDestroyed) { pct.text = "$p%"; bar.progress = p } } }
            val f = res.file
            val verified = f != null && Updater.validUpgrade(this, f, r)
            ui.post {
                downloadingUpdate = false
                if (isFinishing || isDestroyed) { f?.delete(); return@post }
                dlg.dismiss()
                when {
                    f == null && res.hashBad -> toast(L.t("الملف الذي نُزّل لا يطابق البصمة، أُلغي التثبيت", "The downloaded file does not match its checksum, install cancelled"))
                    f == null -> toast(L.t("تعذّر التنزيل، تحقق من الاتصال بالإنترنت", "The download failed, check the internet connection"))
                    !verified -> { f.delete(); toast(L.t("الحزمة أو الإصدار أو التوقيع غير مطابق؛ أُلغي التثبيت", "Package, version or signature does not match; install cancelled")) }
                    else -> try {
                        if (!Updater.install(this, f)) { f.delete(); toast(L.t("اسمح بالتثبيت من هذا التطبيق ثم أعد المحاولة", "Allow installs from this app, then try again")) }
                    } catch (e: Exception) { f.delete(); toast(L.t("تعذّر فتح مثبّت أندرويد", "Could not open the Android installer")) }
                }
            }
        }
    }
}
