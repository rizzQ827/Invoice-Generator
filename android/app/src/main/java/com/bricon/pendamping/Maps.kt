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
import android.webkit.WebResourceResponse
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
class MapsMesin(ctx: Context, private val cfg: JSONObject, memLama: String?, private val hemat: Boolean = false, private val kabar: (Kabar) -> Unit) {
    /** jenis: jalan, macet (sudah lama tidak maju), masuk (Google minta login), usai, gagal (tidak bisa memuat), mati (mesin web ditutup Android). */
    class Kabar(val jenis: String, val info: String, val hasil: String = "")
    val awal: String = cfg.optString("url")
    var mem: String = memLama ?: cfg.optString("mem"); private set
    @Volatile private var ringan = hemat
    private val js = cfg.optString("js"); private val tanya = cfg.optString("q")
    private val h = Handler(Looper.getMainLooper())
    private var usai = false; private var gagal = false; private var tik = 0; private var masukTik = 0; private var infoLama = ""
    val web = MapsProses.siap(ctx).let { WebView(ctx) }.apply {
        if (ringan) settings.blockNetworkImage = true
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
            // di belakang layar petanya tidak perlu digambar: potongan peta, foto, dan Street View tidak diunduh supaya hemat memori
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (ringan && !r.isForMainFrame && MapsActivity.berat(r.url)) WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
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

    /** "sudah", "belum", atau kosong kalau tidak terlihat. */
    fun akun(): String = try { JSONObject(mem).optString("akun") } catch (_: Exception) { "" }

    private val denyut = object : Runnable {
        override fun run() {
            if (usai) return
            if (web.isShown) tik++   // waktu saat panel ditutup atau layar mati tidak dihitung
            val u = Uri.parse(web.url ?: "")
            if (gagal) { gagal = false; kabar(Kabar("gagal", "Tidak bisa memuat Maps. Cek internet, lalu tekan Coba lagi")) }
            // akun yang sudah masuk kadang dilewatkan sebentar ke halaman login lalu kembali sendiri: ditunggu dulu 7 detik
            else if (MapsActivity.masuk(u)) { tik = 0; if (!hemat || ++masukTik > 7) kabar(Kabar("masuk", "Masuk dengan akun Google kamu. Kalau ditolak, tekan Buka di Chrome")) }
            // kotak tanyanya tidak muncul juga: mungkin halamannya butuh gambar peta, jadi dimuat ulang secara penuh sekali
            else if (ringan && tik > 16 && !mem.contains("\"kirim\"")) { ringan = false; tik = 0; web.settings.blockNetworkImage = false; web.reload() }
            else if (MapsActivity.peta(u)) { masukTik = 0; web.evaluateJavascript("($js)(${JSONObject.quote(tanya)},${JSONObject.quote(mem)})") { terima(it) } }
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
        val m = o.optString("macet"); val i = o.optString("info"); if (i != infoLama) { infoLama = i; tik = 0 }   // maju ke tahap berikutnya
        kabar(if (tik > 27 && m.isNotEmpty()) Kabar("macet", m) else Kabar("jalan", o.optString("info").ifEmpty { "Membuka Google Maps" }))
    }

    fun buang() {
        usai = true; h.removeCallbacksAndMessages(null)
        try { CookieManager.getInstance().flush(); (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() } catch (_: Exception) {}
    }
}

/**
 * Semua WebView Maps hidup di proses sendiri (:maps), terpisah dari panel dan aplikasi. Google Maps berat: di HP dengan
 * memori pas-pasan Android bisa menutupnya. Karena terpisah, yang tertutup hanya Maps, panel dan tab tidak ikut hilang.
 */
object MapsProses {
    private var sudah = false
    fun siap(ctx: Context) {
        if (sudah) return
        sudah = true
        // dua proses tidak boleh memakai folder data WebView yang sama
        if (Build.VERSION.SDK_INT >= 28 && android.app.Application.getProcessName().endsWith(":maps")) try { WebView.setDataDirectorySuffix("maps") } catch (_: Exception) {}
    }
}

/** Tanya Maps di belakang layar, di proses :maps. Jendelanya kecil, hampir tembus pandang, dan tidak bisa disentuh. */
class MapsService : android.app.Service() {
    companion object { const val MULAI = 1; const val KABAR = 2 }
    private var m: MapsMesin? = null
    private var tunggu = 0
    private val wm get() = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
    private val kotak = android.os.Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(x: android.os.Message) { if (x.what == MULAI) mulai(x.data.getString("cfg") ?: "", x.replyTo) }
    })
    override fun onBind(i: Intent?): android.os.IBinder = kotak.binder
    override fun onDestroy() { bersih(); super.onDestroy() }

    private fun mulai(isi: String, ke: android.os.Messenger?) {
        bersih(); tunggu = 0
        fun kirim(s: String, info: String, hasil: String = "") { try { ke?.send(android.os.Message.obtain(null, KABAR).apply { data = Bundle().apply { putString("s", s); putString("info", info); putString("hasil", hasil) } }) } catch (_: Exception) {} }
        try {
            val x = MapsMesin(this, JSONObject(isi), null, true) { k ->
                when (k.jenis) {
                    "jalan" -> { tunggu = 0; kirim("jalan", k.info) }
                    "macet" -> if (++tunggu > 4) kirim("macet", m?.akun() ?: "", m?.titik() ?: "")
                    "usai" -> kirim("usai", "", k.hasil)
                    "masuk" -> kirim("masuk", "", m?.titik() ?: "")
                    else -> kirim("macet", m?.akun() ?: "", m?.titik() ?: "")
                }
            }
            m = x; x.web.isFocusable = false; x.web.isFocusableInTouchMode = false; x.web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val W = android.view.WindowManager.LayoutParams(480, 900,
                if (Build.VERSION.SDK_INT >= 26) android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") android.view.WindowManager.LayoutParams.TYPE_PHONE,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.TRANSLUCENT)
            W.alpha = 0.01f; W.gravity = Gravity.TOP or Gravity.START
            wm.addView(x.web, W); x.mulai()
        } catch (_: Throwable) { kirim("macet", "") }
    }
    private fun bersih() { val x = m ?: return; m = null; try { wm.removeViewImmediate(x.web) } catch (_: Exception) {}; x.buang() }
}

/** Sisi panel: menyuruh proses :maps, menyimpan kemajuannya, dan tetap selamat kalau proses itu mati. */
object MapsDiam {
    private val h = Handler(Looper.getMainLooper())
    private var sambung: android.content.ServiceConnection? = null
    private var app: Context? = null
    @Volatile private var keadaan = ""
    fun baca(): String = keadaan
    fun bisa(ctx: Context) = android.provider.Settings.canDrawOverlays(ctx)
    private fun tulis(s: String, info: String) { keadaan = JSONObject().put("s", s).put("info", info).toString() }
    private val habis = Runnable { selesai("macet", "") }

    fun mulai(ctx: Context, isi: String) {
        batal()
        val o = try { JSONObject(isi) } catch (_: Exception) { return }
        if (!MapsActivity.boleh(Uri.parse(o.optString("url")))) { tulis("macet", ""); return }
        MapsActivity.ambil(); tulis("jalan", "Membuka Google Maps")
        app = ctx.applicationContext; hubung(isi); h.postDelayed(habis, 170_000)
    }

    private fun hubung(isi: String) {
        val c = app ?: return
        val balas = android.os.Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(x: android.os.Message) { if (x.what == MapsService.KABAR && sambung != null) terima(x.data.getString("s") ?: "", x.data.getString("info") ?: "", x.data.getString("hasil") ?: "") }
        })
        val k = object : android.content.ServiceConnection {
            override fun onServiceConnected(n: android.content.ComponentName, b: android.os.IBinder) {
                if (sambung !== this) return
                try { android.os.Messenger(b).send(android.os.Message.obtain(null, MapsService.MULAI).apply { data = Bundle().apply { putString("cfg", isi) }; replyTo = balas }) } catch (_: Exception) { selesai("macet", "") }
            }
            // proses Maps mati: panel tetap ada, dan tidak dicoba terus-menerus
            override fun onServiceDisconnected(n: android.content.ComponentName) { if (sambung === this) selesai("macet", "") }
        }
        sambung = k
        val ok = try { c.bindService(Intent(c, MapsService::class.java), k, Context.BIND_AUTO_CREATE) } catch (_: Exception) { false }
        if (!ok) selesai("macet", "")
    }

    fun terima(s: String, info: String, hasil: String) { if (s == "jalan") tulis("jalan", info) else selesai(s, hasil, info) }
    private fun selesai(s: String, hasil: String, info: String = "") { if (hasil.isNotEmpty()) MapsActivity.simpan(hasil); lepas(); tulis(s, info) }
    private fun lepas() { h.removeCallbacks(habis); sambung?.let { k -> sambung = null; try { app?.unbindService(k) } catch (_: Exception) {} } }
    fun batal() { lepas(); keadaan = "" }
    /** WhatsApp ditinggalkan: jendela Maps ikut dilepas saat itu juga, dilanjutkan web app saat panel tampil lagi. */
    fun pergi() { if (sambung != null) selesai("jeda", "") }
}

/** Hasil dari layar Maps (proses :maps) diterima di proses aplikasi. */
class MapsReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        i.getStringExtra("hasil")?.takeIf { it.isNotEmpty() }?.let { MapsActivity.simpan(it) }
        if (i.getBooleanExtra("panel", false)) OverlayService.instance?.lanjut() else MainActivity.js("p10Izin()")
    }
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
        fun berat(u: Uri): Boolean { val h = u.host ?: ""; val p = u.path ?: ""; return p.startsWith("/maps/vt") || p.startsWith("/kh/") || h.startsWith("khms") || h.startsWith("streetviewpixels") || Regex("^lh\\d\\.").containsMatchIn(h) }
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
        sendBroadcast(Intent(this, MapsReceiver::class.java).putExtra("hasil", ambil()).putExtra("panel", intent.getBooleanExtra("panel", false)).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); m?.let { o.putString("mem", it.mem) } }
    override fun onDestroy() { m?.buang(); m = null; super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { val w = m?.web; if (w != null && w.canGoBack() && (masuk(Uri.parse(w.url ?: "")) || !intent.getStringExtra("cfg").orEmpty().contains("\"k\""))) w.goBack() else tutup() }
}
