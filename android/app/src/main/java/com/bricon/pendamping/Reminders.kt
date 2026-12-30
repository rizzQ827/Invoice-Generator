package com.bricon.pendamping

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray

/** Pengingat dari tab WA: tetap berbunyi walau aplikasi ditutup. */
object Reminders {
    private const val PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun sync(ctx: Context, json: String) {
        val p = Web.prefs(ctx)
        val old = p.getStringSet("rem_ids", emptySet()) ?: emptySet()
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (id in old) am.cancel(pi(ctx, id, ""))
        val ids = HashSet<String>()
        try {
            val a = JSONArray(json)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                val id = o.getString("id"); val at = o.getLong("at"); val text = o.optString("text", "Pengingat")
                if (at <= System.currentTimeMillis()) continue
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx, id, text))
                ids.add(id)
            }
        } catch (_: Exception) {}
        p.edit().putStringSet("rem_ids", ids).putString("rem_json", json).apply()
    }

    fun reschedule(ctx: Context) { sync(ctx, Web.prefs(ctx).getString("rem_json", "[]") ?: "[]") }

    private fun pi(ctx: Context, id: String, text: String): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java).putExtra("id", id).putExtra("text", text)
        return PendingIntent.getBroadcast(ctx, id.hashCode(), i, PI_FLAGS)
    }

    fun channel(ctx: Context, id: String, name: String, imp: Int) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(id, name, imp))
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.channel(ctx, "pengingat", "Pengingat", NotificationManager.IMPORTANCE_HIGH)
        val open = Intent(ctx, MainActivity::class.java).putExtra("tab", "wa").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, 2, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, "pengingat") else android.app.Notification.Builder(ctx)
        val text = intent.getStringExtra("text") ?: "Pengingat"
        val n = b.setSmallIcon(R.drawable.ic_stat).setContentTitle("Pengingat").setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build()
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify((intent.getStringExtra("id") ?: text).hashCode(), n)
        } catch (_: SecurityException) {}
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Reminders.reschedule(ctx)
        if (Web.prefs(ctx).getBoolean("overlay", false) && android.provider.Settings.canDrawOverlays(ctx)) {
            try { OverlayService.start(ctx) } catch (_: Exception) {}
        }
        // pembaruan yang dimulai dari dalam aplikasi: aplikasinya dibuka lagi, supaya tidak berakhir di layar utama HP
        val t = Web.prefs(ctx).getLong("baru_dari_app", 0L)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && t > 0) {
            Web.prefs(ctx).edit().remove("baru_dari_app").apply()
            if (System.currentTimeMillis() - t < 10 * 60_000L && android.provider.Settings.canDrawOverlays(ctx))
                try { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }
}
