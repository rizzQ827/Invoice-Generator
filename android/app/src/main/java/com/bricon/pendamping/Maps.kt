package com.bricon.pendamping

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Layar Google Maps untuk "Tanya Maps". Dibuka hanya saat pengguna menekan Cek, satu pertanyaan per lokasi, dan selalu terlihat.
 * Login (kalau perlu) diketik pengguna sendiri di halaman Google. Naskah tidak pernah dijalankan di halaman login,
 * dan jembatan AndroidBridge tidak dipasang di sini. Mesin webnya tetap menyebut diri WebView: kalau Google menolak
 * login di dalam aplikasi, tidak diakali, penggunanya diarahkan ke Chrome.
 */
class MapsActivity : Activity() {
    companion object {
        @Volatile private var hasil = ""
        /** Dibaca sekali oleh halaman web, lalu dikosongkan. */
        @Synchronized fun ambil(): String { val h = hasil; hasil = ""; return h }

        private val izin = Regex("^(maps\\.app\\.goo\\.gl|goo\\.gl|([a-z0-9-]+\\.)*google\\.(com|co\\.id)|accounts\\.youtube\\.com)$")
        fun boleh(u: Uri): Boolean = (u.scheme == "https" || u.scheme == "http") && izin.matches(u.host ?: "")
        /** Naskah hanya boleh jalan di halaman petanya. */
        fun peta(u: Uri): Boolean = u.scheme == "https" && (u.host == "www.google.com" || u.host == "maps.google.com" || u.host == "www.google.co.id" || u.host == "maps.google.co.id") && (u.host!!.startsWith("maps.") || (u.path ?: "").startsWith("/maps"))
        /** Halaman login atau pemeriksaan Google. */
        fun masuk(u: Uri): Boolean = (u.host ?: "").startsWith("accounts.")
        /** Tata letak laptop (di layar kecil Google tidak memunculkan Tanya Maps). Tanda WebView dan nama aplikasi sengaja dipertahankan. */
        fun ua(asli: String): String {
            val c = Regex("Chrome/[\\d.]+").find(asli)?.value ?: "Chrome/120.0.0.0"
            return "Mozilla/5.0 (X11; Linux x86_64; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 $c Safari/537.36 InvoiceMakerApk/1"
        }
        /** Link aplikasi (intent://) diganti alamat webnya. */
        fun webnya(u: String): String? = try {
            if (u.startsWith("intent:")) Intent.parseUri(u, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url")?.takeIf { boleh(Uri.parse(it)) } else null
        } catch (_: Exception) { null }
    }

    private lateinit var web: WebView
    private lateinit var info: TextView
    private val h = Handler(Looper.getMainLooper())
    private var js = ""; private var tanya = ""; private var mem = ""; private var id = ""; private var awal = ""; private var salin = ""
    private var usai = false; private var gagal = false; private var mulai = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val o = try { JSONObject(intent.getStringExtra("cfg") ?: "") } catch (_: Exception) { finish(); return }
        id = o.optString("id"); awal = o.optString("url"); js = o.optString("js"); tanya = o.optString("q"); mem = b?.getString("mem") ?: o.optString("mem"); salin = o.optString("salin")
        if (!boleh(Uri.parse(awal))) { finish(); return }
        window.statusBarColor = Web.PAPER; window.navigationBarColor = Web.PAPER
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        val d = { v: Float -> Web.dp(this, v) }
        fun tombol(t: String, f: () -> Unit) = TextView(this).apply {
            text = t; textSize = 14f; setTextColor(Web.INK); gravity = Gravity.CENTER; minHeight = d(48f); setPadding(d(6f), 0, d(6f), 0); isClickable = true; isFocusable = true
            setOnClickListener { f() }
        }
        info = TextView(this).apply { textSize = 14f; setTextColor(Web.INK); setPadding(d(16f), d(8f), 0, d(8f)); text = "Membuka Google Maps"; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.useWideViewPort = true; settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true; settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = ua(settings.userAgentString)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (boleh(r.url)) return false
                    webnya(r.url.toString())?.let { v.loadUrl(it) }
                    return true
                }
                override fun onPageFinished(v: WebView, u: String) { CookieManager.getInstance().flush() }
                override fun onReceivedError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceError) { if (r.isForMainFrame) gagal = true }
                override fun onRenderProcessGone(v: WebView, x: RenderProcessGoneDetail): Boolean { tutup(); return true }
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Web.PAPER); fitsSystemWindows = true
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = d(56f)
                addView(info, LinearLayout.LayoutParams(0, -2, 1f)); addView(tombol("Tutup") { tutup() }, LinearLayout.LayoutParams(d(80f), -2))
            })
            addView(FrameLayout(context).apply { addView(web, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(context).apply {
                addView(tombol("Masuk akun") { mulai = System.currentTimeMillis(); web.loadUrl("https://accounts.google.com/ServiceLogin?continue=" + Uri.encode(tujuan())) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(tombol("Coba lagi") { ulang() }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(tombol("Buka di Chrome") { chrome() }, LinearLayout.LayoutParams(0, -2, 1.3f))
            })
        })
        mulai = System.currentTimeMillis()
        web.loadUrl(tujuan()); h.postDelayed(denyut, 900)
    }

    /** Halaman pertanyaannya kalau titiknya sudah ketemu, kalau belum link aslinya. */
    private fun tujuan(): String = try { JSONObject(mem).optString("url").takeIf { it.isNotEmpty() && boleh(Uri.parse(it)) } } catch (_: Exception) { null } ?: awal

    private fun ulang() { mem = try { JSONObject(mem).apply { remove("kirim") }.toString() } catch (_: Exception) { "" }; mulai = System.currentTimeMillis(); web.loadUrl("about:blank"); web.loadUrl(tujuan()) }

    private val denyut = object : Runnable {
        override fun run() {
            if (usai) return
            val u = Uri.parse(web.url ?: "")
            if (gagal) { gagal = false; info.text = "Tidak bisa memuat Maps. Cek internet, lalu tekan Coba lagi" }
            else if (masuk(u)) { mulai = System.currentTimeMillis(); info.text = "Masuk dengan akun Google kamu. Kalau ditolak, tekan Buka di Chrome" }
            else if (peta(u)) web.evaluateJavascript("($js)(${JSONObject.quote(tanya)},${JSONObject.quote(mem)})") { terima(it) }
            h.postDelayed(this, 900)
        }
    }

    private fun terima(r: String?) {
        if (usai) return
        val o = try { JSONObject(JSONObject("{\"v\":$r}").getString("v")) } catch (_: Exception) { return }
        if (o.has("mem")) mem = o.optString("mem")
        val go = o.optString("go")
        if (go.isNotEmpty() && boleh(Uri.parse(go))) { web.loadUrl(go); return }
        if (o.optBoolean("selesai")) {
            usai = true; hasil = o.apply { remove("mem"); put("id", id) }.toString()
            tutup(); return
        }
        val lama = System.currentTimeMillis() - mulai > 25_000
        info.text = if (lama && o.optString("macet").isNotEmpty()) o.optString("macet") else o.optString("info").ifEmpty { "Membuka Google Maps" }
    }

    /** Akun di Chrome sudah masuk, jadi pertanyaannya cukup ditempel di sana. */
    private fun chrome() {
        try { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(Bridge.LABEL, try { JSONObject(mem).optString("salin").ifEmpty { salin } } catch (_: Exception) { salin })) } catch (_: Exception) {}
        Toast.makeText(this, "Pertanyaan disalin. Tempel di Tanya Maps, lalu salin jawabannya ke kolom lokasi", Toast.LENGTH_LONG).show()
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(tujuan())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(Intent(i).setPackage("com.android.chrome")) } catch (_: Exception) { try { startActivity(i) } catch (_: Exception) {} }
        tutup()
    }

    private fun tutup() {
        usai = true
        // titik yang sudah ketemu tetap dipakai walau pertanyaannya batal
        if (hasil.isEmpty()) try { JSONObject(mem).optJSONObject("k")?.let { hasil = JSONObject().put("id", id).put("k", it).toString() } } catch (_: Exception) {}
        if (!isFinishing) finish()
        if (intent.getBooleanExtra("panel", false)) OverlayService.instance?.lanjut() else MainActivity.js("p10Izin()")
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("mem", mem) }
    override fun onDestroy() { usai = true; h.removeCallbacksAndMessages(null); if (::web.isInitialized) { CookieManager.getInstance().flush(); (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() }; super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (masuk(Uri.parse(web.url ?: "")) && web.canGoBack()) web.goBack() else tutup() }
}
