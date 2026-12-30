package com.bricon.pendamping

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.abs

/**
 * Saran di atas room chat: orang ini prospek baru, sudah punya kartu, atau pernah pesan.
 * Ringkasan kartu dikirim web app lewat Bridge.saranSet dan disimpan di HP ini, jadi kartunya muncul tanpa menunggu internet.
 */
object Saran {
    private const val KEY = "saran_kartu"
    private const val KEY_ABAI = "saran_abai"
    private var cache: JSONArray? = null
    private var ada = false

    /** jenis: baru (belum ada kartu), jalan (kartu berjalan), lagi (pernah pesan / batal). */
    class Isi(val kunci: String, val jenis: String, val id: String, val nama: String, val label: String, val sub: String, val aksi: String, val warna: Int, val muda: Int)

    @Synchronized private fun semua(ctx: Context): JSONArray? {
        if (cache == null) {
            val s = Web.prefs(ctx).getString(KEY, "") ?: ""
            ada = s.isNotEmpty()
            cache = try { JSONArray(s) } catch (_: Exception) { JSONArray() }
        }
        return if (ada) cache else null
    }

    /** Kosong = akun ini tidak memakai pendamping (atau keluar akun), saran dimatikan. */
    @Synchronized fun simpan(ctx: Context, json: String) { cache = null; Web.prefs(ctx).edit().putString(KEY, json).apply() }

    private fun ekor(t: String): String { val d = t.replace(Regex("\\D"), ""); return if (d.length >= 9) d.takeLast(9) else "" }
    private fun polos(t: String) = t.trim().lowercase().replace(Regex("^(pak|bu|bpk\\.?|bapak|ibu|mas|mbak|kak)\\s+"), "")
    fun kunci(judul: String, telp: String): String = ekor(telp).ifEmpty { if (Ruang.nomor(judul)) ekor(judul) else "" }.ifEmpty { "n:" + judul.trim().lowercase() }

    private fun cocokNomor(ctx: Context, telp: String): JSONObject? { val a = semua(ctx) ?: return null; val e = ekor(telp); return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { e.isNotEmpty() && it.optString("t") == e } }

    private fun cocok(ctx: Context, judul: String, telp: String): JSONObject? {
        val a = semua(ctx) ?: return null
        val l = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        val e = ekor(telp).ifEmpty { if (Ruang.nomor(judul)) ekor(judul) else "" }
        if (e.isNotEmpty()) l.firstOrNull { it.optString("t") == e }?.let { return it }
        val j = judul.trim(); val p = polos(j)
        return l.firstOrNull { it.optString("w").isNotEmpty() && it.optString("w") == j && (e.isEmpty() || it.optString("t").isEmpty()) }
            ?: l.firstOrNull { it.optString("m").isNotEmpty() && it.optString("m") == p && (e.isEmpty() || it.optString("t").isEmpty()) }
    }

    fun punya(ctx: Context, judul: String) = cocok(ctx, judul, "") != null

    fun cari(ctx: Context, judul: String): Isi? {
        if (judul.isBlank() || semua(ctx) == null) return null
        var telp = if (Ruang.nomor(judul)) judul else WaNotif.phoneOf(ctx, judul)
        // orang yang sudah disimpan terbaca sebagai nama: nomornya dicari di Kontak HP
        val banyak = if (telp.isEmpty()) Kontak.nomor(ctx, judul) else emptyList()
        if (banyak.isNotEmpty()) telp = banyak.firstOrNull { cocokNomor(ctx, it) != null } ?: banyak.singleOrNull() ?: ""
        val k = kunci(judul, telp); if (diabaikan(ctx, k)) return null
        val o = cocok(ctx, judul, telp)
        if (o == null) return Isi(k, "baru", "", judul, "Prospek baru?", when { Ruang.nomor(judul) -> "Nomor belum tersimpan"; telp.isNotEmpty() -> tampil(telp); banyak.size > 1 -> "${banyak.size} nomor di kontak, pilih nanti"; !Kontak.on(ctx) -> "Izinkan Kontak supaya nomornya terisi"; else -> "Nomor belum ditemukan" }, "Iya", 0xFF1F8A4C.toInt(), 0xFFE6F3EA.toInt())
        if (o.optInt("r") != 1) return null
        val lagi = o.optInt("d") == 1
        return Isi(k, if (lagi) "lagi" else "jalan", o.optString("i"), o.optString("n").ifEmpty { judul }, if (lagi) o.optString("o").ifEmpty { "Pernah pesan" } else o.optString("s"),
            if (lagi) "Tanya atau mau pesan lagi?" else o.optString("u"), if (lagi) "Pesan lagi" else o.optString("a").ifEmpty { "Buka" }, warna(o.optString("c"), 0xFF17171A.toInt()), warna(o.optString("b"), 0xFFECEAE5.toInt()))
    }
    private fun tampil(t: String) = (if (t.startsWith("62")) "0" + t.drop(2) else t).chunked(4).joinToString("-")
    private fun warna(s: String, d: Int) = try { Color.parseColor(s) } catch (_: Exception) { d }

    // ── orang yang digeser: kanan = sampai besok, kiri = jangan ditanya lagi ──
    @Synchronized private fun abai(ctx: Context): JSONObject = try { JSONObject(Web.prefs(ctx).getString(KEY_ABAI, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    fun diabaikan(ctx: Context, k: String): Boolean { val v = abai(ctx).optLong(k, 0L); return v == -1L || v > System.currentTimeMillis() }
    @Synchronized fun abaikan(ctx: Context, k: String, selamanya: Boolean) {
        val o = abai(ctx); val now = System.currentTimeMillis()
        val basi = o.keys().asSequence().filter { val v = o.optLong(it); v != -1L && v < now }.toList(); basi.forEach { o.remove(it) }
        val besok = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        o.put(k, if (selamanya) -1L else besok)
        Web.prefs(ctx).edit().putString(KEY_ABAI, o.toString()).apply()
    }
    @Synchronized fun batalAbai(ctx: Context, k: String) { val o = abai(ctx); if (o.has(k)) { o.remove(k); Web.prefs(ctx).edit().putString(KEY_ABAI, o.toString()).apply() } }
}

/** Kartu saran di atas room chat. Ketuk tombol = lanjut, geser kanan atau kiri = singkirkan. */
@SuppressLint("ViewConstructor")
class SaranView(ctx: Context, val s: Saran.Isi, private val jalan: (String) -> Unit, private val geser: (Boolean) -> Unit) : FrameLayout(ctx) {
    private fun d(v: Float) = Web.dp(context, v)
    private val muka: LinearLayout
    private val kanan: TextView
    private val kiri: TextView
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var x0 = 0f; private var y0 = 0f; private var seret = false; private var usai = false

    private fun teks(t: String, sp: Float, warna: Int, tebal: Boolean, baris: Int = 1) = TextView(context).apply {
        text = t; textSize = sp; setTextColor(warna); maxLines = baris; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        typeface = if (tebal) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private fun kotak(warna: Int, r: Float, garis: Int = 0) = GradientDrawable().apply { setColor(warna); cornerRadius = d(r).toFloat(); if (garis != 0) setStroke(d(1f), garis) }

    init {
        setPadding(d(10f), d(6f), d(10f), d(14f)); clipToPadding = false; clipChildren = false
        val baru = s.jenis == "baru"
        kanan = teks("Nanti saja", 13f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; setPadding(d(20f), 0, 0, 0); background = kotak(0xFF55524B.toInt(), 22f); alpha = 0f }
        kiri = teks(if (baru) "Jangan tanya lagi" else "Nanti saja", 13f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; setPadding(0, 0, d(20f), 0); background = kotak(if (baru) Web.RED else 0xFF55524B.toInt(), 22f); alpha = 0f }
        addView(kanan, LayoutParams(-1, -1)); addView(kiri, LayoutParams(-1, -1))
        muka = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = kotak(0xFFFFFFFF.toInt(), 22f, 0x1F17171A); elevation = d(8f).toFloat(); setPadding(d(12f), d(11f), d(12f), d(11f)) }
        val baris = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val huruf = s.nama.replace(Regex("^(Pak|Bu|Kak)\\s+"), "").firstOrNull { it.isLetter() }?.uppercase() ?: "?"
        baris.addView(teks(huruf, 16f, s.warna, true).apply { gravity = Gravity.CENTER; background = kotak(s.muda, 99f) }, LinearLayout.LayoutParams(d(42f), d(42f)))
        val isi = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(d(11f), 0, d(10f), 0) }
        isi.addView(teks(s.label, 12f, s.warna, true))
        isi.addView(teks(s.nama, 15.5f, Web.INK, true).apply { setPadding(0, d(2f), 0, d(2f)) })
        isi.addView(teks(s.sub, 12f, 0xFF6B675F.toInt(), false, 2))
        isi.setOnClickListener { pilih(if (baru) "baru" else if (s.jenis == "lagi") "lagi:" + s.id else "kartu:" + s.id) }
        baris.addView(isi, LinearLayout.LayoutParams(0, -2, 1f))
        val tombol = teks(s.aksi, 14f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER; background = kotak(if (baru) 0xFF1F8A4C.toInt() else Web.INK, 99f); setPadding(d(16f), 0, d(16f), 0); minWidth = d(76f); maxWidth = d(150f); contentDescription = s.aksi }
        tombol.setOnClickListener { pilih(if (baru) "baru" else if (s.jenis == "lagi") "lagi:" + s.id else "aksi:" + s.id) }
        baris.addView(tombol, LinearLayout.LayoutParams(-2, d(46f)))
        muka.addView(baris)
        if (baru) muka.addView(teks("Geser kanan: nanti saja. Geser kiri: jangan tanya lagi", 11f, 0xFF6B675F.toInt(), false).apply { gravity = Gravity.CENTER; setPadding(0, d(9f), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
        addView(muka, LayoutParams(-1, -2))
        contentDescription = "Saran prospek"
    }

    fun muncul() { muka.translationY = -d(26f).toFloat(); alpha = 0f; animate().alpha(1f).setDuration(200).start(); muka.animate().translationY(0f).setDuration(320).setInterpolator(PathInterpolator(.2f, .8f, .2f, 1f)).start() }

    private fun pilih(a: String) { if (usai) return; usai = true; jalan(a) }

    private fun tarik(dx: Float) { muka.translationX = dx; kanan.alpha = if (dx > 0) minOf(1f, dx / d(40f)) else 0f; kiri.alpha = if (dx < 0) minOf(1f, -dx / d(40f)) else 0f }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; seret = false }
            MotionEvent.ACTION_MOVE -> if (!seret && abs(e.rawX - x0) > slop && abs(e.rawX - x0) > abs(e.rawY - y0)) seret = true
        }
        return seret
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (usai) return true
        val dx = e.rawX - x0
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> { if (!seret && abs(dx) > slop) seret = true; if (seret) tarik(dx) }
            MotionEvent.ACTION_UP -> if (seret && abs(dx) > width * .28f) buang(dx < 0) else muka.animate().translationX(0f).setDuration(200).setUpdateListener { tarik(muka.translationX) }.start()
            MotionEvent.ACTION_CANCEL -> muka.animate().translationX(0f).setDuration(200).setUpdateListener { tarik(muka.translationX) }.start()
        }
        return true
    }

    private fun buang(keKiri: Boolean) {
        usai = true
        muka.animate().translationX((if (keKiri) -1 else 1) * width * 1.1f).setDuration(180).setListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { geser(keKiri) } }).start()
    }
}
