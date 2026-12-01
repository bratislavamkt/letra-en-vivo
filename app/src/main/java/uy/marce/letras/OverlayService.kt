package uy.marce.letras

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.IBinder
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.WindowManager

/**
 * "Modo karaoke": muestra la letra en una franja abajo, ENCIMA de otra app
 * (TizenTube, YouTube, Spotify). Así la otra app sigue al frente y no deja
 * de avisar qué está sonando (TizenTube deja de avisar si pasa a segundo plano).
 */
class OverlayService : Service() {
    companion object {
        @Volatile var running = false
    }

    private var view: KaraokeBand? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        goForeground()
        NowPlaying.start(this)

        val wm = getSystemService(WindowManager::class.java)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        val v = KaraokeBand(this)
        try {
            wm.addView(v, lp)
            view = v
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("karaoke", "Modo karaoke", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "karaoke")
            .setContentTitle("Letra en Vivo")
            .setContentText("Mostrando la letra sobre el video")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    override fun onDestroy() {
        running = false
        view?.let {
            it.stop()
            try { getSystemService(WindowManager::class.java).removeView(it) } catch (e: Exception) { }
        }
        view = null
        super.onDestroy()
    }
}

/** La franja de karaoke: tema arriba en verde, línea actual grande y la siguiente más chica. */
class KaraokeBand(ctx: Context) : View(ctx) {
    private var alive = true
    private val bold: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 0, 0) }
    private val now = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = bold }
    private val next = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255); typeface = bold }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 215, 96); typeface = bold }

    fun stop() { alive = false }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (alive) postInvalidateDelayed(100)
        val lines = NowPlaying.lines
        if (lines.isEmpty() || !NowPlaying.playing) return // si no suena nada, no tapo el video

        val w = width.toFloat()
        val h = height.toFloat()
        val u = minOf(h, w * 0.5625f) / 100f
        val i = NowPlaying.currentIndex()
        val nowTxt = lines.getOrNull(i)?.text ?: "♪"
        val nextTxt = lines.getOrNull(i + 1)?.text ?: ""

        val bandW = w * 0.84f
        now.textSize = 5.6f * u
        next.textSize = 3.6f * u
        head.textSize = 2.4f * u
        val tw = (bandW - 6f * u).toInt()
        val nowL = layout(nowTxt, now, tw, 2)
        val nextL = layout(nextTxt, next, tw, 1)
        val headTxt = TextUtils.ellipsize("♪ ${NowPlaying.title} · ${NowPlaying.artist}", head, tw.toFloat(), TextUtils.TruncateAt.END).toString()

        val padV = 2.2f * u
        val bandH = padV + head.textSize + 1.2f * u + nowL.height + 0.8f * u + (if (nextTxt.isEmpty()) 0 else nextL.height) + padV
        val left = (w - bandW) / 2
        val bottom = h - 4f * u
        val rect = RectF(left, bottom - bandH, left + bandW, bottom)
        c.drawRoundRect(rect, 2.4f * u, 2.4f * u, bg)

        var y = rect.top + padV
        head.textAlign = Paint.Align.CENTER
        c.drawText(headTxt, w / 2, y + head.textSize * 0.85f, head)
        y += head.textSize + 1.2f * u
        val x = left + 3f * u
        c.save(); c.translate(x, y); nowL.draw(c); c.restore()
        y += nowL.height + 0.8f * u
        if (nextTxt.isNotEmpty()) { c.save(); c.translate(x, y); nextL.draw(c); c.restore() }
    }

    private fun layout(text: String, p: TextPaint, w: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, w.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
}
