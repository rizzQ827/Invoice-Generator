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

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Web.PAPER
        window.navigationBarColor = Web.PAPER
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        web = Web.make(this, Bridge(this, null))
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { startActivityForResult(p.createIntent(), 7); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        setContentView(web)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(urlFor(intent))
        if (Web.prefs(this).getBoolean("overlay", false)) OverlayService.start(this)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        val u = urlFor(i)
        if (u != Web.BASE) web.loadUrl(u)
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

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
