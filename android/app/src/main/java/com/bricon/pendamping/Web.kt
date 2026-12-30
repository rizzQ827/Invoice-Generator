package com.bricon.pendamping

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File

object Web {
    /** Dua alamat, supaya nama repo bisa diganti tanpa membuat apk yang terpasang jadi kosong. */
    private const val LAMA = "https://rizzq827.github.io/Invoice-Generator/"
    private const val BARU = "https://rizzq827.github.io/InvoiceKu/"
    @Volatile var BASE = LAMA
        private set
    const val HOST = "rizzq827.github.io"
    val PAPER = 0xFFF3F1EC.toInt()
    val INK = 0xFF17171A.toInt()
    val RED = 0xFFD42B2B.toInt()

    fun prefs(ctx: Context) = ctx.getSharedPreferences("pendamping", Context.MODE_PRIVATE)

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    /**
     * Sekali setelah apk dipasang atau diperbarui: salinan halaman lama di HP dibuang, supaya isi terbaru
     * pasti diambil dari server. Login dan data (localStorage) ada di folder lain dan tidak ikut terhapus.
     */
    private fun afterUpdate(ctx: Context): Boolean {
        val v = Updater.versionCode(ctx)
        if (prefs(ctx).getInt("webver", 0) == v) return false
        val d = File(ctx.applicationInfo.dataDir, "app_webview")
        for (p in listOf("Default/Service Worker", "Service Worker")) try { File(d, p).deleteRecursively() } catch (_: Exception) {}
        prefs(ctx).edit().putInt("webver", v).apply()
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun make(ctx: Context, bridge: Bridge, loader: () -> Loader? = { null }, onGone: () -> Unit = {}): WebView {
        val segar = afterUpdate(ctx)
        BASE = if (prefs(ctx).getBoolean("alamat_baru", false)) BARU else LAMA
        val w = WebView(ctx)
        if (segar) w.clearCache(true)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.userAgentString = s.userAgentString + " InvoiceMakerApk/1"
        w.addJavascriptInterface(bridge, "AndroidBridge"); bridge.halaman = w
        w.setBackgroundColor(PAPER)
        w.webViewClient = object : WebViewClient() {
            // halaman mulai tergambar → kerangka bawaan apk dilepas
            override fun onPageCommitVisible(view: WebView, url: String) { loader()?.done() }
            override fun onReceivedError(view: WebView, req: WebResourceRequest, e: WebResourceError) { if (req.isForMainFrame) loader()?.fail() }
            private var pindah = false
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, r: WebResourceResponse) {
                val u = req.url.toString(); val asal = BASE
                if (!req.isForMainFrame || r.statusCode != 404 || pindah || !u.startsWith(asal)) return
                pindah = true
                BASE = if (asal == LAMA) BARU else LAMA
                prefs(ctx).edit().putBoolean("alamat_baru", BASE == BARU).apply()
                view.post { view.loadUrl(BASE + u.removePrefix(asal)) }
            }
            // Android menutup mesin web di belakang layar (memori penuh): dulu sisanya layar putih, sekarang dimuat ulang
            override fun onRenderProcessGone(view: WebView, d: RenderProcessGoneDetail): Boolean { onGone(); return true }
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
