package com.bricon.pendamping

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Nomor WA dari nama di judul chat. Hanya dibaca saat kamu membuat atau mengisi kartu,
 * dicari di HP ini saja, dan daftar kontak tidak pernah dikirim ke mana pun.
 */
object Kontak {
    private val ingat = HashMap<String, Pair<Long, List<String>>>()
    private const val KEY = "nomor_chat"

    fun on(ctx: Context): Boolean = ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun rapi(t: String?): String {
        val d = (t ?: "").substringBefore('@').replace(Regex("\\D"), "")
        val n = if (d.startsWith("0")) "62" + d.drop(1) else if (d.startsWith("8")) "62$d" else d
        return if (n.length in 9..15) n else ""
    }

    private fun sama(a: String?, b: String) = Ruang.bersih(a ?: "").equals(Ruang.bersih(b), true)

    /** Nomor untuk nama ini. Nomor yang terdaftar di WhatsApp didahulukan. */
    @Synchronized fun nomor(ctx: Context, nama: String): List<String> {
        val k = nama.trim(); if (k.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        ingat[k]?.let { if (now - it.first < (if (it.second.isEmpty()) 8_000 else 60_000)) return it.second }
        val out = LinkedHashSet<String>()
        if (on(ctx)) {
            try {
                ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.DATA1),
                    "${ContactsContract.Data.MIMETYPE} IN (?,?) AND ${ContactsContract.Data.DISPLAY_NAME} = ?",
                    arrayOf("vnd.android.cursor.item/vnd.com.whatsapp.profile", "vnd.android.cursor.item/vnd.com.whatsapp.w4b.profile", k), null)
                    ?.use { while (it.moveToNext()) rapi(it.getString(0)).takeIf { n -> n.isNotEmpty() }?.let(out::add) }
            } catch (_: Exception) {}
            if (out.isEmpty()) try {
                ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?", arrayOf(k), null)
                    ?.use { while (it.moveToNext()) rapi(it.getString(0)).takeIf { n -> n.isNotEmpty() }?.let(out::add) }
            } catch (_: Exception) {}
        }
        // ejaan sedikit beda (huruf besar, spasi ganda, tanda tak terlihat): cari lewat pencarian kontak, lalu samakan namanya
        if (on(ctx) && out.isEmpty()) try {
            val u = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(k))
            ctx.contentResolver.query(u, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)
                ?.use { while (it.moveToNext()) if (sama(it.getString(0), k)) rapi(it.getString(1)).takeIf { n -> n.isNotEmpty() }?.let(out::add) }
        } catch (_: Exception) {}
        if (out.isEmpty()) terakhir(ctx).optString(k).takeIf { it.isNotEmpty() }?.let(out::add)
        val r = out.toList(); ingat[k] = now to r
        return r
    }

    /** Saran saat mengetik nama di kartu. */
    fun cari(ctx: Context, q: String): String {
        val a = JSONArray()
        if (on(ctx) && q.trim().length >= 2) try {
            val u = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(q.trim()))
            ctx.contentResolver.query(u, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
                val ada = HashSet<String>()
                while (it.moveToNext() && a.length() < 8) {
                    val p = rapi(it.getString(1)); if (p.isEmpty() || !ada.add(p)) continue
                    a.put(JSONObject().put("n", it.getString(0) ?: "").put("p", p))
                }
            }
        } catch (_: Exception) {}
        return a.toString()
    }

    private fun terakhir(ctx: Context): JSONObject = try { JSONObject(Web.prefs(ctx).getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }

    /** Pasangan nama dan nomor yang terlihat di info kontak WA atau di notifikasi. Disimpan di HP ini, paling banyak 200. */
    @Synchronized fun catat(ctx: Context, nama: String, nomor: String) {
        val k = nama.trim(); val p = rapi(nomor)
        if (k.isEmpty() || p.isEmpty() || Regex("^\\+?[\\d\\s()-]+$").matches(k)) return
        val o = terakhir(ctx); if (o.optString(k) == p) return
        o.remove(k); o.put(k, p)
        while (o.length() > 200) o.remove(o.keys().next())
        ingat.remove(k)
        Web.prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    @Synchronized fun lupa(ctx: Context) { ingat.clear(); Web.prefs(ctx).edit().remove(KEY).apply() }
    @Synchronized fun segar() { ingat.clear() }

    /** Chat yang sedang (atau baru saja) dibuka, kalau tidak ada: pengirim pesan terakhir. */
    fun chat(ctx: Context): String {
        val now = System.currentTimeMillis()
        val n = WaNotif.latest(ctx, 15)
        val o = JSONObject()
        if (WaWatch.on && WaWatch.inWa && WaWatch.chat.isNotEmpty()) o.put("title", WaWatch.chat).put("src", "layar").put("at", now)
        else if (!WaWatch.on && OverlayService.aktif.isNotEmpty()) o.put("title", OverlayService.aktif).put("src", "layar").put("at", now)
        else if (WaWatch.on && WaWatch.inWa && n == null) return ""
        else if (Layar.on && FgApp.ruang && !Layar.boleh(FgApp.masukAt)) return ""
        // room chat terbuka tapi namanya tidak terbaca: jangan menebak dari chat sebelumnya, bisa salah orang
        else if (!(!WaWatch.on && FgApp.ruang) && WaWatch.lastChat.isNotEmpty() && now - WaWatch.lastAt < 600_000 && WaWatch.lastAt >= (n?.optLong("at") ?: 0L)) o.put("title", WaWatch.lastChat).put("src", "tadi").put("at", WaWatch.lastAt)
        else if (n != null) o.put("title", n.optString("title")).put("src", "notif").put("at", n.optLong("at"))
        else return ""
        val t = o.optString("title")
        var p = if (Regex("^\\+[\\d\\s()-]{9,}$").matches(t.trim())) rapi(t) else ""
        if (p.isEmpty()) p = WaNotif.phoneOf(ctx, t)
        val l = if (p.isEmpty()) nomor(ctx, t) else listOf(p)
        if (p.isEmpty() && l.size == 1) p = l[0]
        return o.put("phone", p).put("phones", JSONArray(l)).toString()
    }
}

/** Layar kosong tembus pandang yang hanya meminta izin Kontak, lalu kembali ke WhatsApp. */
class IzinActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Kontak.on(this)) { selesai(); return }
        if (b == null) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 5)
    }

    override fun onRequestPermissionsResult(req: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(req, p, r)
        if (r.isEmpty()) { finish(); return }
        // pernah ditolak permanen: Android tidak menampilkan pertanyaan lagi, jadi buka halaman izin aplikasi
        if (r[0] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS) && Web.prefs(this).getBoolean("kontak_tanya", false)) {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            finish(); return
        }
        Web.prefs(this).edit().putBoolean("kontak_tanya", true).apply()
        selesai()
    }

    private fun selesai() {
        Kontak.segar()
        finish()
        if (intent.getBooleanExtra("panel", false)) OverlayService.instance?.lanjut()
    }
}
