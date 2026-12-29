package com.bricon.pendamping

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Kerangka halaman (skeleton) selama web belum tampil, plus tombol coba lagi kalau tidak ada internet. */
class Loader(ctx: Context, private val retry: () -> Unit) : FrameLayout(ctx) {
    private val bones = object : View(ctx) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun d(v: Float) = Web.dp(context, v).toFloat()
        private fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, col: Int) { p.color = col; c.drawRoundRect(x, y, x + w, y + h, r, r, p) }
        override fun onDraw(c: Canvas) {
            val g = 0xFFE4E0D7.toInt(); val white = 0xFFFFFFFF.toInt(); val m = d(16f); val w = width - 2 * m
            box(c, m, d(22f), d(130f), d(16f), d(8f), g)
            box(c, width - m - d(40f), d(10f), d(40f), d(40f), d(20f), g)
            var y = d(78f)
            for (i in 0 until 5) {
                val h = if (i == 0) d(72f) else d(128f)
                if (y > height) break
                box(c, m, y, w, h, d(20f), white)
                box(c, m + d(16f), y + d(18f), w * .4f, d(13f), d(6f), g)
                box(c, m + d(16f), y + d(42f), w - d(32f), if (i == 0) d(14f) else d(44f), d(14f), g)
                if (i > 0) box(c, m + d(16f), y + d(98f), w * .55f, d(13f), d(6f), g)
                y += h + d(14f)
            }
        }
    }
    private val anim = ValueAnimator.ofFloat(1f, .5f).apply {
        duration = 750; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { bones.alpha = it.animatedValue as Float }
    }
    private val err = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE; setBackgroundColor(Web.PAPER)
        val pad = Web.dp(ctx, 28f); setPadding(pad, pad, pad, pad)
        addView(TextView(ctx).apply { text = "Tidak bisa memuat"; textSize = 18f; setTextColor(Web.INK); gravity = Gravity.CENTER; paint.isFakeBoldText = true })
        addView(TextView(ctx).apply { text = "Cek internet kamu, lalu coba lagi."; textSize = 14f; setTextColor(0xFF6B6860.toInt()); gravity = Gravity.CENTER; setPadding(0, Web.dp(ctx, 6f), 0, Web.dp(ctx, 16f)) })
        addView(Button(ctx).apply { text = "Coba lagi"; isAllCaps = false; setOnClickListener { busy(); retry() } }, LinearLayout.LayoutParams(-2, -2))
    }

    init {
        setBackgroundColor(Web.PAPER); isClickable = true
        addView(bones, LayoutParams(-1, -1)); addView(err, LayoutParams(-1, -1))
    }

    fun busy() { animate().cancel(); alpha = 1f; visibility = View.VISIBLE; err.visibility = View.GONE; bones.visibility = View.VISIBLE; if (!anim.isStarted) anim.start() }
    fun fail() { animate().cancel(); alpha = 1f; visibility = View.VISIBLE; bones.visibility = View.GONE; err.visibility = View.VISIBLE; anim.cancel() }
    fun done() { if (visibility != View.VISIBLE || err.visibility == View.VISIBLE) return; anim.cancel(); animate().alpha(0f).setDuration(180).withEndAction { visibility = View.GONE }.start() }

    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
}
