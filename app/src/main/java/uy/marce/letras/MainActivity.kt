package uy.marce.letras

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat

/** Pantalla del celular: pedir permiso y probar la letra sin estar en el auto. */
class MainActivity : Activity() {
    private lateinit var permBtn: Button
    private lateinit var header: TextView
    private lateinit var prev: TextView
    private lateinit var now: TextView
    private lateinit var next: TextView
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(12, 14, 18))
            setPadding(48, 96, 48, 48)
        }
        permBtn = Button(this).apply {
            text = "1. Dar permiso para ver qué suena"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
        header = text(16f, Color.rgb(29, 185, 84))
        prev = text(20f, Color.rgb(120, 130, 145))
        now = text(30f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        next = text(20f, Color.rgb(120, 130, 145))
        val reload = Button(this).apply {
            text = "Recargar letra"
            setOnClickListener { NowPlaying.reload() }
        }
        root.addView(permBtn)
        root.addView(header)
        root.addView(prev)
        root.addView(now)
        root.addView(next)
        root.addView(reload)
        setContentView(root)
    }

    private fun text(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        gravity = Gravity.START
        setPadding(0, 32, 0, 0)
    }

    override fun onResume() {
        super.onResume()
        val ok = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        permBtn.visibility = if (ok) Button.GONE else Button.VISIBLE
        if (ok) NowPlaying.start(this)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun refresh() {
        header.text = if (NowPlaying.title.isEmpty()) "" else "${NowPlaying.title} · ${NowPlaying.artist}"
        val lines = NowPlaying.lines
        if (lines.isEmpty()) {
            prev.text = ""
            now.text = NowPlaying.status
            next.text = ""
            return
        }
        val i = NowPlaying.currentIndex()
        prev.text = lines.getOrNull(i - 1)?.text ?: ""
        now.text = lines.getOrNull(i)?.text ?: "♪"
        next.text = lines.getOrNull(i + 1)?.text ?: ""
    }
}
