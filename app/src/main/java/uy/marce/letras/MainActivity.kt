package uy.marce.letras

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

/**
 * Pantalla del celular y de la TV: el mismo diseño que en el auto, más los botones de ajuste.
 * En horizontal (TV) los botones van chiquitos arriba a la derecha y se eligen con el control.
 */
class MainActivity : Activity() {
    private lateinit var permBox: LinearLayout
    private lateinit var lyrics: LyricsView
    private lateinit var bar: LinearLayout
    private lateinit var karaokeBtn: Button
    private lateinit var radioBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        lyrics = LyricsView(this)
        root.addView(lyrics, FrameLayout.LayoutParams(-1, -1))

        // Aviso de permiso (se oculta cuando ya está dado)
        permBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(235, 18, 18, 18))
            setPadding(60, 60, 60, 60)
        }
        permBox.addView(TextView(this).apply {
            text = "Falta un permiso para ver qué está sonando.\n\n" +
                "En el celular: tocá el botón de abajo y activá \"Letra en Vivo\".\n\n" +
                "En la TV: Configuración → Apps → Acceso especial de apps → " +
                "Acceso a notificaciones → Letra en Vivo → activar."
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
        })
        permBox.addView(pill("Abrir el permiso") { openPermission() })
        root.addView(permBox, FrameLayout.LayoutParams(-1, -1))

        // Dos filas de botones para que entren también en el celular parado
        bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row1.addView(pill("Atrasar") { NowPlaying.shiftOffset(-250) })
        row1.addView(pill("Adelantar") { NowPlaying.shiftOffset(250) })
        row1.addView(pill("Recargar") { NowPlaying.reload() })
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        radioBtn = pill("Modo radio") { toggleRadio() }
        karaokeBtn = pill("Modo karaoke") { toggleKaraoke() }
        row2.addView(radioBtn)
        row2.addView(karaokeBtn)
        bar.addView(row1)
        bar.addView(row2)
        root.addView(bar)
        placeBar()
        setContentView(root)
    }

    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun placeBar() {
        val lp = FrameLayout.LayoutParams(-2, -2, if (landscape) Gravity.TOP or Gravity.END else Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        lp.setMargins(24, if (landscape) 24 else 110, 24, 0)
        bar.layoutParams = lp
        lyrics.landscape = landscape
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        placeBar()
    }

    private fun openPermission() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e2: Exception) { }
        }
    }

    /** Modo radio: reconoce por el micrófono lo que suena (radio del auto) y pone la letra. */
    private fun toggleRadio() {
        if (RadioService.running) {
            stopService(Intent(this, RadioService::class.java))
            radioBtn.text = "Modo radio"
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7)
            return
        }
        startForegroundService(Intent(this, RadioService::class.java))
        radioBtn.text = "Salir de radio"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) toggleRadio()
        else if (requestCode == 7) Toast.makeText(this, "Sin el micrófono no puedo reconocer la radio", Toast.LENGTH_LONG).show()
    }

    /**
     * Modo karaoke: la letra queda en una franja encima de la otra app.
     * Sirve para TizenTube, que deja de avisar qué suena si no está al frente.
     */
    private fun toggleKaraoke() {
        if (OverlayService.running) {
            stopService(Intent(this, OverlayService::class.java))
            karaokeBtn.text = "Modo karaoke"
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
            } catch (e: Exception) {
                Toast.makeText(this,
                    "Activá el permiso: Configuración → Apps → Acceso especial de apps → Mostrar sobre otras apps → Letra en Vivo",
                    Toast.LENGTH_LONG).show()
            }
            return
        }
        startForegroundService(Intent(this, OverlayService::class.java))
        karaokeBtn.text = "Quitar karaoke"
        Toast.makeText(this, "Listo: volvé a TizenTube y la letra aparece abajo", Toast.LENGTH_LONG).show()
        moveTaskToBack(true)
    }

    /** Botón redondeado; con el control de la TV se pone verde al estar seleccionado. */
    private fun pill(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), round(Color.rgb(30, 215, 96)))
            addState(intArrayOf(android.R.attr.state_pressed), round(Color.argb(180, 30, 215, 96)))
            addState(intArrayOf(), round(Color.argb(110, 0, 0, 0)))
        }
        isFocusable = true
        setPadding(40, 0, 40, 0)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(10, 10, 10, 10) }
    }

    private fun round(color: Int) = GradientDrawable().apply {
        cornerRadius = 100f
        setColor(color)
    }

    override fun onResume() {
        super.onResume()
        val ok = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        permBox.visibility = if (ok) View.GONE else View.VISIBLE
        NowPlaying.start(this)
        karaokeBtn.text = if (OverlayService.running) "Quitar karaoke" else "Modo karaoke"
        radioBtn.text = if (RadioService.running) "Salir de radio" else "Modo radio"
        lyrics.running = true
        lyrics.invalidate()
    }

    override fun onPause() {
        super.onPause()
        lyrics.running = false
    }
}

class LyricsView(ctx: Context) : View(ctx) {
    var running = false
    var landscape = false

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // En vertical dejo lugar arriba para los botones; en horizontal (TV) uso toda la pantalla
        val area = if (landscape) Rect(0, 40, width, height) else Rect(0, 380, width, height - 40)
        LyricsPainter.draw(canvas, width, height, area)
        if (running) postInvalidateDelayed(100)
    }
}
