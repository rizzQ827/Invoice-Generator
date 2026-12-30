package com.bricon.pendamping

import android.app.Notification
import android.app.Person
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

/**
 * Deteksi chat TANPA aksesibilitas: membaca notifikasi WhatsApp / WA Bisnis yang masuk.
 * Yang dipakai: nama/nomor pengirim + beberapa pesan terakhir (untuk mengisi nama, kecamatan,
 * produk, dll. secara otomatis). Disimpan hanya di HP ini (30 chat terakhir, 8 pesan per chat),
 * tidak dikirim ke mana pun. Grup diabaikan.
 */
class WaNotif : NotificationListenerService() {
    companion object {
        @Volatile var on = false
        private const val KEY = "notif_chats"
        private const val MAX_CHATS = 30
        private const val MAX_MSG = 8
        private var cache: JSONArray? = null

        @Synchronized fun all(ctx: Context): JSONArray {
            cache?.let { return it }
            val a = try { JSONArray(Web.prefs(ctx).getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
            cache = a; return a
        }

        @Synchronized fun json(ctx: Context): String = all(ctx).toString()

        @Synchronized fun clear(ctx: Context) { cache = JSONArray(); Web.prefs(ctx).edit().remove(KEY).apply() }

        /** Chat paling baru (dalam batas menit) — dipakai untuk menebak lawan chat saat tab dibuka. */
        @Synchronized fun latest(ctx: Context, maxMin: Int): JSONObject? {
            val a = all(ctx); if (a.length() == 0) return null
            val o = a.optJSONObject(0) ?: return null
            return if (System.currentTimeMillis() - o.optLong("at") <= maxMin * 60_000L) o else null
        }

        /** Nomor yang pernah tercatat untuk judul chat ini. */
        @Synchronized fun phoneOf(ctx: Context, title: String): String {
            val a = all(ctx)
            for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; if (o.optString("title") == title && o.optString("phone").isNotEmpty()) return o.optString("phone") }
            return ""
        }

        @Synchronized fun adaJudul(ctx: Context, title: String): Boolean { val a = all(ctx); return (0 until a.length()).any { a.optJSONObject(it)?.optString("title") == title } }

        @Synchronized fun put(ctx: Context, key: String, title: String, phone: String, msgs: List<Pair<String, Long>>) {
            val a = all(ctx)
            var cur: JSONObject? = null
            val rest = JSONArray()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val p0 = o.optString("phone")
                // chat yang dulu tercatat dengan nama saja digabung begitu nomornya diketahui
                val sama = o.optString("k") == key || (phone.isNotEmpty() && p0 == phone) || (o.optString("title") == title && (p0.isEmpty() || phone.isEmpty()))
                if (cur == null && sama) cur = o else rest.put(o)
            }
            val c = cur ?: JSONObject()
            c.put("k", if (phone.isEmpty() && c.optString("phone").isNotEmpty()) c.optString("phone") else key); c.put("title", title)
            if (phone.isNotEmpty()) c.put("phone", phone)
            val old = c.optJSONArray("msgs") ?: JSONArray()
            val seen = HashSet<String>()
            val merged = ArrayList<JSONObject>()
            for (i in 0 until old.length()) old.optJSONObject(i)?.let { if (seen.add(it.optString("x") + it.optLong("at"))) merged.add(it) }
            for ((x, at) in msgs) {
                val id = x + at
                if (x.isBlank() || !seen.add(id)) continue
                merged.add(JSONObject().put("x", x.take(600)).put("at", at))
            }
            merged.sortBy { it.optLong("at") }
            val keep = JSONArray(); merged.takeLast(MAX_MSG).forEach { keep.put(it) }
            c.put("msgs", keep)
            c.put("at", merged.lastOrNull()?.optLong("at") ?: System.currentTimeMillis())
            val out = JSONArray().put(c)
            for (i in 0 until minOf(rest.length(), MAX_CHATS - 1)) out.put(rest.get(i))
            cache = out
            Web.prefs(ctx).edit().putString(KEY, out.toString()).apply()
        }
    }

    private val hitungRe = Regex("\\s*\\(\\d+\\s+(pesan|messages?)( baru)?\\)\\s*$", RegexOption.IGNORE_CASE)

    override fun onListenerConnected() { on = true }
    override fun onListenerDisconnected() { on = false }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try { read(sbn) } catch (_: Exception) {}
    }

    /** Alamat pengirim yang ikut di notifikasi (tel: atau id WhatsApp), kalau ada. */
    @Suppress("DEPRECATION")
    private fun orang(ex: Bundle): String {
        if (Build.VERSION.SDK_INT < 28) return ""
        val out = StringBuilder()
        fun tambah(p: Person?) { if (p != null) out.append(' ').append(p.uri ?: "").append(' ').append(p.key ?: "") }
        try { ex.getParcelableArrayList<Person>(Notification.EXTRA_PEOPLE_LIST)?.forEach { tambah(it) } } catch (_: Exception) {}
        try { ex.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { tambah((it as? Bundle)?.getParcelable("sender_person")) } } catch (_: Exception) {}
        return out.toString()
    }

    private fun read(sbn: StatusBarNotification) {
        if (sbn.packageName !in WaWatch.WA) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val jTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.let { Ruang.bersih(it).replace(hitungRe, "").trim() } ?: ""
        val grup = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        if (grup && jTitle.isNotEmpty()) Ruang.catat(this, jTitle)
        if (grup || jTitle.isNotEmpty()) return
        val ids = listOfNotNull(if (Build.VERSION.SDK_INT >= 26) n.shortcutId else null, sbn.tag, sbn.key).joinToString(" ")
        if (ids.contains("@g.us") || ids.contains("@broadcast") || ids.contains("@newsletter")) return
        var title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: return
        title = Ruang.bersih(title).replace(hitungRe, "").trim()
        if (title.isEmpty() || title.equals("WhatsApp", true) || title.equals("WhatsApp Business", true)) return
        if (title.contains(" @ ")) return
        val jid = Regex("(\\d{9,15})@s\\.whatsapp\\.net")
        val semua = ids + " " + orang(ex)
        var phone = jid.find(semua)?.groupValues?.get(1)
            ?: title.replace(Regex("[^\\d]"), "").takeIf { it.length in 9..15 && title.trim().startsWith("+") }
            ?: Regex("tel:\\+?(\\d{9,15})").find(semua)?.groupValues?.get(1) ?: ""
        if (phone.isEmpty()) phone = Kontak.nomor(this, title).singleOrNull() ?: ""
        else Kontak.catat(this, title, phone)
        val msgs = ArrayList<Pair<String, Long>>()
        val arr = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (arr != null) {
            for (p in arr) {
                val b = p as? Bundle ?: continue
                val x = b.getCharSequence("text")?.toString() ?: continue
                // pesan milik kita sendiri (balasan dari notifikasi) tidak punya pengirim
                if (b.containsKey("sender") && b.getCharSequence("sender") == null && !b.containsKey("sender_person")) continue
                msgs.add(x to b.getLong("time", sbn.postTime))
            }
        }
        if (msgs.isEmpty()) {
            val x = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
            if (x.isNotBlank() && !Regex("^\\d+ pesan baru", RegexOption.IGNORE_CASE).containsMatchIn(x)) msgs.add(x to sbn.postTime)
        }
        if (msgs.isEmpty()) return
        val key = if (phone.isNotEmpty()) phone else title
        put(this, key, title, phone, msgs)
        OverlayService.instance?.onNotif()
    }
}
