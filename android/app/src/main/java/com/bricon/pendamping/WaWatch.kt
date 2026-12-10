package com.bricon.pendamping

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager

/**
 * Deteksi WhatsApp terbuka + nama lawan chat di judul layar chat.
 * Hanya membaca satu teks: judul chat. Isi pesan tidak dibaca.
 */
class WaWatch : AccessibilityService() {
    companion object {
        @Volatile var on = false
        @Volatile var inWa = false
        @Volatile var chat = ""
        val WA = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
    private var imes: Set<String> = emptySet()
    private var lastRead = 0L

    override fun onServiceConnected() {
        on = true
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
                if (inWa) { inWa = false; setChat(""); OverlayService.instance?.refreshVisibility() }
            }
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
        on = false; inWa = false; chat = ""
        OverlayService.instance?.refreshVisibility()
        super.onDestroy()
    }
}
