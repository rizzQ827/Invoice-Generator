package com.bricon.pendamping

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

/**
 * Tahu aplikasi apa yang sedang di layar lewat "Akses penggunaan" (bukan aksesibilitas),
 * supaya tab hanya muncul di room chat WhatsApp. Tidak membaca isi layar apa pun.
 */
object FgApp {
    @Volatile var pkg = ""
    /** Layar WhatsApp yang terbuka adalah percakapan. Dari sini grup dan chat pribadi tidak bisa dibedakan. */
    @Volatile var ruang = false
    /** Kapan room chat terakhir kali dibuka. */
    @Volatile var masukAt = 0L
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
        var top = ""; var kelas = ""; var at = 0L
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                val p = e.packageName ?: continue
                if (p in skip || p.contains("inputmethod") || p.contains("keyboard")) continue
                val k = e.className ?: ""
                if (p == ctx.packageName && (k.endsWith("IzinActivity") || k.endsWith("PilihActivity"))) continue
                top = p; kelas = k; at = e.timeStamp
            }
        }
        if (top.isEmpty()) return false
        val r = top in WaWatch.WA && (kelas.endsWith(".Conversation") || kelas.endsWith("ConversationActivity"))
        if (r) masukAt = maxOf(masukAt, at)
        if (top == pkg && r == ruang) return false
        pkg = top; ruang = r
        return true
    }

    val inWa get() = pkg in WaWatch.WA
}
