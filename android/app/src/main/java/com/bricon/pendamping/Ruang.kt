package com.bricon.pendamping

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray

/**
 * Mengenali layar WhatsApp yang sedang dibuka: room chat pribadi, grup, atau layar lain (beranda, Status, saluran, panggilan).
 * Yang dilihat hanya judul dan baris keterangan di bawahnya. Isi pesan tidak dibaca.
 */
object Ruang {
    private const val KEY = "judul_grup"
    private val nomorRe = Regex("^\\+[\\d\\s()\\-]{8,}$")
    private val pribadiRe = Regex("^(online|daring|tersedia|(terakhir )?dilihat .*|terakhir (dilihat|online).*|last seen.*|(sedang )?(mengetik|merekam)\\b.*|typing\\b.*|recording\\b.*|.*info (kontak|bisnis).*|.*(contact|business) info.*|akun (resmi )?(bisnis|perusahaan).*|(official )?business account.*)$", RegexOption.IGNORE_CASE)
    private val grupRe = Regex("(\\bgrup\\b|\\bgroup\\b|\\banggota\\b|\\bmembers?\\b|\\bpeserta\\b|\\bparticipants?\\b|pengikut|followers?|penerima|recipients?|komunitas|community|pengumuman|announcements?)", RegexOption.IGNORE_CASE)
    private val ketikGrupRe = Regex("^.+?(:| sedang| is) ?(sedang )?(mengetik|merekam|typing|recording).*", RegexOption.IGNORE_CASE)
    private val idJudul = listOf("conversation_contact_name", "conversation_contact")
    private val idKet = listOf("conversation_contact_status", "conversation_contact_status_holder")
    val idPengirim = listOf("name_in_group_tv", "name_in_group")

    enum class Jenis { PRIBADI, GRUP, BELUM_PASTI }
    /** judul kosong + chat=false: bukan room chat. judul kosong + chat=true: room chat, tapi namanya tidak terbaca. */
    class Hasil(val chat: Boolean, val judul: String, val jenis: Jenis)
    val BUKAN = Hasil(false, "", Jenis.BELUM_PASTI)

    /** WhatsApp menyelipkan tanda arah tulisan dan spasi khusus yang tidak kelihatan. Tanpa dibuang, nama tidak cocok dengan kontak. */
    fun bersih(t: String) = t.replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]"), "").replace(Regex("[\\u2010-\\u2015]"), "-").replace(Regex("[\\s\\u00A0\\u202F\\u2007]+"), " ").trim()

    fun nomor(t: String) = nomorRe.matches(t.trim())

    /** Menilai dari judul dan keterangan saja, tanpa menyentuh layar. */
    fun nilai(ctx: Context, judul: String, ket: String, adaPengirim: Boolean): Jenis {
        val k = ket.trim()
        if (nomor(judul)) return Jenis.PRIBADI
        if (adaPengirim) return Jenis.GRUP
        if (k.isNotEmpty()) {
            if (pribadiRe.matches(k)) return Jenis.PRIBADI
            if (grupRe.containsMatchIn(k) || ketikGrupRe.matches(k) || k.contains(", ")) return Jenis.GRUP
        }
        return if (ingat(ctx, judul)) Jenis.GRUP else Jenis.BELUM_PASTI
    }

    fun baca(ctx: Context, root: AccessibilityNodeInfo, pkg: String, kelasChat: Boolean): Hasil {
        fun cari(ids: List<String>): String {
            for (id in ids) {
                val n = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") } catch (_: Exception) { null }
                n?.firstOrNull { !it.text.isNullOrBlank() }?.let { return bersih(it.text.toString()) }
            }
            return ""
        }
        var judul = cari(idJudul); var ket = cari(idKet)
        if (judul.isEmpty()) {
            if (!kelasChat) return BUKAN
            // WhatsApp mengganti nama bagian layarnya: pakai tulisan paling atas di layar chat
            val a = atas(ctx, root); judul = a.getOrElse(0) { "" }; ket = a.getOrElse(1) { "" }
            if (judul.isEmpty()) return Hasil(true, "", Jenis.BELUM_PASTI)
        }
        val pengirim = idPengirim.any { id -> try { !root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").isNullOrEmpty() } catch (_: Exception) { false } }
        val j = nilai(ctx, judul, ket, pengirim)
        if (j == Jenis.GRUP) catat(ctx, judul) else if (j == Jenis.PRIBADI) lupakan(ctx, judul)
        return Hasil(true, judul, j)
    }

    /** Satu tulisan di layar beserta tempatnya. */
    class Baris(val id: String, val teks: String, val kiri: Int, val atas: Int, val bawah: Int)

    fun barStatus(ctx: Context): Int = ctx.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) ctx.resources.getDimensionPixelSize(it) else Web.dp(ctx, 24f) }

    /** Sama seperti baca(), dari daftar tulisan di layar. Layarnya sudah pasti room chat. */
    fun dariBaris(ctx: Context, l: List<Baris>): Hasil {
        fun cari(ids: List<String>) = ids.firstNotNullOfOrNull { id -> l.firstOrNull { it.id == id && it.teks.isNotBlank() } }?.teks ?: ""
        var judul = cari(idJudul); var ket = cari(idKet)
        if (judul.isEmpty()) {
            val sb = barStatus(ctx); val batas = sb + Web.dp(ctx, 68f)
            val a = l.filter { it.teks.length > 1 && it.bawah <= batas && it.bawah > sb && it.atas >= sb / 2 }.sortedWith(compareBy({ it.atas }, { it.kiri }))
            // angka kecil di sebelah tombol kembali dan jam bukan nama
            val j = a.firstOrNull { b -> b.teks.any { it.isLetter() } || nomor(b.teks) } ?: return Hasil(true, "", Jenis.BELUM_PASTI)
            judul = j.teks
            ket = a.firstOrNull { it !== j && it.atas > j.atas && it.atas >= j.bawah - (j.bawah - j.atas) / 2 && kotlin.math.abs(it.kiri - j.kiri) <= Web.dp(ctx, 28f) }?.teks ?: ""
        }
        val j = nilai(ctx, judul, ket, l.any { it.id in idPengirim })
        if (j == Jenis.GRUP) catat(ctx, judul) else if (j == Jenis.PRIBADI) lupakan(ctx, judul)
        return Hasil(true, judul, j)
    }

    private val infoRe = Regex("^\\+\\d[\\d\\s()-]{8,18}$")
    /** Nomor di layar info kontak, hanya kalau nama orangnya memang ada di layar itu. */
    fun nomorInfo(l: List<Baris>, nama: String): String = if (l.none { it.teks.equals(nama, true) }) "" else l.firstOrNull { infoRe.matches(it.teks) }?.teks ?: ""

    /** Orang ini pernah terbukti chat pribadi: ada di kartu prospek, notifikasi, atau kontak HP. */
    fun dikenal(ctx: Context, t: String) = Saran.punya(ctx, t) || WaNotif.adaJudul(ctx, t) || Kontak.nomor(ctx, t).isNotEmpty()

    private fun atas(ctx: Context, root: AccessibilityNodeInfo): List<String> {
        val batas = Web.dp(ctx, 112f); val out = ArrayList<Pair<Rect, String>>(); var sisa = 160
        fun jalan(n: AccessibilityNodeInfo, d: Int) {
            if (sisa-- <= 0 || d > 14) return
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top > batas) return
            val t = bersih(n.text?.toString() ?: "")
            if (t.length > 1 && !n.isEditable && r.bottom <= batas) out.add(r to t)
            for (i in 0 until n.childCount) n.getChild(i)?.let { jalan(it, d + 1) }
        }
        try { jalan(root, 0) } catch (_: Exception) {}
        return out.sortedWith(compareBy({ it.first.top }, { it.first.left })).map { it.second }
    }

    // ── judul yang sudah ketahuan grup, supaya tab tidak sempat muncul sebentar ──
    private var cache: LinkedHashSet<String>? = null
    @Synchronized private fun isi(ctx: Context): LinkedHashSet<String> = cache ?: LinkedHashSet<String>().also { s ->
        try { val a = JSONArray(Web.prefs(ctx).getString(KEY, "[]")); for (i in 0 until a.length()) s.add(a.optString(i)) } catch (_: Exception) {}
        cache = s
    }
    @Synchronized fun ingat(ctx: Context, t: String) = t.trim() in isi(ctx)
    @Synchronized fun catat(ctx: Context, t: String) {
        val s = isi(ctx); if (t.isBlank() || !s.add(t.trim())) return
        while (s.size > 200) s.remove(s.first())
        Web.prefs(ctx).edit().putString(KEY, JSONArray(s.toList()).toString()).apply()
    }
    @Synchronized private fun lupakan(ctx: Context, t: String) { val s = isi(ctx); if (s.remove(t.trim())) Web.prefs(ctx).edit().putString(KEY, JSONArray(s.toList()).toString()).apply() }
    @Synchronized fun kosongkan(ctx: Context) { cache = null; Web.prefs(ctx).edit().remove(KEY).apply() }
}
