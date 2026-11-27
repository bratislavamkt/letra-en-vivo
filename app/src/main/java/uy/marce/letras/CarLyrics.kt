package uy.marce.letras

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class LyricsCarAppService : CarAppService() {
    override fun createHostValidator() = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen {
            NowPlaying.start(carContext)
            return LyricsScreen(carContext)
        }
    }
}

class LyricsScreen(ctx: CarContext) : Screen(ctx) {
    private val renderer = LyricsRenderer()

    init {
        ctx.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = renderer.resume()
            override fun onStop(owner: LifecycleOwner) = renderer.pause()
        })
    }

    override fun onGetTemplate(): Template =
        NavigationTemplate.Builder()
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("Recargar")
                            .setOnClickListener { NowPlaying.reload() }
                            .build()
                    )
                    .build()
            )
            .build()
}

/** Dibuja la letra en la pantalla del auto, en lugar del mapa. */
class LyricsRenderer : SurfaceCallback {
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private var area = Rect()
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            draw()
            if (running) handler.postDelayed(this, 200)
        }
    }

    fun resume() { if (!running) { running = true; handler.post(tick) } }
    fun pause() { running = false; handler.removeCallbacks(tick) }

    override fun onSurfaceAvailable(c: SurfaceContainer) {
        surface = c.surface
        width = c.width
        height = c.height
        resume()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) { area = visibleArea }

    override fun onSurfaceDestroyed(c: SurfaceContainer) {
        surface = null
        pause()
    }

    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD
    }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(120, 130, 145)
    }
    private val header = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(29, 185, 84) // verde Spotify
    }

    private fun draw() {
        val s = surface ?: return
        if (!s.isValid || width == 0) return
        val r = if (area.width() > 0) Rect(area) else Rect(0, 0, width, height)
        val pad = (r.width() * 0.05f).toInt()
        val w = r.width() - pad * 2
        val unit = r.height() / 100f

        big.textSize = unit * 11
        small.textSize = unit * 7
        header.textSize = unit * 5

        val canvas = try { s.lockCanvas(null) } catch (e: Exception) { return }
        try {
            canvas.drawColor(Color.rgb(12, 14, 18))
            val x = (r.left + pad).toFloat()

            // tema y artista arriba
            if (NowPlaying.title.isNotEmpty()) {
                canvas.drawText(
                    "${NowPlaying.title} · ${NowPlaying.artist}".take(60),
                    x, r.top + unit * 9, header
                )
            }

            val lines = NowPlaying.lines
            if (lines.isEmpty()) {
                drawBlock(canvas, NowPlaying.status, big, x, r.top + r.height() * 0.4f, w)
                return
            }

            val i = NowPlaying.currentIndex()
            val prev = lines.getOrNull(i - 1)?.text ?: ""
            val now = lines.getOrNull(i)?.text ?: "♪"
            val next = lines.getOrNull(i + 1)?.text ?: ""

            var y = r.top + unit * 18
            y += drawBlock(canvas, prev, small, x, y, w) + unit * 4
            y += drawBlock(canvas, now, big, x, y, w) + unit * 4
            drawBlock(canvas, next, small, x, y, w)
        } finally {
            s.unlockCanvasAndPost(canvas)
        }
    }

    /** Dibuja texto con salto de línea y devuelve la altura usada. */
    private fun drawBlock(c: android.graphics.Canvas, text: String, p: TextPaint, x: Float, y: Float, w: Int): Float {
        if (text.isEmpty() || w <= 0) return 0f
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, p, w)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(3)
            .build()
        c.save()
        c.translate(x, y)
        layout.draw(c)
        c.restore()
        return layout.height.toFloat()
    }
}
