package uy.marce.letras

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Sabe qué está sonando (Spotify primero), en qué segundo va, y tiene la letra sincronizada. */
object NowPlaying {

    data class Line(val timeMs: Long, val text: String)

    @Volatile var title = ""
    @Volatile var artist = ""
    @Volatile var status = "Poné un tema en Spotify"
    @Volatile var lines: List<Line> = emptyList()

    private var durationMs = 0L
    private var positionMs = 0L
    private var lastUpdate = 0L
    private var speed = 1f
    private var playing = false

    private var started = false
    private var controller: MediaController? = null
    private var requestId = 0
    private val main = Handler(Looper.getMainLooper())

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = readMetadata(metadata)
        override fun onPlaybackStateChanged(state: PlaybackState?) = readState(state)
    }

    fun start(ctx: Context) {
        if (started) return
        val app = ctx.applicationContext
        val msm = app.getSystemService(MediaSessionManager::class.java)
        val comp = ComponentName(app, NowPlayingListener::class.java)
        try {
            val sessions = msm.getActiveSessions(comp)
            msm.addOnActiveSessionsChangedListener({ list -> pick(list ?: emptyList()) }, comp, main)
            started = true
            pick(sessions)
        } catch (e: SecurityException) {
            status = "Falta el permiso: abrí la app en el celular"
        }
    }

    private fun pick(list: List<MediaController>) {
        val chosen = list.firstOrNull { it.packageName == "com.spotify.music" }
            ?: list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull()
        if (chosen?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(callback)
        controller = chosen
        if (chosen == null) {
            status = "Poné un tema en Spotify"
            return
        }
        chosen.registerCallback(callback, main)
        readMetadata(chosen.metadata)
        readState(chosen.playbackState)
    }

    private fun readState(state: PlaybackState?) {
        state ?: return
        positionMs = state.position
        lastUpdate = state.lastPositionUpdateTime.takeIf { it > 0 } ?: SystemClock.elapsedRealtime()
        speed = if (state.playbackSpeed == 0f) 1f else state.playbackSpeed
        playing = state.state == PlaybackState.STATE_PLAYING
    }

    private fun readMetadata(md: MediaMetadata?) {
        md ?: return
        val t = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return
        val a = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        if (t == title && a == artist) return
        title = t
        artist = a
        fetchLyrics()
    }

    fun reload() = fetchLyrics()

    fun positionNow(): Long =
        if (playing) positionMs + ((SystemClock.elapsedRealtime() - lastUpdate) * speed).toLong()
        else positionMs

    /** Índice de la línea que corresponde ahora (-1 si todavía no empezó). */
    fun currentIndex(): Int {
        val pos = positionNow() + 300 // un pelito adelantado se lee mejor
        val l = lines
        var idx = -1
        for (i in l.indices) if (l[i].timeMs <= pos) idx = i else break
        return idx
    }

    private fun fetchLyrics() {
        val myId = ++requestId
        val t = title
        val a = artist
        val d = durationMs
        lines = emptyList()
        status = "Buscando letra…"
        Thread {
            val result = try { Lrclib.find(t, a, d) } catch (e: Exception) { null }
            main.post {
                if (myId != requestId) return@post
                if (result.isNullOrEmpty()) {
                    status = "No encontré letra sincronizada"
                } else {
                    lines = result
                    status = ""
                }
            }
        }.start()
    }
}

/** Letras gratis y sincronizadas de lrclib.net */
object Lrclib {
    private const val UA = "LetraEnVivo/0.1 (uso personal)"

    fun find(title: String, artist: String, durationMs: Long): List<NowPlaying.Line>? {
        // 1) búsqueda exacta
        val secs = durationMs / 1000
        var url = "https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}" +
                (if (secs > 0) "&duration=$secs" else "")
        get(url)?.let { JSONObject(it).optString("syncedLyrics").takeIf { s -> s.isNotBlank() && s != "null" } }
            ?.let { return parse(it) }

        // 2) búsqueda flexible con el título limpio ("- Remastered", "(feat. ...)")
        val clean = title.replace(Regex("\\s[-–].*$"), "").replace(Regex("\\s*[(\\[].*?[)\\]]"), "").trim()
        url = "https://lrclib.net/api/search?track_name=${enc(clean)}&artist_name=${enc(artist)}"
        val arr = get(url)?.let { JSONArray(it) } ?: return null
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i).optString("syncedLyrics")
            if (s.isNotBlank() && s != "null") return parse(s)
        }
        return null
    }

    private fun parse(lrc: String): List<NowPlaying.Line> {
        val tag = Regex("\\[(\\d+):(\\d+(?:\\.\\d+)?)]")
        val out = mutableListOf<NowPlaying.Line>()
        for (raw in lrc.lines()) {
            val tags = tag.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val text = raw.substring(tags.last().range.last + 1).trim()
            for (m in tags) {
                val ms = m.groupValues[1].toLong() * 60000 + (m.groupValues[2].toDouble() * 1000).toLong()
                out += NowPlaying.Line(ms, text.ifEmpty { "♪" })
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", UA)
        c.connectTimeout = 8000
        c.readTimeout = 8000
        return try {
            if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null
        } finally {
            c.disconnect()
        }
    }
}
