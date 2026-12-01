package uy.marce.letras

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock

/**
 * Modo radio: escucha por el micrófono unos segundos, le pregunta a Shazam
 * qué suena y muestra la letra sincronizada.
 * - Si no reconoce nada (locutor hablando, tanda), no muestra letra.
 * - Si hay gente hablando arriba de la música, Shazam igual suele reconocerla.
 */
class RadioService : Service() {
    companion object {
        @Volatile var running = false
        private const val RATE = 16000
        private const val LISTEN_SECONDS = 10
    }

    @Volatile private var alive = true
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        goForeground()
        NowPlaying.start(this)
        NowPlaying.setRadioMode(true)
        worker = Thread { loop() }.also { it.start() }
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("radio", "Modo radio", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "radio")
            .setContentTitle("Letra en Vivo · Modo radio")
            .setContentText("Escuchando para reconocer la canción")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(null, "Apagar micrófono",
                PendingIntent.getService(this, 0, Intent(this, RadioService::class.java).setAction("STOP"),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(2, n)
        }
    }

    private fun loop() {
        var misses = 0
        while (alive) {
            val startedAt = SystemClock.elapsedRealtime()
            val audio = record()
            if (!alive) break
            if (audio == null) {
                NowPlaying.radioStatus("No pude usar el micrófono, reintento…")
                pause(10)
                continue
            }
            val match = try { Shazam.recognize(audio) } catch (e: Exception) { null }
            if (match != null && match.title.isNotBlank()) {
                misses = 0
                NowPlaying.radioMatch(match, startedAt)
                pause(25) // ya sé qué suena: vuelvo a chequear en un rato (y corrijo la sincronización)
            } else {
                misses++
                // Dos intentos seguidos sin música reconocible (locutor, tanda): saco la letra
                if (misses >= 2) NowPlaying.radioClear()
                pause(5)
            }
        }
    }

    /** Espera de a 1 segundo; si la canción terminó, limpia la pantalla enseguida. */
    private fun pause(seconds: Int) {
        for (i in 0 until seconds) {
            if (!alive) return
            if (NowPlaying.radioSongOver()) {
                NowPlaying.radioClear()
                return // a escuchar de nuevo ya, puede haber empezado otro tema
            }
            try { Thread.sleep(1000) } catch (e: InterruptedException) { return }
        }
    }

    @SuppressLint("MissingPermission")
    private fun record(): ShortArray? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2))
        } catch (e: Exception) { return null }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
        val total = RATE * LISTEN_SECONDS
        val out = ShortArray(total)
        try {
            rec.startRecording()
            var read = 0
            while (read < total && alive) {
                val n = rec.read(out, read, minOf(4096, total - read))
                if (n <= 0) return null
                read += n
            }
        } catch (e: Exception) {
            return null
        } finally {
            try { rec.stop() } catch (e: Exception) { }
            rec.release()
        }
        return out
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") stopSelf()
        return START_NOT_STICKY
    }

    /** Si cerrás la app (la deslizás en recientes), el micrófono se apaga. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        alive = false
        running = false
        worker?.interrupt()
        NowPlaying.setRadioMode(false)
        super.onDestroy()
    }
}
