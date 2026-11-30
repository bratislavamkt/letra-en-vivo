package uy.marce.letras

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.abs
import kotlin.math.min

/**
 * Diseño 3 "Portada de fondo": portada desenfocada de fondo, letra centrada
 * y una tarjeta abajo con portada, tema, artista, álbum · año y progreso.
 * Lo usan igual la pantalla del auto y la del celular.
 */
object LyricsPainter {
    private const val GREEN = 0xFF1ED760.toInt()
    private val BOLD: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dim = Paint().apply { color = Color.argb(115, 0, 0, 0) }
    private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 0, 0, 0) }
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 60, 60) }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(64, 255, 255, 255) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GREEN }

    private val now = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = BOLD }
    private val other = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(128, 255, 255, 255); typeface = BOLD }
    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = BOLD }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(208, 208, 208) }
    private val albumP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(208, 208, 208); textAlign = Paint.Align.RIGHT }
    private val timeP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(208, 208, 208) }
    private val noteP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 255, 255); textAlign = Paint.Align.CENTER }

    /** w,h = tamaño total; area = zona visible donde va el contenido. */
    fun draw(c: Canvas, w: Int, h: Int, area: Rect) {
        // Fondo: portada desenfocada + oscurecido
        c.drawColor(Color.rgb(18, 18, 18))
        NowPlaying.blurred?.let { drawCover(c, it, RectF(0f, 0f, w.toFloat(), h.toFloat())) }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), dim)

        val r = if (area.width() > 0 && area.height() > 0) area else Rect(0, 0, w, h)
        val u = min(r.height().toFloat(), r.width() * 0.5f) / 100f
        val padX = 10.7f * u

        // ---- Tarjeta de abajo ----
        val cardBottom = r.bottom - 5.3f * u
        val cardRect = RectF(r.left + padX, cardBottom - 19.3f * u, r.right - padX, cardBottom)
        c.drawRoundRect(cardRect, 2.3f * u, 2.3f * u, card)

        val cs = 14f * u
        val cover = RectF(cardRect.left + 2.7f * u, cardRect.centerY() - cs / 2, cardRect.left + 2.7f * u + cs, cardRect.centerY() + cs / 2)
        val art = NowPlaying.art
        c.save()
        c.clipPath(Path().apply { addRoundRect(cover, 1.3f * u, 1.3f * u, Path.Direction.CW) })
        if (art != null) drawCover(c, art, cover) else {
            c.drawRect(cover, placeholder)
            noteP.textSize = 6f * u
            c.drawText("♪", cover.centerX(), cover.centerY() + 2f * u, noteP)
        }
        c.restore()

        val tx = cover.right + 3.3f * u
        val right = cardRect.right - 3.3f * u
        titleP.textSize = 3.7f * u
        subP.textSize = 2.7f * u
        albumP.textSize = 2.5f * u
        timeP.textSize = 2.3f * u

        val albumTxt = listOf(NowPlaying.album, NowPlaying.year).filter { it.isNotBlank() }.joinToString(" · ")
        val albumShown = TextUtils.ellipsize(albumTxt, albumP, (right - tx) * 0.4f, TextUtils.TruncateAt.END).toString()
        val albumW = if (albumShown.isEmpty()) 0f else albumP.measureText(albumShown) + 2.6f * u
        val titleBase = cardRect.top + 6.4f * u
        c.drawText(ell(NowPlaying.title, titleP, right - tx - albumW), tx, titleBase, titleP)
        c.drawText(ell(NowPlaying.artist, subP, right - tx - albumW), tx, titleBase + 3.5f * u, subP)
        if (albumShown.isNotEmpty()) c.drawText(albumShown, right, titleBase, albumP)

        // Progreso
        val pos = NowPlaying.positionNow()
        val dur = NowPlaying.durationMs
        val t1 = fmt(pos)
        val t2 = if (dur > 0) fmt(dur) else "--:--"
        val barY = cardRect.bottom - 3.8f * u
        val t1w = timeP.measureText(t1)
        val t2w = timeP.measureText(t2)
        c.drawText(t1, tx, barY + 0.8f * u, timeP)
        c.drawText(t2, right - t2w, barY + 0.8f * u, timeP)
        val bx1 = tx + t1w + 2f * u
        val bx2 = right - t2w - 2f * u
        val bh = 0.85f * u
        c.drawRoundRect(RectF(bx1, barY - bh / 2, bx2, barY + bh / 2), bh, bh, track)
        if (dur > 0) {
            val f = (pos.toFloat() / dur).coerceIn(0f, 1f)
            c.drawRoundRect(RectF(bx1, barY - bh / 2, bx1 + (bx2 - bx1) * f, barY + bh / 2), bh, bh, fill)
        }

        // ---- Letra centrada ----
        val top = r.top + 8f * u
        val bottom = cardRect.top - 2f * u
        val lw = (r.width() - 2 * padX).toInt()
        now.textSize = 8f * u
        other.textSize = 4.3f * u
        val lines = NowPlaying.lines

        if (lines.isEmpty()) {
            val l = layout(NowPlaying.status, now, lw, 3)
            drawAt(c, l, r.left + padX, top + (bottom - top - l.height) / 2)
        } else {
            val i = NowPlaying.currentIndex()
            val prevL = layout(lines.getOrNull(i - 1)?.text ?: "", other, lw, 2)
            var nowL = layout(lines.getOrNull(i)?.text ?: "♪", now, lw, 3)
            // Si la línea es muy larga, achicar un poco la letra
            var size = now.textSize
            while (nowL.lineCount > 2 && size > 5.5f * u) {
                size -= 0.5f * u
                now.textSize = size
                nowL = layout(lines.getOrNull(i)?.text ?: "♪", now, lw, 3)
            }
            val nextL = layout(lines.getOrNull(i + 1)?.text ?: "", other, lw, 2)
            val gap = 2.7f * u
            val total = prevL.height + nowL.height + nextL.height + gap * 2
            var y = top + (bottom - top - total) / 2
            val x = r.left + padX
            drawAt(c, prevL, x, y); y += prevL.height + gap
            drawAt(c, nowL, x, y); y += nowL.height + gap
            drawAt(c, nextL, x, y)
        }

        // Aviso cuando se ajusta la sincronización
        if (SystemClock.uptimeMillis() - NowPlaying.offsetShownAt < 2500) {
            val s = NowPlaying.offsetMs / 1000f
            val txt = when {
                abs(s) < 0.01f -> "Sincronización: exacta"
                s < 0 -> "Letra %.2f s más tarde".format(-s)
                else -> "Letra %.2f s más temprano".format(s)
            }
            subP.textSize = 2.7f * u
            val tw = subP.measureText(txt)
            val pill = RectF(r.left + padX, r.top + 2.5f * u, r.left + padX + tw + 4f * u, r.top + 8f * u)
            c.drawRoundRect(pill, 3f * u, 3f * u, card)
            c.drawText(txt, pill.left + 2f * u, pill.centerY() + 1f * u, subP)
        }
    }

    private fun ell(s: String, p: TextPaint, max: Float) =
        TextUtils.ellipsize(s, p, max.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun layout(text: String, p: TextPaint, w: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, w.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

    private fun drawAt(c: Canvas, l: StaticLayout, x: Float, y: Float) {
        if (l.text.isEmpty()) return
        c.save()
        c.translate(x, y)
        l.draw(c)
        c.restore()
    }

    /** Dibuja la imagen llenando el rectángulo (recorta lo que sobra). */
    private fun drawCover(c: Canvas, b: Bitmap, dst: RectF) {
        val scale = maxOf(dst.width() / b.width, dst.height() / b.height)
        val sw = dst.width() / scale
        val sh = dst.height() / scale
        val sx = (b.width - sw) / 2
        val sy = (b.height - sh) / 2
        c.drawBitmap(b, Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()), dst, bmpPaint)
    }
}
