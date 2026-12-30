package com.bricon.pendamping

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout

class MainActivity : Activity() {
    companion object {
        private var kini: java.lang.ref.WeakReference<MainActivity>? = null
        /** Dibuka di atas halaman ini (tumpukan yang sama), supaya menutupnya kembali ke sini. false = aplikasi tidak sedang di depan. */
        fun buka(i: Intent): Boolean { val a = kini?.get()?.takeIf { it.front && !it.isFinishing } ?: return false; return try { a.startActivity(i); true } catch (_: Exception) { false } }
        fun depan(): Boolean = kini?.get()?.front == true
        fun js(k: String) { kini?.get()?.let { a -> if (!a.gone) a.web.post { a.web.evaluateJavascript("try{$k}catch(e){}", null) } } }
    }
    private lateinit var web: WebView
    private var loader: Loader? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Mati.pasang(this)
        window.statusBarColor = Web.PAPER
        window.navigationBarColor = Web.PAPER
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        web = Web.make(this, Bridge(this, null), { loader }, {
            try { (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() } catch (_: Exception) {}
            gone = true
            if (front) recreate()
        })
        val ld = Loader(this) { web.loadUrl(urlFor(intent)) }
        loader = ld; ld.busy()
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { startActivityForResult(p.createIntent(), 7); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        kini = java.lang.ref.WeakReference(this)
        setContentView(FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1)); addView(ld, FrameLayout.LayoutParams(-1, -1))
        })
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // selalu muat ulang: memulihkan halaman lama kadang berakhir layar putih. Tab terakhir diingat oleh web.
        web.loadUrl(if (savedInstanceState == null) urlFor(intent) else Web.BASE)
        if (Web.prefs(this).getBoolean("overlay", false)) OverlayService.start(this)
    }

    private var gone = false
    private var front = false
    override fun onResume() { super.onResume(); front = true; if (gone) { gone = false; recreate() } }
    override fun onPause() { front = false; super.onPause() }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        val u = urlFor(i)
        if (u != Web.BASE && !gone) web.loadUrl(u)
    }

    private fun urlFor(i: Intent?): String {
        if (i == null) return Web.BASE
        if (i.action == Intent.ACTION_SEND) {
            val t = (i.getStringExtra(Intent.EXTRA_SUBJECT)?.let { it + "\n" } ?: "") + (i.getStringExtra(Intent.EXTRA_TEXT) ?: "")
            return Web.BASE + "?pw_text=" + Uri.encode(t)
        }
        val tab = i.getStringExtra("tab") ?: return Web.BASE
        val cid = i.getStringExtra("cid")
        return Web.BASE + "?tab=" + Uri.encode(tab) + (if (cid != null) "&cid=" + Uri.encode(cid) else "")
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data))
            fileCb = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!gone && web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
