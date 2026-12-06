package com.bplus.autoclicker

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Random

object L {
    var mode = 0 // 0 device, 1 arabic, 2 english
    var ar = true
    fun resolve(ctx: Context) {
        ar = when (mode) { 1 -> true; 2 -> false; else -> ctx.resources.configuration.locales[0].language == "ar" }
    }
    fun t(a: String, e: String) = if (ar) a else e
}

object Th {
    var mode = 0 // 0 device, 1 light, 2 dark
    var dark = true
    var bg = 0; var panel = 0; var text = 0; var muted = 0; var bar = 0
    val accent = 0xFF3F8CFF.toInt()
    fun resolve(ctx: Context) {
        dark = when (mode) { 1 -> false; 2 -> true; else -> (ctx.resources.configuration.uiMode and 0x30) == 0x20 }
        if (dark) { bg = 0xFF0F1424.toInt(); panel = 0xFF1A2138.toInt(); text = 0xFFEBF0FA.toInt(); muted = 0xFF8C98AF.toInt(); bar = 0xFF141A2E.toInt() }
        else { bg = 0xFFF2F4F8.toInt(); panel = 0xFFFFFFFF.toInt(); text = 0xFF1B2333.toInt(); muted = 0xFF667085.toInt(); bar = 0xFFFFFFFF.toInt() }
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("bplus_autoclicker", 0)
    var lang: Int get() = sp.getInt("lang", 0); set(v) { sp.edit().putInt("lang", v).apply() }
    var theme: Int get() = sp.getInt("theme", 0); set(v) { sp.edit().putInt("theme", v).apply() }
    /** 0 = bar (A), 1 = side column (B, default), 2 = B+ bubble (C) */
    var panel: Int get() = sp.getInt("panel", 1); set(v) { sp.edit().putInt("panel", v).apply() }
    var vibrate: Boolean get() = sp.getBoolean("vibrate", false); set(v) { sp.edit().putBoolean("vibrate", v).apply() }
    var stopScreenOff: Boolean get() = sp.getBoolean("stopScreenOff", true); set(v) { sp.edit().putBoolean("stopScreenOff", v).apply() }
    var hidePoints: Boolean get() = sp.getBoolean("hidePoints", false); set(v) { sp.edit().putBoolean("hidePoints", v).apply() }
    var stopApps: Set<String> get() = sp.getStringSet("stopApps", emptySet()) ?: emptySet(); set(v) { sp.edit().putStringSet("stopApps", v).apply() }
    var autoUpdate: Boolean get() = sp.getBoolean("autoUpdate", true); set(v) { sp.edit().putBoolean("autoUpdate", v).apply() }
    var prerelease: Boolean get() = sp.getBoolean("prerelease", true); set(v) { sp.edit().putBoolean("prerelease", v).apply() }
    var lastCheck: Long get() = sp.getLong("lastCheck", 0); set(v) { sp.edit().putLong("lastCheck", v).apply() }
    /** 0 = single tap (one point), 1 = multi point */
    var mode: Int get() = sp.getInt("mode", 0); set(v) { sp.edit().putInt("mode", v).apply() }
    var panelX: Int get() = sp.getInt("panelX", -1); set(v) { sp.edit().putInt("panelX", v).apply() }
    var panelY: Int get() = sp.getInt("panelY", -1); set(v) { sp.edit().putInt("panelY", v).apply() }
    var disclosed: Boolean get() = sp.getBoolean("disclosed", false); set(v) { sp.edit().putBoolean("disclosed", v).apply() }
}

object PT { const val TAP = 0; const val LONG = 1; const val SWIPE = 2; const val WAIT = 3 }

/** One step of a script. x,y are screen pixels (center of the marker). delay = -1 uses the script interval. hold = 0 uses the type default. */
class Pt(var type: Int, var x: Int, var y: Int, var x2: Int = 0, var y2: Int = 0, var delay: Int = -1, var hold: Int = 0) {
    fun holdMs(): Int = if (hold > 0) hold else when (type) { PT.LONG -> 600; PT.SWIPE -> 300; else -> 50 }
    fun copy() = Pt(type, x, y, x2, y2, delay, hold)
    fun toJson() = JSONObject().put("t", type).put("x", x).put("y", y).put("x2", x2).put("y2", y2).put("d", delay).put("h", hold)
    companion object {
        fun from(o: JSONObject) = Pt(o.optInt("t", 0).coerceIn(0, 3), o.optInt("x"), o.optInt("y"), o.optInt("x2"), o.optInt("y2"), o.optInt("d", -1), o.optInt("h", 0).coerceAtLeast(0))
    }
}

class Script(
    var id: String, var name: String, var pts: MutableList<Pt> = mutableListOf(),
    var interval: Int = 500, var jitter: Boolean = false, var repeat: Int = 0, var stopMin: Int = 0, var schedule: Long = 0
) {
    fun copy(newId: String = id, newName: String = name) =
        Script(newId, newName, pts.map { it.copy() }.toMutableList(), interval, jitter, repeat, stopMin, schedule)

    fun toJson(): JSONObject {
        val a = JSONArray(); pts.forEach { a.put(it.toJson()) }
        return JSONObject().put("id", id).put("name", name).put("interval", interval).put("jitter", jitter)
            .put("repeat", repeat).put("stopMin", stopMin).put("schedule", schedule).put("pts", a)
    }

    companion object {
        fun from(o: JSONObject): Script {
            val a = o.optJSONArray("pts") ?: JSONArray(); val pts = mutableListOf<Pt>()
            for (i in 0 until minOf(a.length(), 200)) pts.add(Pt.from(a.getJSONObject(i)))
            return Script(o.optString("id", "s" + System.nanoTime()), o.optString("name", "Script").take(60),
                pts, o.optInt("interval", 500).coerceIn(1, 3_600_000), o.optBoolean("jitter"),
                o.optInt("repeat", 0).coerceAtLeast(0), o.optInt("stopMin", 0).coerceAtLeast(0), o.optLong("schedule", 0))
        }
    }
}

object Timing {
    /** Delay in ms with optional +-20% random spread; never below 1 ms. */
    fun delay(base: Int, jitter: Boolean, rnd: Random = Random()): Long {
        if (!jitter) return base.coerceAtLeast(1).toLong()
        val f = 0.8 + rnd.nextDouble() * 0.4
        return (base * f).toLong().coerceAtLeast(1)
    }
    fun label(ms: Int): String = when {
        ms < 1000 -> "$ms ms"
        ms % 1000 == 0 -> "${ms / 1000} " + L.t("ث", "s")
        else -> String.format(java.util.Locale.US, "%.1f ", ms / 1000.0) + L.t("ث", "s")
    }
}

data class HistItem(val time: Long, val name: String, val clicks: Int, val secs: Int, val why: String)

class Store(ctx: Context) {
    private val app = ctx.applicationContext
    private val dir = File(app.filesDir, "data").apply { mkdirs() }
    private val scriptsF = File(dir, "scripts.json")
    private val draftF = File(dir, "draft.json")
    private val histF = File(dir, "history.json")

    /** Writes via a temp file + rename, so a kill mid-write never leaves a half-written file. */
    private fun writeAtomic(f: File, text: String) {
        try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        } catch (e: Exception) { }
    }

    /** A file that exists but cannot be parsed is kept as a .bak copy and the user is told, instead of silently showing nothing. */
    private fun corrupted(f: File, label: String) {
        try { f.copyTo(File(f.parentFile, f.name + ".bak"), overwrite = true); f.delete() } catch (e: Exception) { }
        Handler(Looper.getMainLooper()).post {
            try { Toast.makeText(app, L.t("تعذّرت قراءة $label المحفوظة، وحُفظت نسخة احتياطية منها", "Could not read the saved $label; a backup copy was kept"), Toast.LENGTH_LONG).show() } catch (e: Exception) { }
        }
    }

    @Synchronized fun draft(): Script {
        if (draftF.exists()) {
            try { return Script.from(JSONObject(draftF.readText())).also { it.id = "draft" } }
            catch (e: Exception) { corrupted(draftF, L.t("المسودة", "draft")) }
        }
        return Script("draft", "")
    }
    @Synchronized fun saveDraft(s: Script) { s.id = "draft"; writeAtomic(draftF, s.toJson().toString()) }

    @Synchronized fun list(): MutableList<Script> {
        if (scriptsF.exists()) {
            try {
                val a = JSONArray(scriptsF.readText()); val out = mutableListOf<Script>()
                for (i in 0 until a.length()) out.add(Script.from(a.getJSONObject(i)))
                return out
            } catch (e: Exception) { corrupted(scriptsF, L.t("السكربتات", "scripts")) }
        }
        return mutableListOf()
    }
    @Synchronized private fun write(l: List<Script>) { val a = JSONArray(); l.forEach { a.put(it.toJson()) }; writeAtomic(scriptsF, a.toString()) }
    @Synchronized fun put(s: Script) { val l = list(); val i = l.indexOfFirst { it.id == s.id }; if (i >= 0) l[i] = s else l.add(0, s); write(l) }
    @Synchronized fun delete(id: String) { write(list().filter { it.id != id }) }
    fun get(id: String): Script? = list().firstOrNull { it.id == id }
    fun newId() = "s" + System.currentTimeMillis().toString(36) + Random().nextInt(1000)

    fun export(s: Script): String = s.toJson().put("app", "bplus-autoclicker").toString()
    fun import(text: String): Script? = try {
        val o = JSONObject(text.trim()); if (o.optString("app") != "bplus-autoclicker") null
        else Script.from(o).also { it.id = newId(); it.schedule = 0 }
    } catch (e: Exception) { null }

    @Synchronized fun history(): List<HistItem> {
        if (histF.exists()) {
            try {
                val a = JSONArray(histF.readText()); val out = mutableListOf<HistItem>()
                for (i in 0 until a.length()) { val o = a.getJSONObject(i); out.add(HistItem(o.getLong("t"), o.getString("n"), o.getInt("c"), o.getInt("s"), o.optString("w"))) }
                return out
            } catch (e: Exception) { corrupted(histF, L.t("السجل", "history")) }
        }
        return emptyList()
    }
    @Synchronized fun addHistory(h: HistItem) {
        val l = (listOf(h) + history()).take(30); val a = JSONArray()
        l.forEach { a.put(JSONObject().put("t", it.time).put("n", it.name).put("c", it.clicks).put("s", it.secs).put("w", it.why)) }
        writeAtomic(histF, a.toString())
    }
    @Synchronized fun clearHistory() { histF.delete() }
}
