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
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    fun newer(a: String, b: String): Boolean {
        val x = a.trimStart('v').split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.trimStart('v').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }

    private fun parse(r: JSONObject): Release? {
        if (r.optBoolean("draft")) return null
        val v = r.optString("tag_name").removePrefix("v")
        if (!v.matches(Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))) return null
        val assets = r.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.singleOrNull { it.optString("name").endsWith(".apk") } ?: return null
        val uri = Uri.parse(apk.optString("browser_download_url"))
        if (uri.scheme != "https" || uri.host != "github.com" || !uri.path.orEmpty().startsWith("/Bplus-Software/Bplus-Autoclicker/releases/download/")) return null
        val body = r.optString("body", "")
        val m = Regex("SHA-?256[^0-9a-fA-F]{0,10}([0-9a-fA-F]{64})", RegexOption.IGNORE_CASE).find(body)
        return Release(v, apk.getString("browser_download_url"), apk.optLong("size"), m?.groupValues?.get(1)?.lowercase() ?: "", body.take(300), r.optBoolean("prerelease"))
    }

    /** Propagate API failures instead of calling a failed check "up to date". */
    fun latest(includePre: Boolean = true): Release? = select(JSONArray(get(API)), includePre)

    internal fun select(items: JSONArray, includePre: Boolean): Release? {
        var best: Release? = null
        for (i in 0 until items.length()) {
            val rel = items.optJSONObject(i)?.let { parse(it) } ?: continue
            if ((includePre || !rel.pre) && (best == null || newer(rel.version, best.version))) best = rel
        }
        return best
    }

    /** file = the verified APK; null with hashBad = the download did not match the checksum, null with hashBad false = network/IO failure. */
    class Dl(val file: File?, val hashBad: Boolean)

    fun download(ctx: Context, r: Release, progress: (Int) -> Unit): Dl {
        var file: File? = null
        var keep = false
        var conn: HttpURLConnection? = null
        return try {
            val dir = File(ctx.cacheDir, "update"); dir.mkdirs()
            dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400_000L }?.forEach { it.delete() }
            val f = File.createTempFile("bplus-update-", ".apk", dir); file = f
            val c = URL(r.apkUrl).openConnection() as HttpURLConnection; conn = c
            c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", "BPlusAutoClicker")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else r.size
            val md = MessageDigest.getInstance("SHA-256")
            c.inputStream.use { i -> f.outputStream().use { o ->
                val b = ByteArray(65536); var n = 0L; var last = -1
                while (true) {
                    val k = i.read(b); if (k == -1) break
                    n += k
                    if (n > 100L * 1024 * 1024) throw java.io.IOException("Update exceeds size limit")
                    o.write(b, 0, k); md.update(b, 0, k)
                    if (total > 0) {
                        val pct = (n * 100 / total).coerceIn(0, 100).toInt()
                        if (pct != last) { last = pct; progress(pct) }
                    }
                }
            } }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (r.sha256.isEmpty() || hex != r.sha256) Dl(null, true) else { keep = true; Dl(f, false) }
        } catch (e: Exception) { Dl(null, false) }
        finally { conn?.disconnect(); if (!keep) file?.delete() }
    }

    private fun signingFlags() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
    private fun certs(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") info.signatures
        return sigs?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }?.toSet() ?: emptySet()
    }
    private fun versionCode(info: android.content.pm.PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()

    internal fun isUpgrade(packageName: String, currentCode: Long, candidatePackage: String?, candidateCode: Long, version: String?, expected: String): Boolean =
        candidatePackage == packageName && candidateCode > currentCode && version == expected

    fun validUpgrade(ctx: Context, apk: File, r: Release): Boolean = try {
        val pm = ctx.packageManager
        val installed = pm.getPackageInfo(ctx.packageName, signingFlags())
        val update = pm.getPackageArchiveInfo(apk.absolutePath, signingFlags())
        update != null && isUpgrade(ctx.packageName, versionCode(installed), update.packageName, versionCode(update), update.versionName, r.version) &&
            certs(update).let { it.isNotEmpty() && it == certs(installed) }
    } catch (e: Exception) { false }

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
