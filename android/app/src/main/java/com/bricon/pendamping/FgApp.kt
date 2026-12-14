package com.bricon.pendamping

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

/**
 * Tahu aplikasi apa yang sedang di layar lewat "Akses penggunaan" (bukan aksesibilitas),
 * supaya tab hanya muncul di WhatsApp. Tidak membaca isi layar apa pun.
 */
object FgApp {
    @Volatile var pkg = ""
    private var last = 0L
    private val skip = setOf("com.android.systemui", "android")

    fun granted(ctx: Context): Boolean = try {
        val ao = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val m = if (Build.VERSION.SDK_INT >= 29) ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        m == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    /** Perbarui aplikasi di depan. Mengembalikan true kalau berubah. */
    fun poll(ctx: Context): Boolean {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return false
        val now = System.currentTimeMillis()
        val from = if (last == 0L) now - 60 * 60_000L else last - 2000
        last = now
        val ev = try { usm.queryEvents(from, now) } catch (e: Exception) { return false }
        val e = UsageEvents.Event()
        var top = ""
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                val p = e.packageName ?: continue
                if (p in skip || p.contains("inputmethod") || p.contains("keyboard")) continue
                top = p
            }
        }
        if (top.isEmpty() || top == ctx.packageName || top == pkg) return false
        pkg = top
        return true
    }

    val inWa get() = pkg in WaWatch.WA
}
