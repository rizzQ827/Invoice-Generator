package com.bricon.pendamping

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

object Web {
    const val BASE = "https://rizzq827.github.io/Invoice-Generator/"
    const val HOST = "rizzq827.github.io"
    val PAPER = 0xFFF3F1EC.toInt()
    val INK = 0xFF17171A.toInt()
    val RED = 0xFFD42B2B.toInt()

    fun prefs(ctx: Context) = ctx.getSharedPreferences("pendamping", Context.MODE_PRIVATE)

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    fun make(ctx: Context, bridge: Bridge): WebView {
        val w = WebView(ctx)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.userAgentString = s.userAgentString + " InvoiceMakerApk/1"
        w.addJavascriptInterface(bridge, "AndroidBridge")
        w.setBackgroundColor(PAPER)
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                val sc = u.scheme ?: ""
                if (u.host == HOST || sc == "about" || sc == "blob" || sc == "data" || sc == "javascript") return false
                bridge.openExternal(u.toString())
                return true
            }
        }
        return w
    }

    /** Buka link di luar app. Link WA diarahkan ke WhatsApp Business kalau ada. */
    fun openExternal(ctx: Context, url: String) {
        val uri = Uri.parse(url)
        val i = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val host = uri.host ?: ""
        if (host == "wa.me" || host == "api.whatsapp.com" || uri.scheme == "whatsapp") {
            val pm = ctx.packageManager
            for (p in listOf("com.whatsapp.w4b", "com.whatsapp")) {
                if (installed(pm, p)) { i.setPackage(p); break }
            }
        }
        try { ctx.startActivity(i) } catch (e: Exception) {
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }

    private fun installed(pm: PackageManager, p: String): Boolean = try {
        @Suppress("DEPRECATION") pm.getPackageInfo(p, 0); true
    } catch (e: Exception) { false }
}
