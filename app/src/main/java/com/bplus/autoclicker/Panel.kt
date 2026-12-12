package com.bplus.autoclicker

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.*

class PanelActions(
    val onPlay: () -> Unit, val onAdd: () -> Unit, val onRemove: () -> Unit,
    val onSettings: () -> Unit, val onClose: () -> Unit,
    /** called while the grip is dragged, with the movement since the last event */
    val onDrag: (Float, Float) -> Unit, val onDragEnd: () -> Unit,
    val onEye: () -> Unit = {}
)

/** Floating control panel. style 0 = horizontal bar (A), 1 = side column (B), 2 = B+ bubble (C). */
class PanelUi(val ctx: Context, val style: Int, val actions: PanelActions) {
    val view: View
    private val play: Ic
    private var eye: Ic? = null
    private var quickEye: Ic? = null
    private var bubble: View? = null
    private var menu: LinearLayout? = null
    var running = false; private set

    private fun btn(kind: Int, fill: Int, f: () -> Unit): Ic {
        val s = Ui.dp(ctx, 42)
        val i = Ic(ctx, kind, fill); i.setOnClickListener { f() }
        i.contentDescription = when (kind) {
            Ic.PLAY -> L.t("تشغيل", "Play")
            Ic.PLUS -> L.t("إضافة نقطة", "Add point")
            Ic.MINUS -> L.t("حذف آخر نقطة", "Remove last point")
            Ic.EYE -> L.t("إخفاء النقاط", "Hide points")
            Ic.GEAR -> L.t("فتح التطبيق", "Open app")
            Ic.CLOSE -> L.t("إغلاق اللوحة", "Close panel")
            else -> null
        }
        i.layoutParams = LinearLayout.LayoutParams(s, s).also { it.setMargins(Ui.dp(ctx, 3), Ui.dp(ctx, 3), Ui.dp(ctx, 3), Ui.dp(ctx, 3)) }
        return i
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun grip(): View {
        val g = Ic(ctx, Ic.GRIP, 0, 0xFF8C98AF.toInt())
        g.layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 42), Ui.dp(ctx, 30))
        var lx = 0f; var ly = 0f
        g.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY }
                MotionEvent.ACTION_MOVE -> { actions.onDrag(e.rawX - lx, e.rawY - ly); lx = e.rawX; ly = e.rawY }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> actions.onDragEnd()
            }
            true
        }
        return g
    }

    private fun box(vertical: Boolean): LinearLayout {
        val l = LinearLayout(ctx); l.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER
        l.background = Ui.bg(0xF01A2138.toInt(), 28, ctx, Th.accent)
        val pd = Ui.dp(ctx, 4); l.setPadding(pd, pd, pd, pd); return l
    }

    init {
        val panelBg = 0xFF243055.toInt()
        play = btn(Ic.PLAY, Th.accent) { actions.onPlay() }
        fun addButtons(l: LinearLayout) {
            l.addView(play)
            l.addView(btn(Ic.PLUS, panelBg) { actions.onAdd() })
            l.addView(btn(Ic.MINUS, panelBg) { actions.onRemove() })
            eye = btn(Ic.EYE, panelBg) { actions.onEye() }; l.addView(eye)
            l.addView(btn(Ic.GEAR, panelBg) { actions.onSettings() })
            l.addView(btn(Ic.CLOSE, panelBg) { actions.onClose() })
        }
        when (style) {
            2 -> {
                val root = LinearLayout(ctx); root.orientation = LinearLayout.VERTICAL
                val b = object : View(ctx) {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG); val q = Paint(Paint.ANTI_ALIAS_FLAG)
                    override fun onDraw(cv: Canvas) {
                        val w = width.toFloat(); val h = height.toFloat()
                        p.color = if (running) 0xFFE5484D.toInt() else Th.accent; cv.drawCircle(w / 2, h / 2, w / 2, p)
                        q.color = 0xFFFFFFFF.toInt(); q.textAlign = Paint.Align.CENTER; q.isFakeBoldText = true; q.textSize = w * 0.36f
                        if (running) cv.drawRoundRect(w * 0.35f, h * 0.35f, w * 0.65f, h * 0.65f, 6f, 6f, q)
                        else cv.drawText("B+", w / 2, h / 2 + q.textSize * 0.35f, q)
                    }
                }
                b.isClickable = true; bubble = b
                b.contentDescription = L.t("فتح لوحة B+", "Open B+ panel")
                val m = box(true); menu = m
                m.addView(grip()); addButtons(m); m.visibility = View.GONE
                b.setOnClickListener { if (running) actions.onPlay() else m.visibility = if (m.visibility == View.GONE) View.VISIBLE else View.GONE }
                val top = Ui.row(ctx)
                top.addView(b, LinearLayout.LayoutParams(Ui.dp(ctx, 54), Ui.dp(ctx, 54)))
                quickEye = btn(Ic.EYE, panelBg) { actions.onEye() }.also { it.visibility = View.GONE; top.addView(it) }
                root.addView(top)
                root.addView(m, LinearLayout.LayoutParams(-2, -2).also { it.topMargin = Ui.dp(ctx, 6) })
                view = root
            }
            else -> {
                val l = box(style == 1); l.addView(grip()); addButtons(l); view = l
            }
        }
    }

    fun setMarkersHidden(h: Boolean) {
        listOfNotNull(eye, quickEye).forEach { i ->
            i.k = if (h) Ic.EYE_OFF else Ic.EYE
            i.contentDescription = if (h) L.t("إظهار النقاط", "Show points") else L.t("إخفاء النقاط", "Hide points")
        }
    }

    fun setRunning(r: Boolean) {
        running = r
        play.k = if (r) Ic.STOP else Ic.PLAY
        play.contentDescription = if (r) L.t("إيقاف", "Stop") else L.t("تشغيل", "Play")
        bubble?.contentDescription = if (r) L.t("إيقاف", "Stop") else L.t("فتح لوحة B+", "Open B+ panel")
        quickEye?.visibility = if (r) View.VISIBLE else View.GONE
        play.fill = if (r) 0xFFE5484D.toInt() else Th.accent; play.invalidate()
        if (r) menu?.visibility = View.GONE
        bubble?.invalidate()
    }
}

/** A numbered marker on screen. The marker window is draggable; a tap (no drag) opens the editor. */
class PointView(ctx: Context, var number: Int, var type: Int, var isEnd: Boolean = false) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val size = Ui.dp(ctx, 46)
    var onMoved: ((View) -> Unit)? = null
    var onTap: (() -> Unit)? = null
    var onDragStep: ((Float, Float) -> Unit)? = null

    fun color(): Int = when (type) { PT.LONG -> 0xFF9B6BFF.toInt(); PT.SWIPE -> 0xFFFFB02E.toInt(); PT.WAIT -> 0xFF8C98AF.toInt(); else -> Th.accent }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = minOf(w, h) / 2 - 3f
        val c = color()
        p.style = Paint.Style.FILL; p.color = (c and 0x00FFFFFF) or 0x80000000.toInt(); cv.drawCircle(w / 2, h / 2, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f * resources.displayMetrics.density; p.color = c; cv.drawCircle(w / 2, h / 2, r, p)
        p.style = Paint.Style.FILL; p.color = 0xFFFFFFFF.toInt(); p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
        p.textSize = h * (if (isEnd) 0.30f else 0.38f)
        val label = if (isEnd) "\u2192$number" else if (type == PT.WAIT) "\u23F1$number" else "$number"
        cv.drawText(label, w / 2, h / 2 + p.textSize * 0.35f, p)
    }

    private var lx = 0f; private var ly = 0f; private var dx0 = 0f; private var dy0 = 0f; private var dragged = false
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; dx0 = e.rawX; dy0 = e.rawY; dragged = false }
            MotionEvent.ACTION_MOVE -> {
                if (!dragged && (Math.abs(e.rawX - dx0) > slop || Math.abs(e.rawY - dy0) > slop)) dragged = true
                if (dragged) { onDragStep?.invoke(e.rawX - lx, e.rawY - ly); lx = e.rawX; ly = e.rawY }
            }
            MotionEvent.ACTION_UP -> { if (dragged) onMoved?.invoke(this) else onTap?.invoke() }
            MotionEvent.ACTION_CANCEL -> if (dragged) onMoved?.invoke(this)
        }
        return true
    }

    fun centerOnScreen(): IntArray { val l = IntArray(2); getLocationOnScreen(l); return intArrayOf(l[0] + width / 2, l[1] + height / 2) }
}

/** Full-screen, untouchable layer that draws the line of each swipe. */
class LinesView(ctx: Context) : View(ctx) {
    var lines: List<IntArray> = emptyList()   // x1,y1,x2,y2 in screen px
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB02E.toInt(); strokeWidth = 4f * ctx.resources.displayMetrics.density; style = Paint.Style.STROKE }
    override fun onDraw(cv: Canvas) {
        val l = IntArray(2); getLocationOnScreen(l)
        for (a in lines) cv.drawLine((a[0] - l[0]).toFloat(), (a[1] - l[1]).toFloat(), (a[2] - l[0]).toFloat(), (a[3] - l[1]).toFloat(), p)
    }
}

/** Small card to edit one point: type, delay, hold time, delete. Uses steppers so no keyboard is needed over other apps. */
class EditorUi(val ctx: Context, val pt: Pt, val number: Int, val onChange: () -> Unit, val onDelete: () -> Unit, val onClose: () -> Unit) {
    val view: View
    private lateinit var steppers: LinearLayout

    private val delays = intArrayOf(-1, 0, 50, 100, 200, 300, 500, 750, 1000, 1500, 2000, 3000, 5000, 10000)
    private fun nearest(arr: IntArray, v: Int): Int { var b = 0; for (i in arr.indices) if (Math.abs(arr[i] - v) < Math.abs(arr[b] - v)) b = i; return b }

    init {
        val root = Ui.col(ctx)
        root.background = Ui.bg(0xF51A2138.toInt(), 22, ctx, Th.accent)
        root.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 12), Ui.dp(ctx, 16), Ui.dp(ctx, 12))
        root.layoutDirection = if (L.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        val white = 0xFFEBF0FA.toInt(); val muted = 0xFF8C98AF.toInt()
        val head = Ui.row(ctx)
        head.addView(Ui.tv(ctx, L.t("نقطة $number", "Point $number"), 16f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Ui.tv(ctx, L.t("حذف", "Delete"), 14f, 0xFFFF7A7A.toInt(), true).apply { setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 6), Ui.dp(ctx, 12), Ui.dp(ctx, 6)); setOnClickListener { onDelete() } })
        head.addView(Ui.tv(ctx, L.t("تم", "Done"), 14f, Th.accent, true).apply { setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 6), Ui.dp(ctx, 12), Ui.dp(ctx, 6)); setOnClickListener { onClose() } })
        root.addView(head)
        val chipRow = Ui.row(ctx)
        val names = listOf(L.t("نقرة", "Tap"), L.t("ضغط مطوّل", "Long press"), L.t("سحب", "Swipe"), L.t("انتظار", "Wait"))
        val chips = ArrayList<TextView>()
        fun paint() = chips.forEachIndexed { i, t -> t.background = Ui.bg(if (i == pt.type) Th.accent else 0xFF243055.toInt(), 14, ctx); t.setTextColor(0xFFFFFFFF.toInt()) }
        names.forEachIndexed { i, n ->
            val t = Ui.tv(ctx, n, 13f, white); t.gravity = Gravity.CENTER; t.setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 8))
            t.setOnClickListener { pt.type = i; if (i == PT.SWIPE && pt.x2 == 0 && pt.y2 == 0) { pt.x2 = pt.x; pt.y2 = pt.y + Ui.dp(ctx, 140) }; pt.hold = 0; paint(); rebuildSteppers(); onChange() }
            chips.add(t); chipRow.addView(t, Ui.lp(0, -2, 1f, 3, ctx))
        }
        paint(); root.addView(chipRow)
        steppers = Ui.col(ctx); root.addView(steppers)
        rebuildSteppers()
        view = root
    }

    private fun stepper(title: String, value: () -> String, minus: () -> Unit, plus: () -> Unit) {
        val white = 0xFFEBF0FA.toInt()
        val r = Ui.row(ctx); r.setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4))
        r.addView(Ui.tv(ctx, title, 14f, white), LinearLayout.LayoutParams(0, -2, 1f))
        val v = Ui.tv(ctx, value(), 14f, white, true).apply { gravity = Gravity.CENTER }
        fun sb(s: String, f: () -> Unit) = Ui.tv(ctx, s, 20f, Th.accent, true).apply { gravity = Gravity.CENTER; background = Ui.bg(0xFF243055.toInt(), 16, ctx); setOnClickListener { f(); v.text = value(); onChange() } }
        r.addView(sb("\u2212", minus), LinearLayout.LayoutParams(Ui.dp(ctx, 40), Ui.dp(ctx, 34)))
        r.addView(v, LinearLayout.LayoutParams(Ui.dp(ctx, 96), -2))
        r.addView(sb("+", plus), LinearLayout.LayoutParams(Ui.dp(ctx, 40), Ui.dp(ctx, 34)))
        steppers.addView(r)
    }

    private fun rebuildSteppers() {
        steppers.removeAllViews()
        stepper(L.t("التأخير بعدها", "Delay after"),
            { if (pt.delay < 0) L.t("افتراضي", "Default") else Timing.label(pt.delay) },
            { pt.delay = delays[(nearest(delays, pt.delay) - 1).coerceAtLeast(0)] },
            { pt.delay = delays[(nearest(delays, pt.delay) + 1).coerceAtMost(delays.size - 1)] })
        if (pt.type != PT.WAIT) {
            val step = if (pt.type == PT.SWIPE) 100 else 50
            val title = if (pt.type == PT.SWIPE) L.t("مدة السحب", "Swipe time") else L.t("مدة الضغط", "Press time")
            stepper(title, { Timing.label(pt.holdMs()) },
                { pt.hold = (pt.holdMs() - step).coerceAtLeast(10) }, { pt.hold = (pt.holdMs() + step).coerceAtMost(10000) })
        }
    }
}
