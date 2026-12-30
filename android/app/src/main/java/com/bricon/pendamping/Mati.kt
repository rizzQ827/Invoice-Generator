package com.bricon.pendamping

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/** Catatan kenapa aplikasi tertutup sendiri, supaya penyebabnya bisa dicari. Isinya hanya alasan teknis, tidak ada data pelanggan. */
object Mati {
    private var sudah = false
    fun pasang(c: Context) {
        if (sudah) return
        sudah = true
        val ctx = c.applicationContext; val lama = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // pesan galatnya tidak dicatat, hanya jenis dan letaknya di kode
            try {
                val akar = generateSequence(e) { it.cause }.take(5).last()
                Web.prefs(ctx).edit().putString("galat", JSONObject().put("t", System.currentTimeMillis()).put("e", e.javaClass.name + " / " + akar.javaClass.name)
                    .put("di", akar.stackTrace.take(8).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }).toString()).commit()
            } catch (_: Throwable) {}
            lama?.uncaughtException(t, e)
        }
    }

    fun baca(c: Context): String = try {
        val a = JSONArray()
        if (Build.VERSION.SDK_INT >= 30) (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getHistoricalProcessExitReasons(c.packageName, 0, 12).forEach {
            a.put(JSONObject().put("t", it.timestamp).put("r", it.reason).put("s", it.status).put("d", (it.description ?: "").take(120)).put("p", it.processName.substringAfter(c.packageName)).put("mb", it.rss / 1024).put("i", it.importance))
        }
        JSONObject().put("apk", Updater.versionCode(c)).put("mati", a).put("galat", Web.prefs(c).getString("galat", "") ?: "").toString()
    } catch (_: Exception) { "" }
}
