package com.bricon.pendamping

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View

/**
 * Membaca bagian atas room chat WhatsApp lewat peran "Asisten digital", tanpa Aksesibilitas.
 * Layar hanya dibaca saat room chat baru dibuka (dan saat info kontak dibuka, untuk nomornya).
 * Yang dipakai hanya nama dan keterangan di bagian atas. Isi pesan diabaikan, tidak disimpan, tidak dikirim.
 */
object Layar {
    const val TANDA = "pendamping"
    private const val KEY_GAMBAR = "layar_gambar"

    /** Diisi layanan asisten saat Android menyatakannya siap. Parameternya: perlu tangkapan layar atau tidak. */
    @Volatile var alat: ((Boolean) -> Unit)? = null
    /** Menutup sesi baca. */
    @Volatile var tutup: (() -> Unit)? = null
    val on get() = alat != null

    /** Room chat (waktu masuknya) yang hasilnya disimpan di bawah ini. */
    var untuk = -1L; private set
    var judul = ""; private set
    var grup = false; private set
    var selesai = false; private set
    /** Pembacaan terakhir tidak menghasilkan tulisan apa pun. */
    @Volatile var buta = false; private set

    private val h = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var gambar = false
    private var ulang = 0
    private var nomorMinta = 0
    private var menunggu = false
    private var infoNama = ""
    private var gagal = 0
    private var gagalAt = 0L

    /** Tab boleh tampil di room chat ini? Selama belum terbaca, dan di grup, tidak. */
    fun boleh(at: Long) = !on || untuk == at && selesai && !grup

    fun mulai(ctx: Context, at: Long) {
        app = ctx.applicationContext; h.removeCallbacksAndMessages(null)
        untuk = at; judul = ""; grup = false; selesai = false; ulang = 0; infoNama = ""; menunggu = false
        gambar = Web.prefs(ctx).getBoolean(KEY_GAMBAR, false)
        // tiga kali berturut-turut tidak terbaca: istirahat 10 menit, tab tetap muncul seperti biasa
        if (gagal >= 3 && System.currentTimeMillis() - gagalAt < 600_000) { selesai = true; h.post { OverlayService.instance?.layarSiap() }; return }
        h.postDelayed({ minta() }, 280)
    }

    /** Chat dibuka dari tombol di aplikasi ini: nomornya sudah pasti, tidak perlu membaca layar. */
    fun tentu(at: Long, nomor: String) { h.removeCallbacksAndMessages(null); menunggu = false; untuk = at; judul = nomor; grup = false; selesai = true }

    fun keluar() { if (selesai || infoNama.isNotEmpty()) return; if (untuk != -1L) { h.removeCallbacksAndMessages(null); menunggu = false; untuk = -1L } }

    /** Info kontak dibuka: nomornya diingat untuk nama itu. */
    fun info(ctx: Context, nama: String) {
        if (!on || nama.isEmpty() || Ruang.nomor(nama)) return
        app = ctx.applicationContext; h.removeCallbacksAndMessages(null); infoNama = nama; gambar = Web.prefs(ctx).getBoolean(KEY_GAMBAR, false)
        h.postDelayed({ minta() }, 700)
    }

    private fun minta() {
        val a = alat ?: return
        val pas = if (infoNama.isNotEmpty()) FgApp.info else FgApp.ruang && FgApp.masukAt == untuk
        if (!pas) { infoNama = ""; return }
        val n = ++nomorMinta; menunggu = true
        h.postDelayed({ if (menunggu && n == nomorMinta) hasil(emptyList()) }, if (gambar) 5000 else 1800)
        try { a(gambar) } catch (_: Throwable) { if (menunggu) hasil(emptyList()) }
    }

    /** Susunan tulisan di layar dari Android. */
    fun terima(s: AssistStructure?) {
        if (!menunggu) return
        val l = if (s == null || s.activityComponent?.packageName !in WaWatch.WA) emptyList() else try { baris(s) } catch (_: Throwable) { emptyList() }
        val c = app
        // tidak ada yang bisa dipakai di sini: tunggu tangkapan layarnya
        if (gambar && (c == null || (if (infoNama.isNotEmpty()) Ruang.nomorInfo(l, infoNama) else Ruang.dariBaris(c, l).judul).isEmpty())) return
        hasil(l)
    }

    /** Tangkapan layar: dipakai kalau tulisannya tidak diberikan WhatsApp. */
    fun terimaGambar(b: Bitmap?) {
        if (!menunggu || !gambar) return
        val c = app; if (b == null || c == null) { hasil(emptyList()); return }
        val n = nomorMinta
        try { Baca.mesin(c, b, infoNama.isNotEmpty()) { l -> h.post { if (menunggu && n == nomorMinta) hasil(l, true) } } } catch (_: Throwable) { hasil(emptyList()) }
    }

    private fun hasil(l: List<Ruang.Baris>, dariGambar: Boolean = false) {
        menunggu = false; try { tutup?.invoke() } catch (_: Throwable) {}
        val c = app ?: return
        if (infoNama.isNotEmpty()) {
            val nama = infoNama
            if (l.isEmpty() && !gambar) { gambar = true; h.postDelayed({ minta() }, 200); return }
            infoNama = ""
            val p = Ruang.nomorInfo(l, nama)
            if (p.isNotEmpty()) { Kontak.catat(c, nama, p); OverlayService.instance?.onNotif() }
            return
        }
        val r = Ruang.dariBaris(c, l)
        if (r.judul.isEmpty()) {
            if (!gambar) { gambar = true; h.postDelayed({ minta() }, 150); return }
            // langsung minta gambar tapi kosong: lain kali mulai dari tulisan lagi
            Web.prefs(c).edit().remove(KEY_GAMBAR).apply()
            gagal++; gagalAt = System.currentTimeMillis(); buta = true
            akhiri("", false); return
        }
        gagal = 0; buta = false
        if (dariGambar != Web.prefs(c).getBoolean(KEY_GAMBAR, false)) Web.prefs(c).edit().putBoolean(KEY_GAMBAR, dariGambar).apply()
        when {
            r.jenis == Ruang.Jenis.GRUP -> akhiri("", true)
            r.jenis == Ruang.Jenis.PRIBADI || ulang > 0 || Ruang.dikenal(c, r.judul) -> akhiri(r.judul, false)
            // keterangan di bawah nama belum muncul: lihat sekali lagi, siapa tahu ini grup
            else -> { ulang++; h.postDelayed({ minta() }, 1000) }
        }
    }

    private fun akhiri(j: String, g: Boolean) {
        judul = j; grup = g; selesai = true
        if (j.isNotEmpty()) { WaWatch.lastChat = j; WaWatch.lastAt = System.currentTimeMillis() }
        OverlayService.instance?.layarSiap()
    }

    fun mati() { alat = null; tutup = null; h.removeCallbacksAndMessages(null); menunggu = false; untuk = -1L; selesai = false; infoNama = ""; OverlayService.instance?.refreshVisibility() }

    fun baris(s: AssistStructure): List<Ruang.Baris> {
        val out = ArrayList<Ruang.Baris>(); var sisa = 1500
        fun jalan(n: AssistStructure.ViewNode, x: Int, y: Int, d: Int) {
            if (sisa-- <= 0 || d > 60 || n.visibility != View.VISIBLE) return
            val l = x + n.left; val t = y + n.top
            val tx = Ruang.bersih(n.text?.toString() ?: "")
            if (tx.isNotEmpty() && n.className?.endsWith("EditText") != true) out.add(Ruang.Baris(n.idEntry ?: "", tx, l, t, t + n.height))
            else if (tx.isEmpty() && (n.idEntry ?: "") in Ruang.idPengirim) out.add(Ruang.Baris(n.idEntry, "-", l, t, t + n.height))
            for (i in 0 until n.childCount) n.getChildAt(i)?.let { jalan(it, l - n.scrollX, t - n.scrollY, d + 1) }
        }
        for (i in 0 until s.windowNodeCount) { val w = s.getWindowNodeAt(i); jalan(w.rootViewNode, w.left, w.top, 0) }
        return out
    }
}

/** Layanan "Asisten digital". Hanya aktif kalau dipilih sendiri di pengaturan HP. */
class LayarService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        if (Build.VERSION.SDK_INT < 26) return
        Layar.alat = { g ->
            showSession(Bundle().apply { putBoolean(Layar.TANDA, true) },
                VoiceInteractionSession.SHOW_WITH_ASSIST or (if (g) VoiceInteractionSession.SHOW_WITH_SCREENSHOT else 0))
        }
        OverlayService.instance?.refreshVisibility()
    }
    override fun onShutdown() { Layar.mati(); super.onShutdown() }
    override fun onDestroy() { Layar.mati(); super.onDestroy() }
}

class LayarSesiService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = LayarSesi(this)
}

/** Sesi baca tanpa tampilan apa pun. */
class LayarSesi(ctx: Context) : VoiceInteractionSession(ctx) {
    private var kami = false
    override fun onPrepareShow(args: Bundle?, flags: Int) { if (Build.VERSION.SDK_INT >= 26) setUiEnabled(false) }
    override fun onShow(args: Bundle?, flags: Int) {
        super.onShow(args, flags)
        kami = args?.getBoolean(Layar.TANDA) == true
        Layar.tutup = { hide() }
        if (kami) return
        // dipanggil pengguna lewat tombol asisten: buka panel, atau aplikasinya kalau sedang tidak di room chat
        hide()
        val o = OverlayService.instance
        if (o != null && FgApp.ruang && Layar.boleh(FgApp.masukAt)) o.showPanel("menu")
        else try { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
    @Deprecated("Deprecated in Java")
    override fun onHandleAssist(data: Bundle?, s: AssistStructure?, c: AssistContent?) { if (kami) Layar.terima(s) }
    @Deprecated("Deprecated in Java")
    override fun onHandleAssistSecondary(data: Bundle?, s: AssistStructure?, c: AssistContent?, i: Int, n: Int) { if (kami && s?.activityComponent?.packageName in WaWatch.WA) Layar.terima(s) }
    override fun onHandleScreenshot(b: Bitmap?) { if (kami) Layar.terimaGambar(b) }
}

/** Android mewajibkan aplikasi asisten punya layanan ini. Tidak dipakai dan tidak pernah merekam suara. */
class LayarKenal : RecognitionService() {
    override fun onStartListening(i: Intent?, cb: Callback?) { try { cb?.error(SpeechRecognizer.ERROR_CLIENT) } catch (_: Exception) {} }
    override fun onCancel(cb: Callback?) {}
    override fun onStopListening(cb: Callback?) {}
}
