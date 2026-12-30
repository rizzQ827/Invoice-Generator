package com.bricon.pendamping

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.widget.Toast
import org.json.JSONObject

/**
 * Memilih satu orang dari kontak HP tanpa izin Kontak: daftarnya dibuka oleh aplikasi Kontak bawaan,
 * dan yang diterima hanya nama serta nomor orang yang dipilih.
 */
class PilihActivity : Activity() {
    companion object {
        @Volatile private var hasil = ""
        /** Dibaca sekali oleh halaman web, lalu dikosongkan. */
        @Synchronized fun ambil(): String { val h = hasil; hasil = ""; return h }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b != null) return
        hasil = ""
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE), 9)
        } catch (_: Exception) { Toast.makeText(this, "Aplikasi Kontak tidak ditemukan di HP ini", Toast.LENGTH_LONG).show(); selesai() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val u = data?.data
        if (res == RESULT_OK && u != null) try {
            contentResolver.query(u, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
                if (it.moveToFirst()) {
                    val n = Ruang.bersih(it.getString(0) ?: ""); val p = Kontak.rapi(it.getString(1))
                    if (p.isNotEmpty()) { hasil = JSONObject().put("n", n).put("p", p).toString(); Kontak.catat(this, n, p) }
                    else Toast.makeText(this, "Kontak itu tidak punya nomor HP yang lengkap", Toast.LENGTH_LONG).show()
                }
            }
        } catch (_: Exception) { Toast.makeText(this, "Kontak tidak bisa dibaca, coba pilih lagi", Toast.LENGTH_LONG).show() }
        selesai()
    }

    private fun selesai() {
        finish()
        if (intent.getBooleanExtra("panel", false)) OverlayService.instance?.lanjut() else MainActivity.js("p10Izin()")
    }
}

/** Nomor yang baru disalin dari WhatsApp. Android hanya mengizinkannya saat panel atau aplikasi ini sedang dipakai. */
object Salin {
    private val re = Regex("^\\+?[\\d\\s().\\-]{9,22}$")

    /** {"p":nomor,"t":waktu disalin}, atau kosong kalau yang disalin bukan nomor HP / sudah lama. */
    fun nomor(ctx: Context, now: Long = System.currentTimeMillis()): String {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        // keterangannya dilihat dulu, supaya isi papan klip tidak dibaca kalau tidak perlu
        val d = cm.primaryClipDescription ?: return ""
        if (d.label == Bridge.LABEL || !(d.hasMimeType("text/*"))) return ""
        val at = if (Build.VERSION.SDK_INT >= 26) d.timestamp else now
        if (at > 0 && now - at > 10 * 60_000L) return ""
        val t = Ruang.bersih(cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() ?: "")
        if (!re.matches(t)) return ""
        val p = Kontak.rapi(t)
        return if (p.startsWith("628") && p.length in 11..15 || t.startsWith("+") && p.isNotEmpty()) JSONObject().put("p", p).put("t", at).toString() else ""
    }
}
