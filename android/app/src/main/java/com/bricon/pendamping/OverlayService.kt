package com.bricon.pendamping

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Insets
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs

/**
 * Tab gepeng di tepi layar (di atas WhatsApp) + panel pendamping.
 * Tidak mengirim apa pun sendiri: semua teks dibuka di WA, kamu yang menekan kirim.
 */
class OverlayService : Service() {
    companion object {
        // ukuran tab dalam dp, hasil penyetelan Reyhan
        private const val TAB_L = 14f
        private const val TAB_T = 95f
        private const val TAB_MIRING = .33f
        private const val TAB_CAIR = .65f
        private const val TAB_IKON = 15f
        /** Nomor lawan chat yang sedang terbuka, kalau chat itu dibuka lewat tombol di aplikasi ini. */
        @Volatile var aktif = ""
        private var aktifTeks = false
        private var aktifAt = 0L
        private var tuju = ""; private var tujuTeks = false; private var tujuAt = 0L
        fun menuju(url: String) {
            val p = Regex("^https://wa\\.me/(\\d{9,15})").find(url)?.groupValues?.get(1) ?: return
            tuju = "+$p"; tujuTeks = url.contains("text="); tujuAt = System.currentTimeMillis()
        }

        const val ACT_STOP = "stop"
        const val ACT_REFRESH = "refresh"
        @Volatile var running = false
        @Volatile var instance: OverlayService? = null
        fun start(ctx: Context) {
            if (!Settings.canDrawOverlays(ctx)) return
            val i = Intent(ctx, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }

    private lateinit var wm: WindowManager
    private var tab: TabView? = null
    private var tabLp: WindowManager.LayoutParams? = null
    private var panelRoot: FrameLayout? = null
    private var panelCard: LinearLayout? = null
    private var panelWeb: WebView? = null
    private var panelShown = false
    private var gest = JSONObject()
    private var side = "kanan"

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Mati.pasang(this)
        running = true
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        goForeground()
        readPrefs()
        refreshVisibility()
        handler.post(poller)
        // tombol Home / layar aplikasi terakhir ditekan → panel langsung hilang
        val f = IntentFilter(@Suppress("DEPRECATION") Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(homeRx, f, Context.RECEIVER_EXPORTED) else registerReceiver(homeRx, f)
        } catch (_: Exception) {}
    }

    private val homeRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val why = i.getStringExtra("reason") ?: return
            if (why == "homekey" || why == "recentapps" || why == "fs_gesture") { hideBubbles(); lepasSaran(); hidePanel(true) }
        }
    }

    /** WhatsApp ditinggalkan: panel dan tab dilepas saat itu juga. */
    fun leftWa() { handler.post { MapsDiam.pergi(); lepasSaran(); hidePanel(true); refreshVisibility() } }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACT_STOP -> {
                Web.prefs(this).edit().putBoolean("overlay", false).apply()
                stopSelf(); return START_NOT_STICKY
            }
            ACT_REFRESH -> { readPrefs(); removeTab(); refreshVisibility() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(homeRx) } catch (_: Exception) {}
        hideBubbles()
        lepasSaran()
        removeTab()
        panelRoot?.let { if (panelShown) try { wm.removeView(it) } catch (_: Exception) {} }
        panelWeb?.destroy()
        super.onDestroy()
    }

    private fun goForeground() {
        Reminders.channel(this, "tab", "Tab melayang", NotificationManager.IMPORTANCE_MIN)
        val stop = PendingIntent.getService(this, 3, Intent(this, OverlayService::class.java).setAction(ACT_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java).putExtra("tab", "wa"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "tab") else Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_stat).setContentTitle("Floating Panel aktif")
            .setContentText("Muncul hanya di room chat pribadi. Ketuk tab = menu, tahan = 5 alat")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Matikan", stop).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(11, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(11, n)
    }

    private var slideAct = "harga"
    private var bubbles = listOf("harga", "hitung", "fu", "bima", "invoice")
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var bubbleView: BubbleView? = null

    private fun readPrefs() {
        try {
            val o = JSONObject(Web.prefs(this).getString("gest", "{}") ?: "{}")
            gest = o.optJSONObject("gest") ?: JSONObject()
            side = o.optString("side", "kanan")
            slideAct = gest.optString("geser", "harga")
            val b = gest.optJSONArray("bubble")
            if (b != null && b.length() > 0) bubbles = (0 until minOf(5, b.length())).map { b.optString(it) }.filter { it.isNotEmpty() }
        } catch (_: Exception) {}
    }

    private val ovType get() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    // ─── deteksi WhatsApp di layar (tanpa aksesibilitas: Akses penggunaan) ───
    private val poller = object : Runnable {
        override fun run() {
            if (!running) return
            if (!WaWatch.on && FgApp.granted(this@OverlayService)) {
                val ganti = FgApp.poll(this@OverlayService); val baru = cekAktif()
                if (Layar.on && FgApp.info && FgApp.infoAt != infoAt) { infoAt = FgApp.infoAt; val n = WaWatch.lastChat; if (n.isNotEmpty() && Kontak.nomor(this@OverlayService, n).isEmpty()) Layar.info(this@OverlayService, n) }
                if (ganti || baru) { if (FgApp.inWa) { refreshVisibility(); saranNotif() } else leftWa() }
            }
            handler.postDelayed(this, if (panelShown) 350L else if (FgApp.inWa) 500L else 1300L)
        }
    }

    /** Chat yang dibuka dari tombol di aplikasi ini diingat selama room chat itu masih terbuka. */
    private fun cekAktif(): Boolean {
        val lama = aktif; val at = FgApp.masukAt
        if (tuju.isNotEmpty() && System.currentTimeMillis() - tujuAt > 25_000) tuju = ""
        when {
            !FgApp.ruang -> { aktif = ""; Layar.keluar() }
            tuju.isNotEmpty() && at >= tujuAt - 300 -> { aktif = tuju; aktifTeks = tujuTeks; aktifAt = at; tuju = ""; Layar.tentu(at, aktif) }
            aktif.isNotEmpty() && aktifAt == at -> {}
            Layar.on -> if (Layar.untuk != at) { aktif = ""; Layar.mulai(this, at) } else if (Layar.selesai) { aktif = Layar.judul; aktifTeks = false; aktifAt = at }
            else -> aktif = ""
        }
        return lama != aktif
    }
    private var infoAt = 0L

    /** Nama di atas room chat sudah terbaca, atau ternyata grup. */
    fun layarSiap() { handler.post { if (running) { cekAktif(); refreshVisibility(); saranNotif() } } }

    // ─── TAB GEPENG ───
    private fun addTab() {
        if (tab != null) return
        val lp = WindowManager.LayoutParams(Web.dp(this, 24f), Web.dp(this, TAB_T + 2f), ovType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or (if (side == "kiri") Gravity.START else Gravity.END)
        lp.x = 0
        // tempat awal pilihan Reyhan: tengah tab di 28% tinggi layar. Setelah digeser, tempat barunya yang diingat.
        lp.y = batasY(Web.prefs(this).getInt("tab_y2", (resources.displayMetrics.heightPixels * 0.28f).toInt() - Web.dp(this, TAB_T / 2 + 1f)))
        val v = TabView(this, side == "kiri")
        tab = v; tabLp = lp
        v.translationX = v.luar
        try { wm.addView(v, lp) } catch (_: Exception) { tab = null; return }
        v.animate().translationX(0f).setDuration(260).setInterpolator(android.view.animation.PathInterpolator(.2f, .8f, .2f, 1f)).start()
    }

    /** Tab tidak bisa hilang ke bawah layar. */
    private fun batasY(y: Int): Int = y.coerceIn(0, maxOf(0, resources.displayMetrics.heightPixels - Web.dp(this, 150f)))

    private fun shouldShow(): Boolean = when {
        WaWatch.on -> WaWatch.ruang
        FgApp.granted(this) -> FgApp.ruang && Layar.boleh(FgApp.masukAt)
        // tanpa satu izin pun layar yang terbuka tidak bisa diketahui, jadi tab tidak ditampilkan di sembarang tempat
        else -> false
    }

    /** Tab hanya ada di layar saat room chat WhatsApp / WA Bisnis terbuka. Di luar itu, tab benar-benar dilepas (aman untuk apk bank). */
    fun refreshVisibility() {
        handler.post {
            if (panelShown) removeTab(true)   // selama panel terbuka tabnya menepi
            else if (shouldShow()) { if (tab == null) addTab() else tab?.invalidate() }
            else { hideBubbles(); removeTab(); lepasSaran() }
        }
    }

    fun onChat(t: String) {
        tab?.post { tab?.invalidate() }
        handler.post { jadwalSaran(t) }
        if (panelShown) panelWeb?.post { panelWeb?.evaluateJavascript("try{pwMiniChat(" + JSONObject.quote(t) + ")}catch(e){}", null) }
    }

    fun onNotif() {
        handler.post {
            tab?.invalidate()
            if (WaWatch.on) { if (saranV?.s?.kunci?.startsWith("n:") == true) jadwalSaran(WaWatch.chat) } else if (saranV?.s?.kunci?.startsWith("n:") == true) saranNotif()
            if (panelShown) panelWeb?.evaluateJavascript("try{pwMiniRecent()}catch(e){}", null)
        }
    }

    // ─── SARAN DI ATAS ROOM CHAT ───
    private var saranV: SaranView? = null
    private var saranJudul = ""
    private var saranTutup = ""
    private var saranTutupAt = 0L
    private val saranCari = Runnable {
        val t = saranJudul; if (t.isEmpty()) return@Runnable
        Thread {
            val s = try { Saran.cari(this, t) } catch (_: Exception) { null }
            handler.post { if (running && saranJudul == t) tandai(s != null); if (running && saranJudul == t && !panelShown) { if (s == null) lepasSaran() else tampilSaran(s) } }
        }.start()
    }
    /** Orang di chat ini punya langkah berikutnya: titik hijau di tab. */
    private var langkah = false
    private fun tandai(v: Boolean) { if (langkah != v) { langkah = v; tab?.invalidate() } }
    /** Setelah panel ditutup langkahnya bisa sudah beres. Hanya titiknya yang diperiksa ulang, kartu saran tidak dimunculkan lagi. */
    private val cekLangkah = Runnable {
        val t = saranJudul; if (t.isEmpty()) { tandai(false); return@Runnable }
        Thread {
            val ada = try { Saran.cari(this, t) != null } catch (_: Exception) { false }
            handler.post { if (running && saranJudul == t) tandai(ada) }
        }.start()
    }
    private val saranHabis = Runnable { tutupSaran() }

    private fun jadwalSaran(judul: String) {
        handler.removeCallbacks(saranCari)
        if (judul != saranJudul) { lepasSaran(); tandai(false) }
        saranJudul = judul
        if (judul.isNotEmpty() && !panelShown) handler.postDelayed(saranCari, 300)
    }

    /** Tanpa aksesibilitas nama di chat tidak terbaca. Yang dipakai: pengirim notifikasi yang baru saja masuk. */
    private fun saranNotif() {
        if (WaWatch.on) return
        if (!FgApp.ruang || !Layar.boleh(FgApp.masukAt)) { jadwalSaran(""); return }
        // chat yang dibuka lewat tombol di aplikasi ini: nomornya sudah pasti. Kalau sambil membawa teks, jangan diganggu kartu.
        if (aktif.isNotEmpty()) { jadwalSaran(if (aktifTeks) "" else aktif); return }
        val n = if (FgApp.ruang) WaNotif.latest(this, 3) else null
        jadwalSaran(n?.optString("title") ?: "")
    }

    private fun tampilSaran(s: Saran.Isi) {
        val lama = saranV
        if (lama != null && lama.s.kunci == s.kunci && lama.s.jenis == s.jenis && lama.s.aksi == s.aksi) return
        // baru saja ditutup atau sudah habis waktunya di chat yang sama: jangan muncul berulang
        if (lama == null && s.kunci == saranTutup && System.currentTimeMillis() - saranTutupAt < 120_000) return
        lepasSaran()
        val v = SaranView(this, s, { a -> tutupSaran(); buzz(); showPanel(a) }, { keKiri ->
            Saran.abaikan(this, s.kunci, keKiri && s.jenis == "baru"); tutupSaran(); tandai(false)
            if (keKiri && s.jenis == "baru") try { android.widget.Toast.makeText(this, "Tidak akan ditanya lagi untuk orang ini", android.widget.Toast.LENGTH_SHORT).show() } catch (_: Exception) {}
        })
        val sb = resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) resources.getDimensionPixelSize(it) else Web.dp(this, 24f) }
        val lebar = resources.displayMetrics.widthPixels
        val lp = WindowManager.LayoutParams(minOf(lebar, Web.dp(this, 460f)), -2, ovType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = sb + Web.dp(this, 58f)   // tepat di bawah nama lawan chat
        try { wm.addView(v, lp) } catch (_: Exception) { return }
        saranV = v; v.muncul()
        handler.postDelayed(saranHabis, 15_000)
        siapkanPanel()
    }

    /** Selesai dipakai, digeser, atau waktunya habis. */
    private fun tutupSaran() { saranV?.let { saranTutup = it.s.kunci; saranTutupAt = System.currentTimeMillis() }; lepasSaran() }

    private fun lepasSaran() {
        handler.removeCallbacks(saranHabis)
        saranV?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        saranV = null
    }

    /** Panel dimuat lebih dulu di belakang layar, supaya form langsung terbuka begitu tombolnya ditekan. */
    private fun siapkanPanel() { handler.postDelayed({ if (running && panelRoot == null && saranV != null) buildPanel("menu") }, 700) }

    /** Tab yang sedang bergerak keluar layar. */
    private var tabKeluar: TabView? = null
    private fun removeTab(halus: Boolean = false) {
        val v = tab; tab = null
        if (halus) {
            if (v == null) return
            buangKeluar(); tabKeluar = v
            v.animate().translationX(v.luar).setDuration(200).setInterpolator(android.view.animation.PathInterpolator(.4f, 0f, 1f, 1f))
                .withEndAction { if (tabKeluar === v) buangKeluar() }.start()
            return
        }
        // WhatsApp ditinggalkan: dilepas saat itu juga, tanpa menunggu animasi
        buangKeluar()
        v?.let { it.animate().cancel(); try { wm.removeView(it) } catch (_: Exception) {} }
    }
    private fun buangKeluar() { val v = tabKeluar ?: return; tabKeluar = null; v.animate().cancel(); try { wm.removeView(v) } catch (_: Exception) {} }

    private fun buzz(ms: Long = 18) {
        try {
            @Suppress("DEPRECATION") val vb = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) vb.vibrate(VibrationEffect.createOneShot(ms, 120)) else @Suppress("DEPRECATION") vb.vibrate(ms)
        } catch (_: Exception) {}
    }

    private fun doAct(a: String) {
        if (a == "none" || a.isEmpty()) return
        buzz()
        showPanel(a)
    }

    // ─── 5 BUBBLE (tahan tab) ───
    private val LBL = mapOf("harga" to "Harga", "hitung" to "Hitung", "panel" to "Panel", "fu" to "Follow up",
        "bima" to "Pak Bima", "invoice" to "Invoice", "balas" to "Balas", "data" to "Data", "kartu" to "Kartu", "menu" to "Menu")

    /** Ikon garis sederhana (grid 24×24), sama dengan ikon di web app. */
    private fun iconPath(k: String): Path {
        val p = Path()
        fun poly(vararg v: Float, close: Boolean = true) { p.moveTo(v[0], v[1]); var i = 2; while (i < v.size) { p.lineTo(v[i], v[i + 1]); i += 2 }; if (close) p.close() }
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) { p.moveTo(x1, y1); p.lineTo(x2, y2) }
        when (k) {
            "harga" -> { poly(3f, 12f, 3f, 4f, 12f, 4f, 21f, 13f, 12f, 22f); p.addCircle(7.5f, 8f, 1.5f, Path.Direction.CW) }
            "hitung" -> { p.addRoundRect(RectF(5f, 2.5f, 19f, 21.5f), 2f, 2f, Path.Direction.CW); line(8f, 6.5f, 16f, 6.5f); for (y in listOf(11f, 15f)) for (x in listOf(8f, 12f, 16f)) p.addCircle(x, y, .6f, Path.Direction.CW); line(8f, 18.5f, 16f, 18.5f) }
            "panel" -> { poly(3f, 17f, 17f, 3f, 21f, 7f, 7f, 21f); line(7f, 13f, 9f, 15f); line(10f, 10f, 12f, 12f); line(13f, 7f, 15f, 9f) }
            "fu", "balas" -> { poly(4f, 5f, 20f, 5f, 20f, 16f, 9f, 16f, 4f, 20f); line(8f, 9f, 16f, 9f); line(8f, 12f, 13f, 12f) }
            "bima" -> { poly(3f, 21f, 3f, 10f, 9f, 13f, 9f, 9f, 15f, 12f, 15f, 4f, 21f, 4f, 21f, 21f); line(7f, 17f, 9f, 17f); line(13f, 17f, 15f, 17f) }
            "invoice" -> { poly(6f, 2.5f, 14f, 2.5f, 18f, 6.5f, 18f, 21.5f, 6f, 21.5f); poly(14f, 2.5f, 14f, 7f, 18f, 7f, close = false); line(9f, 12f, 15f, 12f); line(9f, 16f, 15f, 16f) }
            "data" -> { poly(4f, 20f, 8f, 20f, 19f, 9f, 15f, 5f, 4f, 16f); line(14f, 6f, 18f, 10f) }
            "kartu" -> { p.addRoundRect(RectF(3.5f, 3.5f, 20.5f, 20.5f), 3f, 3f, Path.Direction.CW); poly(9f, 11.5f, 11.5f, 14f, 16f, 9f, close = false) }
            else -> { line(5f, 7f, 19f, 7f); line(5f, 12f, 19f, 12f); line(5f, 17f, 19f, 17f) }
        }
        return p
    }

    private fun showBubbles(cx: Float, cy: Float, left: Boolean) {
        if (bubbleView != null) return
        val v = BubbleView(this, cx, cy, left)
        val lp = WindowManager.LayoutParams(-1, -1, ovType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START
        try { wm.addView(v, lp); bubbleView = v } catch (_: Exception) {}
        buzz(28)
    }

    private fun hideBubbles() {
        bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubbleView = null
    }

    /** Bubble tetap terbuka (bisa diketuk) kalau jari dilepas tanpa digeser. */
    private fun bubblesTappable() {
        val v = bubbleView ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
        v.tappable = true
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    inner class BubbleView(ctx: Context, private val tcx: Float, private val tcy: Float, private val left: Boolean) : View(ctx) {
        var tappable = false
        var hot = -1
        private val rad = Web.dp(ctx, 31f).toFloat()
        private val pIc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val icons = HashMap<String, Path>()
        private val ring = Web.dp(ctx, 112f).toFloat()
        private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Web.INK }
        private val pHot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Web.RED }
        private val pScrim = Paint().apply { color = 0x55141416 }
        private val pTx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; textSize = Web.dp(ctx, 10f).toFloat(); isFakeBoldText = true }
        private val loc = IntArray(2)
        private val pts = ArrayList<Pair<Float, Float>>()

        private fun layout() {
            getLocationOnScreen(loc)
            pts.clear()
            val n = bubbles.size
            val cx = tcx - loc[0]; val cy = (tcy - loc[1]).coerceIn(ring + rad, height - ring - rad)
            for (i in 0 until n) {
                val ang = Math.toRadians(-70.0 + 140.0 * i / maxOf(1, n - 1))
                val dx = (ring * Math.cos(ang)).toFloat() * (if (left) 1 else -1)
                val dy = (ring * Math.sin(ang)).toFloat()
                pts.add((cx + dx) to (cy + dy))
            }
        }

        fun hitRaw(rx: Float, ry: Float): Int {
            if (pts.isEmpty()) layout()
            val x = rx - loc[0]; val y = ry - loc[1]
            var best = -1; var bd = Float.MAX_VALUE
            pts.forEachIndexed { i, p ->
                val d = Math.hypot((p.first - x).toDouble(), (p.second - y).toDouble()).toFloat()
                if (d < rad * 1.45f && d < bd) { bd = d; best = i }
            }
            return best
        }

        fun markHot(i: Int) { if (i != hot) { hot = i; if (i >= 0) buzz(10); invalidate() } }

        override fun onDraw(c: Canvas) {
            layout()
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), pScrim)
            pts.forEachIndexed { i, p ->
                val r = if (i == hot) rad * 1.18f else rad
                c.drawCircle(p.first, p.second, r, if (i == hot) pHot else pBg)
                val k = bubbles[i]
                val ip = icons.getOrPut(k) { iconPath(k) }
                val s = Web.dp(context, 22f) / 24f
                pIc.strokeWidth = 2f
                c.save(); c.translate(p.first - 12f * s, p.second - Web.dp(context, 7f) - 12f * s); c.scale(s, s); c.drawPath(ip, pIc); c.restore()
                c.drawText(LBL[k] ?: k, p.first, p.second + Web.dp(context, 17f), pTx)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!tappable) return false
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val i = hitRaw(e.rawX, e.rawY)
                hideBubbles()
                if (i >= 0) doAct(bubbles[i])
            }
            return true
        }
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    inner class TabView(ctx: Context, private val left: Boolean) : View(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        /** Jarak geser sampai tab sepenuhnya di luar layar. */
        val luar = (if (left) -26f else 26f) * dp
        private val pInk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Web.INK; setShadowLayer(3 * dp, 0f, dp, 0x44000000) }
        private val pIkon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.3f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val pTitik = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ikon = iconPath("invoice")
        private val path = Path()
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var downX = 0f; private var downY = 0f; private var startY = 0
        /** 0 = belum, 1 = geser atas/bawah (pindah), 2 = geser ke tengah, 3 = bubble */
        private var mode = 0
        private val longPress = Runnable {
            if (mode == 0) {
                mode = 3
                val l = IntArray(2); getLocationOnScreen(l)
                showBubbles(l[0] + width / 2f, l[1] + height / 2f, left)
            }
        }
        init { setLayerType(LAYER_TYPE_SOFTWARE, null); contentDescription = "Floating Panel" }

        /**
         * Trapesium cair pilihan Reyhan (30 Des 2026). Kedua sisi miringnya kurva S: rata di pinggir layar,
         * lalu rata lagi di sisi dalam. Selalu hitam. Angkanya ada di TAB_*.
         */
        override fun onDraw(c: Canvas) {
            val w = TAB_L * dp; val h = TAB_T * dp; val y = (height - h) / 2
            val a = h * TAB_MIRING; val k = a * TAB_CAIR
            // digambar untuk sisi kanan, lalu dicerminkan kalau tabnya di kiri
            fun x(v: Float) = if (left) w - v else width - w + v
            path.reset()
            path.moveTo(x(w + 2 * dp), y); path.lineTo(x(w), y)
            path.cubicTo(x(w), y + k, x(0f), y + a - k, x(0f), y + a)
            path.lineTo(x(0f), y + h - a)
            path.cubicTo(x(0f), y + h - a + k, x(w), y + h - k, x(w), y + h)
            path.lineTo(x(w + 2 * dp), y + h); path.close()
            c.drawPath(path, pInk)
            val z = TAB_IKON * dp; val geser = minOf(1.5f * dp, w * .05f)
            c.save()
            c.translate(x(w / 2 + geser) - z / 2, (height - z) / 2); c.scale(z / 24f, z / 24f)
            c.drawPath(ikon, pIkon)
            c.restore()
            if (langkah) {
                pTitik.color = 0xFFFFFFFF.toInt(); c.drawCircle(x(3 * dp), y + a, 6 * dp, pTitik)
                pTitik.color = 0xFF1F8A4C.toInt(); c.drawCircle(x(3 * dp), y + a, 4 * dp, pTitik)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val lp = tabLp ?: return false
            if (tab !== this) return false   // sedang keluar
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startY = lp.y; mode = 0
                    handler.postDelayed(longPress, 380)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    val inward = if (left) dx else -dx
                    if (mode == 0) {
                        if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx)) { mode = 1; handler.removeCallbacks(longPress) }
                        else if (inward > slop * 1.5f && abs(dx) > abs(dy)) { mode = 2; handler.removeCallbacks(longPress) }
                    }
                    when (mode) {
                        1 -> { lp.y = batasY((startY + dy).toInt()); try { wm.updateViewLayout(this, lp) } catch (_: Exception) {} }
                        3 -> bubbleView?.markHot(bubbleView?.hitRaw(e.rawX, e.rawY) ?: -1)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    val inward = if (left) dx else -dx
                    when (mode) {
                        0 -> { performClick(); doAct("menu") }
                        1 -> Web.prefs(context).edit().putInt("tab_y2", lp.y).apply()
                        2 -> if (inward > Web.dp(context, 36f)) doAct(slideAct)
                        3 -> {
                            val bv = bubbleView
                            val i = bv?.hitRaw(e.rawX, e.rawY) ?: -1
                            if (i >= 0) { hideBubbles(); doAct(bubbles[i]) }
                            else if (abs(dx) < slop * 2 && abs(dy) < slop * 2) bubblesTappable()
                            else hideBubbles()
                        }
                    }
                    mode = 0
                }
                MotionEvent.ACTION_CANCEL -> { handler.removeCallbacks(longPress); if (mode == 3) hideBubbles(); mode = 0 }
            }
            return true
        }

        override fun performClick(): Boolean { super.performClick(); return true }
    }

    // ─── PANEL PENDAMPING ───
    @SuppressLint("ClickableViewAccessibility")
    private fun buildPanel(firstAction: String) {
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
                if (ev.keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                    panelWeb?.evaluateJavascript("(function(){var s=document.querySelector('.pw-sheet');if(s){pwBack();return 1}return 0})()") { r ->
                        if (r != "1") hidePanel()
                    }
                    return true
                }
                return super.dispatchKeyEvent(ev)
            }
        }
        val scrim = View(this).apply { setBackgroundColor(0x66141416); setOnClickListener { hidePanel() } }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = Web.dp(context, 28f).toFloat()
            background = GradientDrawable().apply { setColor(Web.PAPER); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            clipToOutline = true
            setPadding(0, Web.dp(context, 10f), 0, 0)
        }
        val grab = View(this).apply { background = GradientDrawable().apply { setColor(0x2E17171A); cornerRadius = 99f } }
        val glp = LinearLayout.LayoutParams(Web.dp(this, 44f), Web.dp(this, 5f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = Web.dp(this@OverlayService, 4f) }
        card.addView(grab, glp)
        val url = Web.BASE + "?mini=1&go=" + android.net.Uri.encode(firstAction) + "&chat=" + android.net.Uri.encode(WaWatch.chat) + "&t=" + System.currentTimeMillis() / 600000
        var ld: Loader? = null
        val web = Web.make(this, Bridge(this, this), { ld }, {
            // mesin web ditutup Android: panel dibuang, dibuat baru saat dibuka lagi
            hidePanel(true); keep = false
            try { panelWeb?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); it.destroy() } } catch (_: Exception) {}
            panelRoot = null; panelCard = null; panelWeb = null
        })
        ld = Loader(this) { web.loadUrl(url) }
        ld?.busy()
        card.addView(FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1)); addView(ld, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, -1))
        val h = (resources.displayMetrics.heightPixels * 0.86f).toInt()
        root.addView(card, FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM))
        panelRoot = root; panelCard = card; panelWeb = web
        // keyboard: panel dipendekkan dan berdiri di atas keyboard, supaya isian selalu terlihat
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { _, ins ->
            imeIns = ins.getInsets(WindowInsets.Type.ime()).bottom; fitCard()
            // tinggi keyboard sudah dipakai untuk memendekkan panel. Kalau diteruskan ke mesin web, mesin web versi baru
            // memotongnya sekali lagi dan isian jadi hampir tidak kelihatan.
            WindowInsets.Builder(ins).setInsets(WindowInsets.Type.ime(), Insets.NONE).build()
        }
        root.viewTreeObserver.addOnGlobalLayoutListener { fitCard() }
        web.loadUrl(url)
    }

    private var imeIns = 0
    private var keep = false

    private fun fitCard() {
        val root = panelRoot ?: return
        val card = panelCard ?: return
        if (!panelShown || root.height == 0) return
        val r = Rect(); root.getWindowVisibleDisplayFrame(r)
        val loc = IntArray(2); root.getLocationOnScreen(loc)
        val byFrame = loc[1] + root.height - r.bottom
        val kb = maxOf(imeIns, if (byFrame > Web.dp(this, 120f)) byFrame else 0)
        val full = (resources.displayMetrics.heightPixels * 0.86f).toInt()
        val h = if (kb > 0) minOf(full, root.height - kb - Web.dp(this, 36f)).coerceAtLeast(Web.dp(this, 220f)) else full
        val lp = card.layoutParams as FrameLayout.LayoutParams
        if (lp.height == h && lp.bottomMargin == kb) return
        lp.height = h; lp.bottomMargin = kb
        card.post { card.layoutParams = lp }
    }

    fun showPanel(a: String) {
        if (panelShown) { runAction(a); return }
        if (saranV != null) tutupSaran()
        val fresh = panelRoot == null
        if (fresh) buildPanel(a)
        val lp = WindowManager.LayoutParams(-1, -1, ovType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        lp.gravity = Gravity.BOTTOM
        try { wm.addView(panelRoot, lp) } catch (_: Exception) { return }
        panelShown = true
        removeTab(true)
        panelCard?.let { c ->
            c.translationY = resources.displayMetrics.heightPixels.toFloat()
            c.animate().translationY(0f).setDuration(320).setInterpolator(android.view.animation.PathInterpolator(.2f, .8f, .2f, 1f)).start()
        }
        // panel yang hilang karena tombol Home dibuka lagi dengan isian terakhir
        if (!fresh) { if (keep && a == "menu") panelWeb?.evaluateJavascript("try{p10Izin()}catch(e){}", null) else runAction(a) }
        keep = false
    }

    /** Izin Kontak selesai ditanyakan: panel dibuka lagi dengan isian yang tadi. */
    fun lanjut() { handler.postDelayed({ if (!panelShown) { keep = true; showPanel("menu") } }, 350) }

    private fun runAction(a: String) {
        val js = "(function(){try{PWS.load();pwClose();pwMiniChat(" + JSONObject.quote(WaWatch.chat) + ");" + (if (a != "menu") "pwMiniGo('" + a.replace("'", "") + "');" else "") + "}catch(e){}})()"
        tungguSiap(js, 0)
    }

    /** Panel yang baru dimuat belum tentu siap: perintahnya ditahan sampai halaman selesai, paling lama 20 detik. */
    private fun tungguSiap(js: String, n: Int) {
        val w = panelWeb ?: return
        w.evaluateJavascript("(typeof pwMiniGo==='function'&&document.querySelector('#pwMini .pwm-top'))?1:0") { r ->
            if (r == "1" || n >= 66) w.evaluateJavascript(js, null) else handler.postDelayed({ tungguSiap(js, n + 1) }, 300)
        }
    }

    fun hidePanel(now: Boolean = false) {
        val root = panelRoot ?: return
        if (!panelShown) return
        panelShown = false
        keep = now
        imeIns = 0
        handler.removeCallbacks(cekLangkah); handler.postDelayed(cekLangkah, 400)
        refreshVisibility()
        val card = panelCard
        if (now) { card?.animate()?.cancel(); try { wm.removeView(root) } catch (_: Exception) {}; return }
        if (card == null) { try { wm.removeView(root) } catch (_: Exception) {}; return }
        card.animate().translationY(card.height.toFloat()).setDuration(220).withEndAction {
            try { wm.removeView(root) } catch (_: Exception) {}
        }.start()
    }
}
