package com.bplus.autoclicker

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Release(val version: String, val apkUrl: String, val size: Long, val sha256: String, val notes: String, val pre: Boolean = false)

object Updater {
    private const val API = "https://api.github.com/repos/Bplus-Software/Bplus-Autoclicker/releases?per_page=10"

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/vnd.github+json"); c.setRequestProperty("User-Agent", "BPlusAutoClicker")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    fun newer(a: String, b: String): Boolean {
        val x = a.trimStart('v').split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.trimStart('v').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }

    private fun parse(r: JSONObject): Release? {
        if (r.optBoolean("draft")) return null
        val v = r.getString("tag_name").trimStart('v')
        val assets = r.getJSONArray("assets"); var apk: JSONObject? = null
        for (k in 0 until assets.length()) { val s = assets.getJSONObject(k); if (s.getString("name").endsWith(".apk")) apk = s }
        if (apk == null) return null
        val body = r.optString("body", "")
        val m = Regex("SHA-?256[^0-9a-fA-F]{0,10}([0-9a-fA-F]{64})", RegexOption.IGNORE_CASE).find(body)
        return Release(v, apk.getString("browser_download_url"), apk.optLong("size"), m?.groupValues?.get(1)?.lowercase() ?: "", body.take(300), r.optBoolean("prerelease"))
    }

    /** Returns the newest release (including pre-releases) that has an APK and a SHA-256, or null.
     *  GitHub's release list can lag behind a new release (a 1.0.10 was missing for over 30 minutes), so the
     *  list is not trusted alone: the next few version tags are also looked up directly. */
    fun latest(cur: String = "", includePre: Boolean = true): Release? {
        var best: Release? = null
        fun offer(rel: Release?) { if (rel != null && (includePre || !rel.pre) && (best == null || newer(rel.version, best!!.version))) best = rel }
        try { val a = JSONArray(get(API)); for (i in 0 until a.length()) offer(parse(a.getJSONObject(i))) } catch (e: Exception) { }
        val base = (best?.version ?: cur).ifEmpty { cur }
        val parts = base.split('.').map { it.toIntOrNull() ?: 0 }
        if (parts.size >= 3) {
            val tags = ArrayList<String>()
            for (n in 1..6) tags.add("${parts[0]}.${parts[1]}.${parts[2] + n}")
            tags.add("${parts[0]}.${parts[1] + 1}.0"); tags.add("${parts[0] + 1}.0.0")
            for (t in tags) try {
                val r = JSONObject(get("https://api.github.com/repos/Bplus-Software/Bplus-Autoclicker/releases/tags/v$t"))
                offer(parse(r))
            } catch (e: Exception) { }
        }
        return best
    }

    /** file = the verified APK; null with hashBad = the download did not match the checksum, null with hashBad false = network/IO failure. */
    class Dl(val file: File?, val hashBad: Boolean)

    fun download(ctx: Context, r: Release, progress: (Int) -> Unit): Dl {
        return try {
            val dir = File(ctx.cacheDir, "update"); dir.mkdirs(); dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "BPlus-AutoClicker-${r.version}.apk")
            val c = URL(r.apkUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", "BPlusAutoClicker")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else r.size
            val md = MessageDigest.getInstance("SHA-256")
            c.inputStream.use { i -> f.outputStream().use { o ->
                val b = ByteArray(65536); var n = 0L; var k: Int
                while (i.read(b).also { k = it } > 0) { o.write(b, 0, k); md.update(b, 0, k); n += k; if (total > 0) progress((n * 100 / total).toInt()) }
            } }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (r.sha256.isEmpty() || hex != r.sha256) { f.delete(); Dl(null, true) } else Dl(f, false)
        } catch (e: Exception) { Dl(null, false) }
    }

    private fun certs(ctx: Context, path: String?): Set<String> {
        val pm = ctx.packageManager
        val info = if (path == null) {
            if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            else @Suppress("DEPRECATION") pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
        } else {
            if (Build.VERSION.SDK_INT >= 28) pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
            else @Suppress("DEPRECATION") pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
        } ?: return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") info.signatures
        return sigs?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }?.toSet() ?: emptySet()
    }

    fun sameSigner(ctx: Context, apk: File): Boolean { val a = certs(ctx, apk.absolutePath); return a.isNotEmpty() && a == certs(ctx, null) }

    /** Returns false when the user must first allow installs from this app (settings screen is opened). */
    fun install(ctx: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "com.bplus.autoclicker.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
