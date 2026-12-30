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
 * Mesin Tanya Maps: satu WebView yang menjalankan naskah dari web app di halaman Google Maps.
 * Dipakai di dua tempat: di belakang kartu (MapsDiam) dan di layar yang terlihat (MapsActivity).
 * Hanya jalan saat pengguna menekan Cek, satu pertanyaan per lokasi. Naskah tidak pernah dijalankan di halaman login,
 * jembatan AndroidBridge tidak dipasang di sini, dan mesin webnya tetap menyebut diri WebView.
 */
@SuppressLint("SetJavaScriptEnabled")
class MapsMesin(ctx: Context, private val cfg: JSONObject, memLama: String?, private val kabar: (Kabar) -> Unit) {
    /** jenis: jalan, macet (sudah lama tidak maju), masuk (Google minta login), usai, gagal (tidak bisa memuat), mati (mesin web ditutup Android). */
    class Kabar(val jenis: String, val info: String, val hasil: String = "")
    val awal: String = cfg.optString("url")
    var mem: String = memLama ?: cfg.optString("mem"); private set
    private val js = cfg.optString("js"); private val tanya = cfg.optString("q")
    private val h = Handler(Looper.getMainLooper())
    private var usai = false; private var gagal = false; private var tik = 0
    val web = WebView(ctx).apply {
        settings.javaScriptEnabled = true; settings.domStorageEnabled = true
        settings.useWideViewPort = true; settings.loadWithOverviewMode = true
        settings.builtInZoomControls = true; settings.displayZoomControls = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.userAgentString = MapsActivity.ua(settings.userAgentString)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (MapsActivity.boleh(r.url)) return false
                MapsActivity.webnya(r.url.toString())?.let { v.loadUrl(it) }
                return true
            }
            override fun onPageFinished(v: WebView, u: String) { CookieManager.getInstance().flush() }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceError) { if (r.isForMainFrame) gagal = true }
            override fun onRenderProcessGone(v: WebView, x: RenderProcessGoneDetail): Boolean { if (!usai) { usai = true; kabar(Kabar("mati", "")) }; return true }
        }
    }

    fun mulai() { tik = 0; web.loadUrl(tujuan()); h.removeCallbacks(denyut); h.postDelayed(denyut, 900) }
    /** Halaman pertanyaannya kalau titiknya sudah ketemu, kalau belum link aslinya. */
    fun tujuan(): String = try { JSONObject(mem).optString("url").takeIf { it.isNotEmpty() && MapsActivity.boleh(Uri.parse(it)) } } catch (_: Exception) { null } ?: awal
    fun ulang() { mem = try { JSONObject(mem).apply { remove("kirim") }.toString() } catch (_: Exception) { "" }; web.loadUrl("about:blank"); mulai() }
    fun buka(u: String) { tik = 0; web.loadUrl(u) }
    /** Titik yang sudah ketemu, tetap berguna walau pertanyaannya tidak terjawab. */
    fun titik(): String = try { JSONObject(mem).optJSONObject("k")?.let { JSONObject().put("id", cfg.optString("id")).put("k", it).toString() } } catch (_: Exception) { null } ?: ""

    private val denyut = object : Runnable {
        override fun run() {
            if (usai) return
            if (web.isShown) tik++   // waktu saat panel ditutup atau layar mati tidak dihitung
            val u = Uri.parse(web.url ?: "")
            if (gagal) { gagal = false; kabar(Kabar("gagal", "Tidak bisa memuat Maps. Cek internet, lalu tekan Coba lagi")) }
            else if (MapsActivity.masuk(u)) { tik = 0; kabar(Kabar("masuk", "Masuk dengan akun Google kamu. Kalau ditolak, tekan Buka di Chrome")) }
            else if (MapsActivity.peta(u)) web.evaluateJavascript("($js)(${JSONObject.quote(tanya)},${JSONObject.quote(mem)})") { terima(it) }
            else if (tik > 27) kabar(Kabar("macet", "Google menampilkan halaman lain. Selesaikan dulu di sini"))
            if (!usai) h.postDelayed(this, 900)
        }
    }

    fun terima(r: String?) {
        if (usai) return
        val o = try { JSONObject(JSONObject("{\"v\":$r}").getString("v")) } catch (_: Exception) { return }
        if (o.has("mem")) mem = o.optString("mem")
        val go = o.optString("go")
        if (go.isNotEmpty() && MapsActivity.boleh(Uri.parse(go))) { web.loadUrl(go); return }
        if (o.optBoolean("selesai")) { usai = true; kabar(Kabar("usai", "", o.apply { remove("mem"); put("id", cfg.optString("id")) }.toString())); return }
        val m = o.optString("macet")
        kabar(if (tik > 27 && m.isNotEmpty()) Kabar("macet", m) else Kabar("jalan", o.optString("info").ifEmpty { "Membuka Google Maps" }))
    }

    fun buang() {
        usai = true; h.removeCallbacksAndMessages(null)
        try { CookieManager.getInstance().flush(); (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() } catch (_: Exception) {}
    }
}

/** Tanya Maps di belakang kartu: layarnya dipasang di bawah halaman aplikasi, jadi pengguna tetap melihat kartunya. */
object MapsDiam {
    private var m: MapsMesin? = null
    private var tunggu = 0
    @Volatile private var keadaan = ""
    fun baca(): String = keadaan
    private fun tulis(s: String, info: String) { keadaan = JSONObject().put("s", s).put("info", info).toString() }

    fun mulai(ctx: Context, induk: android.view.ViewGroup?, isi: String) {
        batal()
        val o = try { JSONObject(isi) } catch (_: Exception) { return }
        if (induk == null || !MapsActivity.boleh(Uri.parse(o.optString("url")))) { tulis("macet", ""); return }
        MapsActivity.ambil(); tulis("jalan", "Membuka Google Maps"); tunggu = 0
        val x = MapsMesin(ctx, o, null) { k -> terima(k) }
        m = x
        // tidak boleh merebut fokus, keyboard, atau pembaca layar dari kartunya
        x.web.isFocusable = false; x.web.isFocusableInTouchMode = false; x.web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        induk.addView(x.web, 0, android.view.ViewGroup.LayoutParams(-1, -1)); x.mulai()
    }

    private fun terima(k: MapsMesin.Kabar) {
        when (k.jenis) {
            "jalan" -> { tunggu = 0; tulis("jalan", k.info) }
            // sudah lama macet: diberi 15 detik lagi, karena jawabannya kadang datang terlambat
            "macet" -> if (++tunggu > 16) selesai("macet", m?.titik() ?: "")
            "usai" -> selesai("usai", k.hasil)
            "masuk" -> selesai("masuk", m?.titik() ?: "")
            else -> selesai("macet", m?.titik() ?: "")
        }
    }
    private fun selesai(s: String, hasil: String) {
        val x = m; m = null
        if (hasil.isNotEmpty()) MapsActivity.simpan(hasil)
        tulis(s, ""); Handler(Looper.getMainLooper()).post { x?.buang() }
    }
    fun batal() { m?.buang(); m = null; keadaan = "" }
}

/** Layar Maps yang terlihat, tetap di dalam aplikasi: untuk login (diketik sendiri), melihat satelit, atau membereskan Tanya Maps yang macet. */
class MapsActivity : Activity() {
    companion object {
        @Volatile private var hasil = ""
        /** Dibaca sekali oleh halaman web, lalu dikosongkan. */
        @Synchronized fun simpan(h: String) { hasil = h }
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

    private var m: MapsMesin? = null
    private lateinit var info: TextView
    private var salin = ""; private var sudah = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val o = try { JSONObject(intent.getStringExtra("cfg") ?: "") } catch (_: Exception) { finish(); return }
        salin = o.optString("salin")
        if (!boleh(Uri.parse(o.optString("url")))) { finish(); return }
        window.statusBarColor = Web.PAPER; window.navigationBarColor = Web.PAPER
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        val d = { v: Float -> Web.dp(this, v) }
        fun tombol(t: String, f: () -> Unit) = TextView(this).apply {
            text = t; textSize = 14f; setTextColor(Web.INK); gravity = Gravity.CENTER; minHeight = d(48f); setPadding(d(6f), 0, d(6f), 0); isClickable = true; isFocusable = true
            setOnClickListener { f() }
        }
        info = TextView(this).apply { textSize = 14f; setTextColor(Web.INK); setPadding(d(16f), d(8f), 0, d(8f)); text = "Membuka Google Maps"; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val x = MapsMesin(this, o, b?.getString("mem")) { k ->
            when (k.jenis) { "usai" -> { simpan(k.hasil); tutup() }; "mati" -> tutup(); else -> info.text = k.info }
        }
        m = x
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Web.PAPER); fitsSystemWindows = true
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = d(56f)
                addView(info, LinearLayout.LayoutParams(0, -2, 1f)); addView(tombol("Tutup") { tutup() }, LinearLayout.LayoutParams(d(80f), -2))
            })
            addView(FrameLayout(context).apply { addView(x.web, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(context).apply {
                if (!o.optBoolean("lihat")) {
                    addView(tombol("Masuk akun") { x.buka("https://accounts.google.com/ServiceLogin?continue=" + Uri.encode(if (masuk(Uri.parse(x.awal))) "https://www.google.com/maps?hl=id" else x.tujuan())) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(tombol("Coba lagi") { x.ulang() }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(tombol("Buka di Chrome") { chrome() }, LinearLayout.LayoutParams(0, -2, 1.3f))
                }
            })
        })
        x.mulai()
    }

    /** Akun di Chrome sudah masuk, jadi pertanyaannya cukup ditempel di sana. */
    private fun chrome() {
        try { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(Bridge.LABEL, try { JSONObject(m!!.mem).optString("salin").ifEmpty { salin } } catch (_: Exception) { salin })) } catch (_: Exception) {}
        Toast.makeText(this, "Pertanyaan disalin. Tempel di Tanya Maps, lalu salin jawabannya ke kolom lokasi", Toast.LENGTH_LONG).show()
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(m?.tujuan() ?: "https://www.google.com/maps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(Intent(i).setPackage("com.android.chrome")) } catch (_: Exception) { try { startActivity(i) } catch (_: Exception) {} }
        tutup()
    }

    private fun tutup() {
        if (sudah) return
        sudah = true
        // titik yang sudah ketemu tetap dipakai walau pertanyaannya batal
        if (hasil.isEmpty()) m?.titik()?.takeIf { it.isNotEmpty() }?.let { simpan(it) }
        if (!isFinishing) finish()
        if (intent.getBooleanExtra("panel", false)) OverlayService.instance?.lanjut() else MainActivity.js("p10Izin()")
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); m?.let { o.putString("mem", it.mem) } }
    override fun onDestroy() { m?.buang(); m = null; super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { val w = m?.web; if (w != null && w.canGoBack() && (masuk(Uri.parse(w.url ?: "")) || !intent.getStringExtra("cfg").orEmpty().contains("\"k\""))) w.goBack() else tutup() }
}
