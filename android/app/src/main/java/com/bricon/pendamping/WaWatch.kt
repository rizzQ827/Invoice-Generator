package com.bricon.pendamping

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager

/**
 * Deteksi room chat WhatsApp yang terbuka + nama lawan chat di judulnya. Grup, Status, dan beranda tidak dihitung.
 * Yang dibaca hanya judul chat beserta keterangan di bawahnya, dan nomor telepon saat kamu membuka info kontaknya. Isi pesan tidak dibaca.
 * Bisa mengisi kolom ketik saat kamu menekan "Taruh di kolom chat", tapi tidak pernah menekan kirim.
 */
class WaWatch : AccessibilityService() {
    companion object {
        @Volatile var on = false
        @Volatile var inWa = false
        /** Sedang di room chat pribadi. Hanya di sini tab melayang boleh tampil. */
        @Volatile var ruang = false
        @Volatile var chat = ""
        /** Chat terakhir yang dibuka, dipakai setelah kamu pindah ke aplikasi lengkap. */
        @Volatile var lastChat = ""
        @Volatile var lastAt = 0L
        val WA = setOf("com.whatsapp", "com.whatsapp.w4b")
        @Volatile private var me: WaWatch? = null

        /** Isi kolom ketik chat yang sedang terbuka. false kalau aksesibilitas mati atau kolomnya tidak ketemu. */
        fun fill(t: String, hanyaKosong: Boolean = false): Boolean {
            val root = try { me?.rootInActiveWindow } catch (e: Exception) { null } ?: return false
            val pkg = root.packageName?.toString() ?: return false
            if (pkg !in WA) return false
            val n = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/entry")?.firstOrNull { it.isEditable } ?: cari(root, 0) } catch (e: Exception) { null } ?: return false
            if (hanyaKosong && !n.text.isNullOrBlank() && !(Build.VERSION.SDK_INT >= 26 && n.isShowingHintText)) return false
            n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t) }
            return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
        }

        /** Cadangan kalau WhatsApp mengganti nama kolom ketiknya: cari kolom yang bisa diketik. */
        private fun cari(n: AccessibilityNodeInfo, d: Int): AccessibilityNodeInfo? {
            if (n.isEditable) return n
            if (d > 24) return null
            for (i in n.childCount - 1 downTo 0) { val r = n.getChild(i)?.let { cari(it, d + 1) }; if (r != null) return r }
            return null
        }

        /** Teks yang menunggu izin dinyalakan: diisikan begitu kamu kembali ke chat (paling lama 2 menit, dan hanya kalau kolomnya masih kosong). */
        @Volatile var wait = ""
        @Volatile var waitAt = 0L
    }
    private var imes: Set<String> = emptySet()
    private var lastRead = 0L
    /** Layar WhatsApp terakhir adalah layar percakapan (dari nama layarnya). */
    private var kelasChat = false
    /** Info kontak, Status, foto, panggilan, dan sejenisnya: judulnya mirip, tapi bukan room chat. */
    private var kelasLain = false
    private val lainRe = Regex("Info|Status|MediaView|Voip|Call|Camera|Settings|Newsletter|Gallery|Picker")
    private var raguJudul = ""
    private var raguAt = 0L

    override fun onServiceConnected() {
        on = true
        me = this
        h.postDelayed(ulang, 200)
        imes = try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.map { it.packageName }.toSet()
        } catch (e: Exception) { emptySet() }
        OverlayService.instance?.refreshVisibility()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) {
            // aplikasi lengkap dibuka: sudah bukan di WhatsApp lagi
            if (inWa && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && (e.className ?: "").endsWith("MainActivity")) keluar()
            return
        }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg in WA) {
                inWa = true
                val k = e.className?.toString() ?: ""
                if (k.startsWith("com.whatsapp")) kelasChat = k.endsWith(".Conversation") || k.endsWith("ConversationActivity")
                if (k.startsWith("com.whatsapp")) kelasLain = !kelasChat && lainRe.containsMatchIn(k.substringAfterLast('.'))
            } else if (inWa && pkg !in abaikan && pkg !in imes && !pkg.contains("inputmethod") && !pkg.contains("keyboard")) {
                h.removeCallbacks(cek); coba = 0; h.postDelayed(cek, 220)
            }
        }
        if (pkg in WA && wait.isNotEmpty()) {
            if (System.currentTimeMillis() - waitAt > 120000) wait = "" else if (fill(wait, true)) wait = ""
        }
        if (pkg in WA) {
            readTitle(pkg, e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && (e.className ?: "").contains("ContactInfo", true)) {
                val nama = lastChat; h.postDelayed({ bacaInfo(nama) }, 700)
            }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private val abaikan = setOf("com.android.systemui", "android")
    private var coba = 0

    /**
     * Jendela kecil dari aplikasi lain (isi otomatis, papan ketik baru, sistem) dulu dikira "keluar dari WhatsApp",
     * jadi panel tertutup padahal kamu sedang mengetik. Sekarang dicek dulu aplikasi apa yang benar-benar di layar.
     */
    private val cek = object : Runnable {
        override fun run() {
            if (!inWa) return
            val p = depan()
            if (p.isEmpty() && coba++ < 2) { h.postDelayed(this, 300); return }
            if (p in WA || p in imes) return
            keluar()
        }
    }

    /** Aplikasi yang tampak paling depan, di luar panel kita sendiri. */
    private fun depan(): String {
        try {
            val l = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.sortedByDescending { it.layer }
            for (w in l) { val p = w.root?.packageName?.toString() ?: continue; if (p != packageName && p !in abaikan) return p }
        } catch (_: Exception) {}
        val p = try { rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }
        return if (p == null || p == packageName) "" else p
    }

    /** Info kontak WA dibuka: nomornya diingat untuk nama itu, supaya kartu bisa terisi sendiri. */
    private fun bacaInfo(nama: String) {
        if (nama.isEmpty() || nama.startsWith("+")) return
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        if (root.packageName?.toString() !in WA) return
        val re = Regex("^\\+\\d[\\d\\s()-]{8,18}$")
        var sisa = 400; var ada = false; var nomor = ""
        fun jalan(n: AccessibilityNodeInfo, d: Int) {
            if (sisa-- <= 0 || d > 26) return
            val t = Ruang.bersih(n.text?.toString() ?: "")
            if (t == nama) ada = true
            if (nomor.isEmpty() && re.matches(t)) nomor = t
            for (i in 0 until n.childCount) n.getChild(i)?.let { jalan(it, d + 1) }
        }
        try { jalan(root, 0) } catch (_: Exception) {}
        if (ada && nomor.isNotEmpty()) { Kontak.catat(this, nama, nomor); OverlayService.instance?.onNotif() }
    }

    private fun keluar() { inWa = false; kelasChat = false; kelasLain = false; raguJudul = ""; setRuang(false, ""); OverlayService.instance?.leftWa() }

    /** Pembacaan susulan: kejadian terakhir dari WhatsApp sering datang saat layarnya belum selesai berganti. */
    private val ulang = Runnable { val p = try { rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }; if (p != null && p in WA) { inWa = true; readTitle(p, true, false) } }

    private fun readTitle(pkg: String, force: Boolean, susul: Boolean = true) {
        val now = System.currentTimeMillis()
        if (susul) { h.removeCallbacks(ulang); h.postDelayed(ulang, if (force) 450 else 620) }
        if (!force && now - lastRead < 500) return
        lastRead = now
        val root = try { rootInActiveWindow } catch (e: Exception) { null } ?: return
        if (root.packageName?.toString() != pkg) return
        val r = if (kelasLain) Ruang.BUKAN else Ruang.baca(this, root, pkg, kelasChat)
        when {
            !r.chat || r.jenis == Ruang.Jenis.GRUP -> { raguJudul = ""; setRuang(false, "") }
            r.jenis == Ruang.Jenis.PRIBADI || r.judul.isEmpty() || r.judul == chat || dikenal(r.judul) -> { raguJudul = ""; setRuang(true, r.judul) }
            else -> {
                // keterangan di bawah judul belum muncul: tunggu sebentar, siapa tahu ini grup
                if (raguJudul != r.judul) { raguJudul = r.judul; raguAt = now; setRuang(false, "") }
                if (now - raguAt >= 1100) setRuang(true, r.judul)
                else { h.removeCallbacks(ulang); h.postDelayed(ulang, 1120 - (now - raguAt)) }
            }
        }
    }

    /** Orang ini pernah terbukti chat pribadi: ada di kartu prospek, notifikasi, atau kontak HP. */
    private fun dikenal(t: String) = Saran.punya(this, t) || WaNotif.adaJudul(this, t) || Kontak.nomor(this, t).isNotEmpty()

    private fun setRuang(r: Boolean, t: String) {
        val ganti = r != ruang; ruang = r
        if (t != chat) {
            chat = t
            if (t.isNotEmpty()) { lastChat = t; lastAt = System.currentTimeMillis() }
            OverlayService.instance?.onChat(t)
        }
        if (ganti) OverlayService.instance?.refreshVisibility()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        on = false; inWa = false; ruang = false; chat = ""; lastChat = ""; me = null
        OverlayService.instance?.refreshVisibility()
        super.onDestroy()
    }
}
