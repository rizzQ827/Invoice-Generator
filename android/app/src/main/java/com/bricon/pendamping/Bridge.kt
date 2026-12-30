package com.bricon.pendamping

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import android.widget.Toast
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Jembatan JavaScript (window.AndroidBridge) yang dipakai web app. */
class Bridge(private val ctx: Context, private val panel: OverlayService?) {
    companion object { const val LABEL = "teks" }

    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface fun isApk(): Boolean = true

    @JavascriptInterface fun copy(t: String) {
        main.post {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(LABEL, t))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Teks disalin", Toast.LENGTH_SHORT).show()
        }
    }

    @JavascriptInterface fun paste(): String {
        var out = ""
        val l = CountDownLatch(1)
        main.post {
            try {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val c = cm.primaryClip
                if (c != null && c.itemCount > 0) out = c.getItemAt(0).coerceToText(ctx).toString()
            } catch (_: Exception) {}
            l.countDown()
        }
        l.await(2, TimeUnit.SECONDS)
        return out
    }

    @JavascriptInterface fun shareText(t: String) {
        main.post {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t)
            ctx.startActivity(Intent.createChooser(i, "Bagikan").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    @JavascriptInterface fun saveFile(dataUrl: String, name: String) {
        Thread {
            val ok = try {
                val comma = dataUrl.indexOf(',')
                val head = dataUrl.substring(0, comma)
                val mime = head.removePrefix("data:").substringBefore(';').ifEmpty { "application/octet-stream" }
                val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/InvoiceKu")
                    }
                    val uri: Uri? = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                    uri?.let { u -> ctx.contentResolver.openOutputStream(u)?.use { it.write(bytes) } } != null
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "InvoiceKu")
                    dir.mkdirs(); File(dir, safe).writeBytes(bytes); true
                }
            } catch (e: Exception) { false }
            main.post {
                Toast.makeText(ctx, if (ok) "Tersimpan di folder Download/InvoiceKu" else "Gagal menyimpan file", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    @JavascriptInterface fun openExternal(url: String) {
        main.post {
            OverlayService.menuju(url)
            Web.openExternal(ctx, url)
            panel?.hidePanel()
        }
    }

    @JavascriptInterface fun setGestures(json: String) {
        Web.prefs(ctx).edit().putString("gest", json).apply()
        if (OverlayService.running) main.post {
            try { ctx.startService(Intent(ctx, OverlayService::class.java).setAction(OverlayService.ACT_REFRESH)) } catch (_: Exception) {}
        }
    }

    @JavascriptInterface fun syncReminders(json: String) { Reminders.sync(ctx, json) }

    @JavascriptInterface fun overlayOn(): Boolean =
        Web.prefs(ctx).getBoolean("overlay", false) && Settings.canDrawOverlays(ctx)

    @JavascriptInterface fun startOverlay(): Boolean {
        if (!Settings.canDrawOverlays(ctx)) {
            main.post {
                val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(i) } catch (_: Exception) {}
            }
            return false
        }
        Web.prefs(ctx).edit().putBoolean("overlay", true).apply()
        main.post { OverlayService.start(ctx) }
        return true
    }

    @JavascriptInterface fun stopOverlay() {
        Web.prefs(ctx).edit().putBoolean("overlay", false).apply()
        main.post { ctx.stopService(Intent(ctx, OverlayService::class.java)) }
    }

    /** Taruh teks di kolom chat WA yang sedang terbuka. Tidak pernah menekan tombol kirim. */
    @JavascriptInterface fun fillChat(t: String) {
        main.post {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(LABEL, t))
            panel?.hidePanel(true)
            fillTry(t, 0)
        }
    }

    private fun fillTry(t: String, n: Int) {
        main.postDelayed({
            if (WaWatch.fill(t)) return@postDelayed
            if (WaWatch.on && n < 3) fillTry(t, n + 1)
            else Toast.makeText(ctx, "Teks disalin. Tekan kolom chat, lalu Tempel", Toast.LENGTH_LONG).show()
        }, 300)
    }

    @JavascriptInterface fun closePanel() { main.post { panel?.hidePanel() } }

    /** Buka aplikasi lengkap. tab bisa "wa", "wa-kirim", atau "invoice:<idPembeli>". */
    @JavascriptInterface fun openFull(tab: String) {
        main.post {
            panel?.hidePanel()
            val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val parts = tab.split(":", limit = 2)
            i.putExtra("tab", parts[0])
            if (parts.size > 1) i.putExtra("cid", parts[1])
            ctx.startActivity(i)
        }
    }

    @JavascriptInterface fun a11yOn(): Boolean = WaWatch.on

    /** Buka setelan izin, lalu teks ini diisikan sendiri begitu kembali ke chat. */
    @JavascriptInterface fun a11yThenFill(t: String) { WaWatch.wait = t; WaWatch.waitAt = System.currentTimeMillis(); openA11y() }

    /** Info aplikasi: tempat "Izinkan setelan terbatas" di Android 13 ke atas. */
    @JavascriptInterface fun openAppInfo() {
        main.post { try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }
    }

    @JavascriptInterface fun openA11y() {
        main.post {
            try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            Toast.makeText(ctx, "Cari \"Floating Panel (deteksi chat)\" lalu nyalakan", Toast.LENGTH_LONG).show()
        }
    }

    /** Chat WA terbaru dari notifikasi (disimpan hanya di HP ini). */
    @JavascriptInterface fun recentChats(): String = WaNotif.json(ctx)
    @JavascriptInterface fun clearRecent() { WaNotif.clear(ctx); Kontak.lupa(ctx); Ruang.kosongkan(ctx) }

    /** Ringkasan kartu prospek untuk saran di atas room chat. Kosong = saran dimatikan. */
    @JavascriptInterface fun saranSet(json: String) { Saran.simpan(ctx, json) }
    /** Orang di chat ini digeser: nanti saja (sampai besok) atau jangan ditanya lagi. */
    @JavascriptInterface fun saranAbai(judul: String, telp: String, selamanya: Boolean) { Saran.abaikan(ctx, Saran.kunci(judul, telp), selamanya) }
    @JavascriptInterface fun saranBatal(judul: String, telp: String) { Saran.batalAbai(ctx, Saran.kunci(judul, telp)) }
    @JavascriptInterface fun saranDiabaikan(judul: String, telp: String): Boolean = Saran.diabaikan(ctx, Saran.kunci(judul, telp))

    /** Chat yang sedang dibuka + nomornya: {title, phone, phones, src: layar | tadi | notif, at}. Kosong kalau tidak diketahui. */
    @JavascriptInterface fun chatInfo(): String = try { Kontak.chat(ctx) } catch (_: Exception) { "" }
    @JavascriptInterface fun contactPhones(nama: String): String = org.json.JSONArray(Kontak.nomor(ctx, nama)).toString()
    @JavascriptInterface fun findContacts(q: String): String = Kontak.cari(ctx, q)
    @JavascriptInterface fun contactsOn(): Boolean = Kontak.on(ctx)
    @JavascriptInterface fun askContacts() {
        main.post {
            panel?.hidePanel(true)
            try { ctx.startActivity(Intent(ctx, IzinActivity::class.java).putExtra("panel", panel != null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }

    /** Pilih orang lewat aplikasi Kontak bawaan. Tidak butuh izin Kontak. Hasilnya diambil lewat kontakHasil(). */
    @JavascriptInterface fun pickContact() {
        main.post {
            panel?.hidePanel(true)
            try { ctx.startActivity(Intent(ctx, PilihActivity::class.java).putExtra("panel", panel != null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }
    @JavascriptInterface fun kontakHasil(): String = PilihActivity.ambil()

    /** Layar Maps yang terlihat. cfg = {id, url, q, js, mem, salin, lihat}. Dari aplikasi lengkap dibuka di tumpukan yang sama, jadi tidak keluar dari aplikasi. */
    @JavascriptInterface fun tanyaMaps(cfg: String) {
        main.post {
            MapsDiam.batal(); panel?.hidePanel(true); MapsActivity.ambil()
            val i = Intent(ctx, MapsActivity::class.java).putExtra("cfg", cfg).putExtra("panel", panel != null)
            if (ctx !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) {}
        }
    }
    /** Tanya Maps di belakang kartu. Kemajuannya dibaca lewat mapsKeadaan(): {s: jalan | usai | macet | masuk, info}. */
    @JavascriptInterface fun mapsDiam(cfg: String) { main.post { MapsDiam.mulai(ctx, cfg) } }
    @JavascriptInterface fun mapsKeadaan(): String = MapsDiam.baca()
    /** Maps jalan di proses sendiri (mulai apk 1.0.27). */
    @JavascriptInterface fun mapsTerpisah(): Boolean = MapsDiam.bisa(ctx)
    /** Kapan dan kenapa Android terakhir menutup aplikasi ini. */
    @JavascriptInterface fun riwayatMati(): String = Mati.baca(ctx)
    @JavascriptInterface fun mapsBatal() { main.post { MapsDiam.batal() } }
    @JavascriptInterface fun mapsHasil(): String = MapsActivity.ambil()

    /** Nomor HP yang baru disalin (misalnya dari info kontak WhatsApp). */
    @JavascriptInterface fun nomorSalin(): String {
        var out = ""; val l = CountDownLatch(1)
        main.post { try { out = Salin.nomor(ctx) } catch (_: Exception) {}; l.countDown() }
        l.await(1, TimeUnit.SECONDS)
        return out
    }

    @JavascriptInterface fun notifOn(): Boolean = try {
        (android.provider.Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: "").contains(ctx.packageName)
    } catch (e: Exception) { false }

    @JavascriptInterface fun openNotif() {
        main.post {
            try { ctx.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            Toast.makeText(ctx, "Cari \"InvoiceKu\" lalu izinkan akses notifikasi", Toast.LENGTH_LONG).show()
        }
    }

    @JavascriptInterface fun usageOn(): Boolean = FgApp.granted(ctx)

    @JavascriptInterface fun openUsage() {
        main.post {
            try { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            Toast.makeText(ctx, "Cari \"InvoiceKu\" lalu nyalakan \"Izinkan akses penggunaan\"", Toast.LENGTH_LONG).show()
        }
    }

    /** Pengenal chat lewat peran Asisten digital: "" tidak didukung, "mati", "aktif", atau "buta" (aktif tapi layarnya tidak terbaca). */
    @JavascriptInterface fun layar(): String = if (Build.VERSION.SDK_INT < 26) "" else if (!Layar.on) "mati" else if (Layar.buta) "buta" else "aktif"
    @JavascriptInterface fun openLayar() {
        main.post {
            val ok = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", Settings.ACTION_SETTINGS).any { a ->
                try { ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
            }
            if (ok) Toast.makeText(ctx, "Tekan \"Aplikasi asisten digital\", lalu pilih InvoiceKu", Toast.LENGTH_LONG).show()
        }
    }

    @JavascriptInterface fun chatNow(): String = if (WaWatch.inWa) WaWatch.chat else ""

    /** Cadangan database ke Download/InvoiceKu/Cadangan (file per hari, ditimpa). */
    @JavascriptInterface fun backupWrite(name: String, json: String) {
        Thread { try { Backup.write(ctx, name, json) } catch (_: Exception) {} }.start()
    }

    @JavascriptInterface fun backupInfo(): String = Backup.info(ctx)

    /** Update apk dari tab Profile. updateStart: "izin" kalau izin pasang belum diberikan, selain itu "mulai". */
    @JavascriptInterface fun appVersion(): Int = Updater.versionCode(ctx)
    @JavascriptInterface fun updateAllowed(): Boolean = Updater.allowed(ctx)
    @JavascriptInterface fun updateState(): String = Updater.state()
    @JavascriptInterface fun updateStart(): String {
        if (!Updater.allowed(ctx)) { main.post { Updater.askPermission(ctx) }; return "izin" }
        Updater.start(ctx)
        return "mulai"
    }
}
