package uy.marce.letras

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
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
        init {
            // Al desconectar el celular del auto, se apaga el micrófono del modo radio
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    try { carContext.stopService(Intent(carContext, RadioService::class.java)) } catch (e: Exception) { }
                }
            })
        }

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

    /** Prende/apaga el modo radio desde la pantalla del auto. */
    private fun toggleRadio() {
        val ctx = carContext
        if (RadioService.running) {
            ctx.stopService(Intent(ctx, RadioService::class.java))
        } else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            NowPlaying.status = "Primero activá el Modo radio una vez desde el celular (pide el micrófono)"
        } else {
            try {
                ctx.startForegroundService(Intent(ctx, RadioService::class.java))
            } catch (e: Exception) {
                NowPlaying.status = "Activá el Modo radio desde el celular"
            }
        }
        invalidate()
    }

    private fun action(title: String, onClick: () -> Unit) =
        Action.Builder().setTitle(title).setOnClickListener { onClick() }.build()

    override fun onGetTemplate(): Template =
        NavigationTemplate.Builder()
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(action("Atrasar") { NowPlaying.shiftOffset(-250) })
                    .addAction(action("Adelantar") { NowPlaying.shiftOffset(250) })
                    .addAction(action("Recargar") { NowPlaying.reload() })
                    .addAction(action(if (RadioService.running) "Sin radio" else "Radio") { toggleRadio() })
                    .build()
            )
            .build()
}

/** Dibuja el diseño en la pantalla del auto, en lugar del mapa. */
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
            if (running) handler.postDelayed(this, 100)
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

    private fun draw() {
        val s = surface ?: return
        if (!s.isValid || width == 0) return
        val canvas = try { s.lockCanvas(null) } catch (e: Exception) { return }
        try {
            LyricsPainter.draw(canvas, width, height, Rect(area))
        } finally {
            s.unlockCanvasAndPost(canvas)
        }
    }
}
