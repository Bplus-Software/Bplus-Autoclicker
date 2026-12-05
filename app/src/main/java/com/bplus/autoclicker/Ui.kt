package com.bplus.autoclicker

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

object Ui {
    fun dp(c: Context, n: Int) = (n * c.resources.displayMetrics.density).toInt()

    fun bg(color: Int, r: Int, c: Context, stroke: Int = 0): GradientDrawable {
        val g = GradientDrawable(); g.setColor(color); g.cornerRadius = dp(c, r).toFloat()
        if (stroke != 0) g.setStroke(dp(c, 1), stroke); return g
    }

    fun tv(c: Context, s: String, size: Float = 15f, color: Int = Th.text, bold: Boolean = false): TextView {
        val t = TextView(c); t.text = s; t.textSize = size; t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        t.textAlignment = View.TEXT_ALIGNMENT_VIEW_START; return t
    }

    fun btn(c: Context, s: String, primary: Boolean = false, onClick: () -> Unit): Button {
        val b = Button(c); b.text = s; b.isAllCaps = false; b.textSize = 14f
        b.setTextColor(if (primary) 0xFFFFFFFF.toInt() else Th.text)
        b.background = bg(if (primary) Th.accent else Th.panel, 22, c)
        b.minHeight = dp(c, 46); b.minimumHeight = dp(c, 46)
        b.setPadding(dp(c, 12), 0, dp(c, 12), 0)
        b.setOnClickListener { onClick() }; return b
    }

    fun lp(w: Int, h: Int, weight: Float = 0f, m: Int = 0, c: Context): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h, weight); val mm = dp(c, m); p.setMargins(mm, mm, mm, mm); return p
    }

    fun col(c: Context): LinearLayout { val l = LinearLayout(c); l.orientation = LinearLayout.VERTICAL; return l }
    fun row(c: Context): LinearLayout { val l = LinearLayout(c); l.orientation = LinearLayout.HORIZONTAL; l.gravity = Gravity.CENTER_VERTICAL; return l }

    fun card(c: Context): LinearLayout {
        val l = col(c); l.background = bg(Th.panel, 18, c); l.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12))
        l.layoutParams = lp(-1, -2, 0f, 6, c); return l
    }

    fun page(c: Context, title: String, onBack: (() -> Unit)?): LinearLayout {
        val p = col(c); p.setBackgroundColor(Th.bg); p.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), 0)
        val top = row(c)
        if (onBack != null) top.addView(btn(c, L.t("رجوع", "Back")) { onBack() }, lp(-2, -2, 0f, 0, c))
        val t = tv(c, title, 22f, Th.text, true); t.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8))
        top.addView(t, LinearLayout.LayoutParams(0, -2, 1f)); p.addView(top)
        return p
    }

    fun panelRow(c: Context, title: String, value: String, onClick: (() -> Unit)?): View {
        val r = col(c); r.background = bg(Th.panel, 16, c); r.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12))
        r.addView(tv(c, title, 15f)); if (value.isNotEmpty()) r.addView(tv(c, value, 12f, Th.muted))
        if (onClick != null) r.setOnClickListener { onClick() }
        r.layoutParams = lp(-1, -2, 0f, 4, c); return r
    }

    /** Row with a title and a switch on the far side. */
    fun switchRow(c: Context, title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit): View {
        val r = row(c); r.background = bg(Th.panel, 16, c); r.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12))
        val tx = col(c); tx.addView(tv(c, title, 15f)); if (sub.isNotEmpty()) tx.addView(tv(c, sub, 12f, Th.muted))
        r.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        val sw = SwitchView(c, on); sw.setOnClickListener { sw.on = !sw.on; onChange(sw.on) }
        r.addView(sw, LinearLayout.LayoutParams(dp(c, 46), dp(c, 26)))
        r.setOnClickListener { sw.performClick() }
        r.layoutParams = lp(-1, -2, 0f, 4, c); return r
    }

    /** "- value +" stepper row. value text is tappable for typing. */
    fun stepRow(c: Context, title: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit, onTapValue: () -> Unit): View {
        val r = row(c); r.setPadding(0, dp(c, 6), 0, dp(c, 6))
        r.addView(tv(c, title, 15f), LinearLayout.LayoutParams(0, -2, 1f))
        fun sb(s: String, f: () -> Unit) = tv(c, s, 20f, Th.accent, true).apply {
            gravity = Gravity.CENTER; background = bg(Th.bg, 16, c); setOnClickListener { f() }
        }
        r.addView(sb("\u2212", onMinus), LinearLayout.LayoutParams(dp(c, 40), dp(c, 36)))
        r.addView(tv(c, value, 15f, Th.text, true).apply { gravity = Gravity.CENTER; setOnClickListener { onTapValue() } }, LinearLayout.LayoutParams(dp(c, 92), -2))
        r.addView(sb("+", onPlus), LinearLayout.LayoutParams(dp(c, 40), dp(c, 36)))
        return r
    }
}

class SwitchView(c: Context, on: Boolean) : View(c) {
    var on = on; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = if (on) Th.accent else (if (Th.dark) 0xFF3A4263.toInt() else 0xFFC4CBD9.toInt())
        cv.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        p.color = 0xFFFFFFFF.toInt()
        val r = h / 2 - 3f * resources.displayMetrics.density
        cv.drawCircle(if (on) w - h / 2 else h / 2, h / 2, r, p)
    }
}

/** Panel/button icons drawn with paths (no font or image dependency). */
class Ic(c: Context, val kind: Int, var fill: Int, val tint: Int = 0xFFFFFFFF.toInt(), val round: Boolean = true) : View(c) {
    companion object { const val PLAY = 0; const val STOP = 1; const val PLUS = 2; const val MINUS = 3; const val GEAR = 4; const val CLOSE = 5; const val GRIP = 6; const val EYE = 7; const val EYE_OFF = 8 }
    var k = kind; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2; val cy = h / 2
        if (fill != 0) { p.style = Paint.Style.FILL; p.color = fill; if (round) cv.drawCircle(cx, cy, minOf(w, h) / 2, p) else cv.drawRoundRect(0f, 0f, w, h, h / 4, h / 4, p) }
        val s = minOf(w, h) * 0.17f
        p.color = tint; p.style = Paint.Style.FILL; p.strokeWidth = s * 0.55f; p.strokeCap = Paint.Cap.ROUND
        when (k) {
            PLAY -> { val path = Path(); path.moveTo(cx - s * 0.8f, cy - s * 1.2f); path.lineTo(cx + s * 1.3f, cy); path.lineTo(cx - s * 0.8f, cy + s * 1.2f); path.close(); cv.drawPath(path, p) }
            STOP -> cv.drawRoundRect(cx - s, cy - s, cx + s, cy + s, s * 0.25f, s * 0.25f, p)
            PLUS -> { p.style = Paint.Style.STROKE; cv.drawLine(cx - s * 1.1f, cy, cx + s * 1.1f, cy, p); cv.drawLine(cx, cy - s * 1.1f, cx, cy + s * 1.1f, p) }
            MINUS -> { p.style = Paint.Style.STROKE; cv.drawLine(cx - s * 1.1f, cy, cx + s * 1.1f, cy, p) }
            CLOSE -> { p.style = Paint.Style.STROKE; cv.drawLine(cx - s, cy - s, cx + s, cy + s, p); cv.drawLine(cx - s, cy + s, cx + s, cy - s, p) }
            GEAR -> {
                val r = s * 1.0f
                for (i in 0 until 8) { cv.save(); cv.rotate(i * 45f, cx, cy); cv.drawRoundRect(cx - r * 0.22f, cy - r * 1.55f, cx + r * 0.22f, cy - r * 0.8f, r * 0.08f, r * 0.08f, p); cv.restore() }
                cv.drawCircle(cx, cy, r * 1.1f, p); p.color = fill; cv.drawCircle(cx, cy, r * 0.5f, p)
            }
            EYE, EYE_OFF -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.5f
                val a = s * 2.1f; val b = s * 1.25f
                val path = Path(); path.moveTo(cx - a, cy); path.quadTo(cx, cy - b * 2f, cx + a, cy); path.quadTo(cx, cy + b * 2f, cx - a, cy); path.close()
                cv.drawPath(path, p)
                p.style = Paint.Style.FILL; cv.drawCircle(cx, cy, s * 0.6f, p)
                if (k == EYE_OFF) { p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.6f; p.color = 0xFFFF7A7A.toInt(); cv.drawLine(cx - a, cy + b * 1.4f, cx + a, cy - b * 1.4f, p) }
            }
            GRIP -> { for (i in -1..1) for (j in 0..1) cv.drawCircle(cx + (j - 0.5f) * s * 1.1f, cy + i * s * 1.0f, s * 0.22f, p) }
        }
    }
}
