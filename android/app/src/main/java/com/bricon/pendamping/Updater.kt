package com.bricon.pendamping

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Update apk dari dalam aplikasi (tab Profile). Alamat unduhan ditetapkan di sini, bukan dikirim
 * dari halaman web, dan Android sendiri menolak apk yang tanda tangannya berbeda dari yang terpasang.
 */
object Updater {
    private const val APK = "https://github.com/rizzQ827/Invoice-Generator/releases/download/apk-latest/InvoiceMaker.apk"
    const val ACT = "com.bricon.pendamping.UPDATE_STATUS"

    @Volatile private var st = ""
    @Volatile private var pct = 0
    @Volatile private var err = ""
    @Volatile private var busy = false

    fun versionCode(ctx: Context): Int = try {
        @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    } catch (e: Exception) { 0 }

    fun allowed(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun state(): String = JSONObject().put("s", st).put("p", pct).put("e", err).toString()

    fun fail(msg: String) { err = msg; st = "gagal" }
    fun waiting() { st = "pasang" }

    fun askPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
        if (!MainActivity.buka(Intent(i))) try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    @Synchronized fun start(c: Context) {
        if (busy) return
        busy = true; st = "unduh"; pct = 0; err = ""
        val ctx = c.applicationContext
        Thread {
            val f = File(ctx.cacheDir, "update.apk")
            try {
                download(f)
                @Suppress("DEPRECATION")
                val info = ctx.packageManager.getPackageArchiveInfo(f.path, 0)
                @Suppress("DEPRECATION")
                when {
                    info == null || info.packageName != ctx.packageName -> fail("File update rusak. Coba lagi.")
                    info.versionCode <= versionCode(ctx) -> fail("Aplikasi sudah versi terbaru.")
                    else -> { install(ctx, f); if (st == "unduh") st = "pasang" }
                }
            } catch (e: Exception) {
                fail("Unduhan gagal. Cek internet, lalu coba lagi.")
            } finally { f.delete(); busy = false }
        }.start()
    }

    private fun download(f: File) {
        val c = URL(APK).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 30000; c.useCaches = false
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP " + c.responseCode)
            val total = c.contentLength.toLong()
            var n = 0L
            c.inputStream.use { inp -> f.outputStream().use { out ->
                val b = ByteArray(64 * 1024)
                while (true) { val r = inp.read(b); if (r < 0) break; out.write(b, 0, r); n += r; if (total > 0) pct = (n * 100 / total).toInt() }
            } }
            if (total > 0 && n != total) throw java.io.IOException("terpotong")
        } finally { c.disconnect() }
    }

    private fun install(ctx: Context, f: File) {
        val pi = ctx.packageManager.packageInstaller
        for (s in pi.mySessions) try { pi.abandonSession(s.sessionId) } catch (_: Exception) {}
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(ctx.packageName)
        p.setSize(f.length())
        // Android 12 ke atas: aplikasi yang memperbarui dirinya sendiri boleh tanpa jendela konfirmasi. Kalau ditolak, jendelanya tetap muncul.
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        Web.prefs(ctx).edit().putLong("baru_dari_app", if (MainActivity.depan()) System.currentTimeMillis() else 0L).commit()
        val id = pi.createSession(p)
        pi.openSession(id).use { s ->
            s.openWrite("InvoiceMaker.apk", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val i = Intent(ctx, UpdateReceiver::class.java).setAction(ACT)
            val fl = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, id, i, fl).intentSender)
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Updater.ACT) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (ask == null) { Updater.fail("Jendela pemasangan tidak bisa dibuka."); return }
                Updater.waiting()
                if (MainActivity.buka(Intent(ask))) return
                try { ctx.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Updater.fail("Jendela pemasangan tidak bisa dibuka.") }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.fail("Update dibatalkan.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> Updater.fail("Penyimpanan HP penuh. Kosongkan sedikit, lalu coba lagi.")
            else -> Updater.fail("Android menolak pemasangan. Coba lagi.")
        }
    }
}
