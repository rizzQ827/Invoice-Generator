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
 * Deteksi WhatsApp terbuka + nama lawan chat di judul layar chat.
 * Yang dibaca hanya judul chat, dan nomor telepon saat kamu membuka info kontaknya. Isi pesan tidak dibaca.
 * Bisa mengisi kolom ketik saat kamu menekan "Taruh di kolom chat", tapi tidak pernah menekan kirim.
 */
class WaWatch : AccessibilityService() {
    companion object {
        @Volatile var on = false
        @Volatile var inWa = false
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

    override fun onServiceConnected() {
        on = true
        me = this
        imes = try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.map { it.packageName }.toSet()
        } catch (e: Exception) { emptySet() }
        OverlayService.instance?.refreshVisibility()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) {
            // aplikasi lengkap dibuka: sudah bukan di WhatsApp lagi
            if (inWa && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && (e.className ?: "").endsWith("MainActivity")) { inWa = false; setChat(""); OverlayService.instance?.leftWa() }
            return
        }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg in WA) {
                if (!inWa) { inWa = true; OverlayService.instance?.refreshVisibility() }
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
            inWa = false; setChat(""); OverlayService.instance?.leftWa()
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
            val t = n.text?.toString()?.trim() ?: ""
            if (t == nama) ada = true
            if (nomor.isEmpty() && re.matches(t)) nomor = t
            for (i in 0 until n.childCount) n.getChild(i)?.let { jalan(it, d + 1) }
        }
        try { jalan(root, 0) } catch (_: Exception) {}
        if (ada && nomor.isNotEmpty()) { Kontak.catat(this, nama, nomor); OverlayService.instance?.onNotif() }
    }

    private fun readTitle(pkg: String, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRead < 600) return
        lastRead = now
        val root = try { rootInActiveWindow } catch (e: Exception) { null } ?: return
        if (root.packageName?.toString() != pkg) return
        var t = ""
        for (id in listOf("conversation_contact_name", "conversation_contact")) {
            val ns = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") } catch (e: Exception) { null }
            val n = ns?.firstOrNull { !it.text.isNullOrBlank() }
            if (n != null) { t = n.text.toString().trim(); break }
        }
        setChat(t)
    }

    private fun setChat(t: String) {
        if (t == chat) return
        chat = t
        if (t.isNotEmpty()) { lastChat = t; lastAt = System.currentTimeMillis() }
        OverlayService.instance?.onChat(t)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        on = false; inWa = false; chat = ""; lastChat = ""; me = null
        OverlayService.instance?.refreshVisibility()
        super.onDestroy()
    }
}
