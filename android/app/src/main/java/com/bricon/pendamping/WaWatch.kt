package com.bricon.pendamping

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager

/**
 * Deteksi WhatsApp terbuka + nama lawan chat di judul layar chat.
 * Hanya membaca satu teks: judul chat. Isi pesan tidak dibaca.
 * Bisa mengisi kolom ketik saat kamu menekan "Taruh di kolom chat", tapi tidak pernah menekan kirim.
 */
class WaWatch : AccessibilityService() {
    companion object {
        @Volatile var on = false
        @Volatile var inWa = false
        @Volatile var chat = ""
        val WA = setOf("com.whatsapp", "com.whatsapp.w4b")
        @Volatile private var me: WaWatch? = null

        /** Isi kolom ketik chat yang sedang terbuka. false kalau aksesibilitas mati atau kolomnya tidak ketemu. */
        fun fill(t: String): Boolean {
            val root = try { me?.rootInActiveWindow } catch (e: Exception) { null } ?: return false
            val pkg = root.packageName?.toString() ?: return false
            if (pkg !in WA) return false
            val n = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/entry")?.firstOrNull { it.isEditable } ?: cari(root, 0) } catch (e: Exception) { null } ?: return false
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

        /** Teks yang menunggu izin dinyalakan: diisikan begitu kamu kembali ke chat (paling lama 5 menit). */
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
        if (pkg == packageName) return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg in WA) {
                if (!inWa) { inWa = true; OverlayService.instance?.refreshVisibility() }
            } else if (pkg != "com.android.systemui" && pkg !in imes && !pkg.contains("inputmethod")) {
                if (inWa) { inWa = false; setChat(""); OverlayService.instance?.leftWa() }
            }
        }
        if (pkg in WA && wait.isNotEmpty()) {
            if (System.currentTimeMillis() - waitAt > 300000) wait = "" else if (fill(wait)) wait = ""
        }
        if (pkg in WA) readTitle(pkg, e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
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
        OverlayService.instance?.onChat(t)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        on = false; inWa = false; chat = ""; me = null
        OverlayService.instance?.refreshVisibility()
        super.onDestroy()
    }
}
