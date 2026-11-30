package uy.marce.letras

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.app.NotificationManagerCompat

/** Pantalla del celular: el mismo diseño que en el auto, más los botones de ajuste. */
class MainActivity : Activity() {
    private lateinit var permBtn: Button
    private lateinit var lyrics: LyricsView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        lyrics = LyricsView(this)
        root.addView(lyrics, FrameLayout.LayoutParams(-1, -1))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 110, 32, 0)
        }
        permBtn = pill("Dar permiso para ver qué suena") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        bar.addView(permBtn)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row.addView(pill("Atrasar") { NowPlaying.shiftOffset(-250) })
        row.addView(pill("Adelantar") { NowPlaying.shiftOffset(250) })
        row.addView(pill("Recargar") { NowPlaying.reload() })
        bar.addView(row)
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        setContentView(root)
    }

    private fun pill(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = 100f
            setColor(Color.argb(110, 0, 0, 0))
        }
        setPadding(40, 0, 40, 0)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(10, 10, 10, 10) }
    }

    override fun onResume() {
        super.onResume()
        val ok = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        permBtn.visibility = if (ok) View.GONE else View.VISIBLE
        NowPlaying.start(this)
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Dejo lugar arriba para los botones
        LyricsPainter.draw(canvas, width, height, Rect(0, 260, width, height - 40))
        if (running) postInvalidateDelayed(100)
    }
}
