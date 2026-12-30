package com.bricon.pendamping

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Membaca tulisan dari tangkapan layar, dikerjakan di HP ini. Gambarnya hanya ada di ingatan sementara:
 * dipotong ke bagian atas room chat saja, lalu dibuang.
 */
object Baca {
    /** Bisa diganti saat tes. */
    var mesin: (Context, Bitmap, Boolean, (List<Ruang.Baris>) -> Unit) -> Unit = { c, b, penuh, balas -> mlkit(c, b, penuh, balas) }

    private fun mlkit(ctx: Context, asli: Bitmap, penuh: Boolean, balas: (List<Ruang.Baris>) -> Unit) {
        val y = Ruang.barStatus(ctx)
        val t = minOf(asli.height - y, if (penuh) asli.height * 2 / 3 else Web.dp(ctx, 68f))
        val b = asli.copy(Bitmap.Config.ARGB_8888, false) ?: return balas(emptyList())
        val p = Bitmap.createBitmap(b, 0, y, b.width, t)
        val r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        r.process(InputImage.fromBitmap(p, 0))
            .addOnSuccessListener { h ->
                balas(h.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { k -> Ruang.Baris("", Ruang.bersih(l.text), k.left, k.top + y, k.bottom + y) } })
            }
            .addOnFailureListener { balas(emptyList()) }
            .addOnCompleteListener { r.close() }
    }
}
