package com.bricon.pendamping

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs

/**
 * Tab gepeng di tepi layar (di atas WhatsApp) + panel pendamping.
 * Tidak membaca isi chat dan tidak mengirim apa pun sendiri.
 */
class OverlayService : Service() {
    companion object {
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
        running = true
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        goForeground()
        readPrefs()
        addTab()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACT_STOP -> {
                Web.prefs(this).edit().putBoolean("overlay", false).apply()
                stopSelf(); return START_NOT_STICKY
            }
            ACT_REFRESH -> { readPrefs(); removeTab(); addTab() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        instance = null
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
        val n = b.setSmallIcon(R.drawable.ic_stat).setContentTitle("Tab pendamping WA aktif")
            .setContentText("Ketuk tab di tepi layar untuk membuka alat.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Matikan", stop).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(11, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(11, n)
    }

    private fun readPrefs() {
        try {
            val o = JSONObject(Web.prefs(this).getString("gest", "{}") ?: "{}")
            gest = o.optJSONObject("gest") ?: JSONObject()
            side = o.optString("side", "kanan")
        } catch (_: Exception) {}
    }

    private fun action(g: String): String {
        val d = mapOf("tap" to "menu", "tap2" to "harga", "tahan" to "catatan", "kiri" to "hitung", "atas" to "ingat")
        return gest.optString(g, d[g] ?: "menu")
    }

    private val ovType get() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    // ─── TAB GEPENG ───
    private fun addTab() {
        if (tab != null) return
        val lp = WindowManager.LayoutParams(Web.dp(this, 24f), Web.dp(this, 84f), ovType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or (if (side == "kiri") Gravity.START else Gravity.END)
        lp.x = 0
        lp.y = Web.prefs(this).getInt("tab_y", resources.displayMetrics.heightPixels / 3)
        val v = TabView(this, side == "kiri")
        tab = v; tabLp = lp
        try { wm.addView(v, lp) } catch (_: Exception) { tab = null }
        refreshVisibility()
    }

    /** Tab hanya tampil saat WhatsApp / WA Bisnis terbuka (kalau deteksi chat aktif). */
    fun refreshVisibility() {
        val show = !WaWatch.on || WaWatch.inWa || panelShown
        tab?.post { tab?.visibility = if (show) View.VISIBLE else View.GONE; tab?.invalidate() }
    }

    fun onChat(t: String) {
        tab?.post { tab?.invalidate() }
        if (panelShown) panelWeb?.post { panelWeb?.evaluateJavascript("try{pwMiniChat(" + JSONObject.quote(t) + ")}catch(e){}", null) }
    }

    private fun removeTab() {
        tab?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        tab = null
    }

    private fun buzz() {
        try {
            @Suppress("DEPRECATION") val vb = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) vb.vibrate(VibrationEffect.createOneShot(18, 120)) else @Suppress("DEPRECATION") vb.vibrate(18)
        } catch (_: Exception) {}
    }

    private fun onGesture(g: String) {
        val a = action(g)
        if (a == "none") return
        buzz()
        showPanel(a)
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    inner class TabView(ctx: Context, private val left: Boolean) : View(ctx) {
        private val pInk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Web.INK; alpha = 215 }
        private val pRed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Web.RED }
        private val r = RectF()
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var downRawX = 0f; private var downRawY = 0f; private var startY = 0; private var dragging = false
        private var downT = 0L
        private var vt: VelocityTracker? = null
        private val det = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onGesture("tap"); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { onGesture("tap2"); return true }
            override fun onLongPress(e: MotionEvent) { if (!dragging) onGesture("tahan") }
        })

        private val pGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F8A4C.toInt() }
        private val path = Path()
        init { pInk.pathEffect = CornerPathEffect(Web.dp(ctx, 4f).toFloat()) }

        /** Trapesium: alas panjang menempel di tepi layar, sisi pendek menghadap ke dalam. */
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val depth = Web.dp(context, 11f).toFloat()
            val base = h - Web.dp(context, 8f); val top = base * 0.62f
            val y0 = (h - base) / 2; val y1 = (h + base) / 2; val t0 = (h - top) / 2; val t1 = (h + top) / 2
            val edge = if (left) -2f else w + 2f
            val inner = if (left) depth else w - depth
            path.reset()
            path.moveTo(edge, y0); path.lineTo(inner, t0); path.lineTo(inner, t1); path.lineTo(edge, y1); path.close()
            c.drawPath(path, pInk)
            val sw = Web.dp(context, 2.5f).toFloat(); val sh = top * 0.5f
            val cx = if (left) depth * 0.5f else w - depth * 0.5f
            r.set(cx - sw / 2, (h - sh) / 2, cx + sw / 2, (h + sh) / 2)
            c.drawRoundRect(r, sw, sw, if (WaWatch.chat.isNotEmpty()) pGreen else pRed)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (vt == null) vt = VelocityTracker.obtain()
            vt?.addMovement(e)
            val lp = tabLp ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downRawX = e.rawX; downRawY = e.rawY; startY = lp.y; dragging = false; downT = System.currentTimeMillis() }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downRawY; val dx = e.rawX - downRawX
                    if (!dragging && abs(dy) > slop * 2 && abs(dy) > abs(dx)) dragging = true
                    if (dragging) { lp.y = (startY + dy).toInt().coerceAtLeast(0); try { wm.updateViewLayout(this, lp) } catch (_: Exception) {} }
                }
                MotionEvent.ACTION_UP -> {
                    vt?.computeCurrentVelocity(1000)
                    val vy = vt?.yVelocity ?: 0f
                    val dx = e.rawX - downRawX; val dy = e.rawY - downRawY
                    val inward = if (left) dx else -dx
                    val quick = System.currentTimeMillis() - downT < 350
                    vt?.recycle(); vt = null
                    if (inward > Web.dp(context, 28f) && abs(dx) > abs(dy)) { onGesture("kiri"); return true }
                    if (dragging && quick && vy < -1800 && dy < 0) {
                        lp.y = startY; try { wm.updateViewLayout(this, lp) } catch (_: Exception) {}
                        onGesture("atas"); dragging = false; return true
                    }
                    if (dragging) { Web.prefs(context).edit().putInt("tab_y", lp.y).apply(); dragging = false; return true }
                }
                MotionEvent.ACTION_CANCEL -> { vt?.recycle(); vt = null; dragging = false }
            }
            if (!dragging) det.onTouchEvent(e)
            return true
        }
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
        val web = Web.make(this, Bridge(this, this))
        card.addView(web, LinearLayout.LayoutParams(-1, -1))
        val h = (resources.displayMetrics.heightPixels * 0.86f).toInt()
        root.addView(card, FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM))
        panelRoot = root; panelCard = card; panelWeb = web
        web.loadUrl(Web.BASE + "?mini=1&go=" + android.net.Uri.encode(firstAction) + "&chat=" + android.net.Uri.encode(WaWatch.chat))
    }

    fun showPanel(a: String) {
        if (panelShown) { runAction(a); return }
        val fresh = panelRoot == null
        if (fresh) buildPanel(a)
        val lp = WindowManager.LayoutParams(-1, -1, ovType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        lp.gravity = Gravity.BOTTOM
        try { wm.addView(panelRoot, lp) } catch (_: Exception) { return }
        panelShown = true
        refreshVisibility()
        panelCard?.let { c ->
            c.translationY = resources.displayMetrics.heightPixels.toFloat()
            c.animate().translationY(0f).setDuration(320).setInterpolator(android.view.animation.PathInterpolator(.2f, .8f, .2f, 1f)).start()
        }
        if (!fresh) runAction(a)
    }

    private fun runAction(a: String) {
        val js = "(function(){try{PWS.load();pwClose();pwMiniChat(" + JSONObject.quote(WaWatch.chat) + ");" + (if (a != "menu") "pwMiniGo('" + a.replace("'", "") + "');" else "") + "}catch(e){}})()"
        panelWeb?.evaluateJavascript(js, null)
    }

    fun hidePanel() {
        val root = panelRoot ?: return
        if (!panelShown) return
        panelShown = false
        refreshVisibility()
        val card = panelCard
        if (card == null) { try { wm.removeView(root) } catch (_: Exception) {}; return }
        card.animate().translationY(card.height.toFloat()).setDuration(220).withEndAction {
            try { wm.removeView(root) } catch (_: Exception) {}
        }.start()
    }
}
