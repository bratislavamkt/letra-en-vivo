package uy.marce.letras

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Sabe qué está sonando (Spotify primero), en qué segundo va, la portada, el álbum y la letra. */
object NowPlaying {

    data class Line(val timeMs: Long, val text: String)

    @Volatile var title = ""
    @Volatile var artist = ""
    @Volatile var album = ""
    @Volatile var year = ""
    @Volatile var art: Bitmap? = null
    @Volatile var blurred: Bitmap? = null
    @Volatile var status = "Poné un tema en Spotify o YouTube"
    @Volatile var lines: List<Line> = emptyList()

    /** Corrimiento de la letra en ms. Negativo = la letra va más tarde. */
    @Volatile var offsetMs = -400L
    @Volatile var offsetShownAt = 0L

    @Volatile var durationMs = 0L
    private var positionMs = 0L
    private var lastUpdate = 0L
    private var speed = 1f
    @Volatile var playing = false
        private set

    private var started = false
    private var appCtx: Context? = null
    private var controller: MediaController? = null
    private var requestId = 0
    private val main = Handler(Looper.getMainLooper())

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = readMetadata(metadata)
        override fun onPlaybackStateChanged(state: PlaybackState?) = readState(state)
    }

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (appCtx == null) {
            appCtx = app
            offsetMs = app.getSharedPreferences("letra", 0).getLong("offset", -400L)
        }
        if (started) return
        val msm = app.getSystemService(MediaSessionManager::class.java)
        val comp = ComponentName(app, NowPlayingListener::class.java)
        try {
            val sessions = msm.getActiveSessions(comp)
            msm.addOnActiveSessionsChangedListener({ list -> pick(list ?: emptyList()) }, comp, main)
            started = true
            pick(sessions)
            // Cada 2 segundos me fijo si cambió la app que está sonando (Spotify ↔ YouTube)
            main.postDelayed(object : Runnable {
                override fun run() {
                    try { pick(msm.getActiveSessions(comp)) } catch (e: Exception) { }
                    main.postDelayed(this, 2000)
                }
            }, 2000)
        } catch (e: SecurityException) {
            status = "Falta el permiso: abrí la app en el celular"
        }
    }

    fun shiftOffset(delta: Long) {
        offsetMs += delta
        offsetShownAt = SystemClock.uptimeMillis()
        appCtx?.getSharedPreferences("letra", 0)?.edit()?.putLong("offset", offsetMs)?.apply()
    }

    // ---------------- Modo radio (micrófono + Shazam) ----------------

    /** Cuando está prendido, se ignora Spotify/YouTube y manda lo que reconoce el micrófono. */
    @Volatile var radioMode = false
        private set

    fun setRadioMode(on: Boolean) {
        main.post {
            radioMode = on
            controller?.unregisterCallback(callback)
            controller = null
            clearSong(if (on) "Radio: escuchando…" else "Poné un tema en Spotify o YouTube")
        }
    }

    fun radioStatus(text: String) {
        main.post { if (radioMode && title.isEmpty()) status = text }
    }

    /** Shazam reconoció algo. recordedAt = cuándo empezó la grabación (elapsedRealtime). */
    fun radioMatch(m: Shazam.Match, recordedAt: Long) {
        main.post {
            if (!radioMode) return@post
            if (m.title == title && m.artist == artist) {
                // Mismo tema: solo corrijo en qué parte va
                positionMs = m.offsetMs
                lastUpdate = recordedAt
                playing = true
                return@post
            }
            clearSong("")
            title = m.title
            artist = m.artist
            album = m.album
            year = m.year
            positionMs = m.offsetMs
            lastUpdate = recordedAt
            speed = 1f
            playing = true
            fetchLyrics()
            if (year.isEmpty()) fetchYear()
            m.coverUrl?.let { fetchArt(it) }
        }
    }

    /** Locutor, tanda o fin del tema: no muestro letra. */
    fun radioClear() {
        main.post { if (radioMode && title.isNotEmpty()) clearSong("Radio: escuchando…") }
    }

    fun radioSongOver(): Boolean {
        if (!radioMode || title.isEmpty()) return false
        val pos = positionNow()
        val l = lines
        return (durationMs > 0 && pos >= durationMs - 500) ||
            (l.isNotEmpty() && pos > l.last().timeMs + 25000)
    }

    private fun clearSong(newStatus: String) {
        requestId++ // descarta búsquedas de letra en curso
        title = ""; artist = ""; album = ""; year = ""
        art = null; artSource = null; blurred = null
        lines = emptyList()
        durationMs = 0; positionMs = 0; playing = false
        status = newStatus
    }

    private fun pick(list: List<MediaController>) {
        if (radioMode) return
        // Prioridad: lo que esté sonando ahora; si nada suena, Spotify; si no, cualquiera
        val chosen = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.packageName == "com.spotify.music" || it.packageName == "com.spotify.tv.android" }
            ?: list.firstOrNull()
        if (chosen?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(callback)
        controller = chosen
        if (chosen == null) {
            status = "Poné un tema en Spotify o YouTube"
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
        val bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val newSong = t != title || a != artist

        if (newSong) {
            title = t
            artist = a
            album = md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
            val y = md.getLong(MediaMetadata.METADATA_KEY_YEAR)
            year = if (y > 0) y.toString() else ""
            art = null
            artSource = null
            blurred = null
            fetchLyrics()
            if (year.isEmpty()) fetchYear()
        }

        if (bmp != null && bmp !== artSource) {
            applyArt(bmp)
        } else if (newSong && bmp == null) {
            val uri = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: md.getString(MediaMetadata.METADATA_KEY_ART_URI)
            if (uri != null) fetchArt(uri)
        }
    }

    private var artSource: Bitmap? = null

    private fun applyArt(bmp: Bitmap) {
        artSource = bmp
        // La pantalla del auto dibuja "por software": no acepta imágenes de tipo HARDWARE
        val safe = if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
        art = safe
        blurred = try { Blur.make(safe) } catch (e: Exception) { null }
    }

    private fun fetchArt(uri: String) {
        val forTitle = title
        val ctx = appCtx
        Thread {
            val bmp = try {
                if (uri.startsWith("http")) {
                    URL(uri).openStream().use { BitmapFactory.decodeStream(it) }
                } else {
                    ctx?.contentResolver?.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }
                }
            } catch (e: Exception) { null }
            if (bmp != null) main.post { if (title == forTitle) applyArt(bmp) }
        }.start()
    }

    private fun fetchYear() {
        val t = title
        val a = artist
        val al = album
        Thread {
            val y = try { Itunes.year(t, a, al) } catch (e: Exception) { null }
            if (y != null) main.post { if (title == t && artist == a) year = y }
        }.start()
    }

    fun reload() = fetchLyrics()

    fun positionNow(): Long {
        val p = if (playing) positionMs + ((SystemClock.elapsedRealtime() - lastUpdate) * speed).toLong()
        else positionMs
        return if (durationMs > 0) p.coerceIn(0, durationMs) else p.coerceAtLeast(0)
    }

    /** Índice de la línea que corresponde ahora (-1 si todavía no empezó). */
    fun currentIndex(): Int {
        val pos = positionNow() + offsetMs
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
                if (result == null || result.lines.isEmpty()) {
                    status = "No encontré letra sincronizada"
                } else {
                    lines = result.lines
                    if (durationMs <= 0 && result.durationMs > 0) durationMs = result.durationMs
                    status = ""
                }
            }
        }.start()
    }
}

/** Desenfoca apenas la portada para usarla de fondo (se tiene que reconocer). */
object Blur {
    fun make(src: Bitmap): Bitmap {
        val n = 160
        val small = Bitmap.createScaledBitmap(src, n, n, true)
        val px = IntArray(n * n)
        small.getPixels(px, 0, n, 0, 0, n, n)
        boxBlur(px, n, 3)
        val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, n, 0, 0, n, n)
        return out
    }

    private fun boxBlur(px: IntArray, n: Int, r: Int) {
        val tmp = IntArray(px.size)
        for (pass in 0..1) {
            val from = if (pass == 0) px else tmp
            val to = if (pass == 0) tmp else px
            for (y in 0 until n) for (x in 0 until n) {
                var rs = 0; var gs = 0; var bs = 0; var c = 0
                for (k in -r..r) {
                    val xx = if (pass == 0) (x + k).coerceIn(0, n - 1) else x
                    val yy = if (pass == 0) y else (y + k).coerceIn(0, n - 1)
                    val p = from[yy * n + xx]
                    rs += (p shr 16) and 0xff; gs += (p shr 8) and 0xff; bs += p and 0xff; c++
                }
                to[y * n + x] = (0xff shl 24) or ((rs / c) shl 16) or ((gs / c) shl 8) or (bs / c)
            }
        }
    }
}

/** Año del disco desde la búsqueda pública de Apple Music (gratis, sin cuenta). */
object Itunes {
    fun year(title: String, artist: String, album: String): String? {
        val term = URLEncoder.encode("$artist $title", "UTF-8")
        val txt = Http.get("https://itunes.apple.com/search?term=$term&entity=song&limit=10") ?: return null
        val arr = JSONObject(txt).optJSONArray("results") ?: return null
        var best: JSONObject? = null
        val albumL = album.lowercase().replace(Regex("\\s*[(\\[].*?[)\\]]"), "").trim()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val coll = o.optString("collectionName").lowercase()
            if (albumL.isNotEmpty() && coll.startsWith(albumL)) { best = o; break }
            if (best == null && o.optString("artistName").lowercase().contains(artist.lowercase())) best = o
        }
        val date = (best ?: return null).optString("releaseDate")
        return if (date.length >= 4) date.take(4) else null
    }
}

object Http {
    fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "LetraEnVivo/0.2 (uso personal)")
        c.connectTimeout = 8000
        c.readTimeout = 8000
        return try {
            if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null
        } finally {
            c.disconnect()
        }
    }
}

/** Letras gratis y sincronizadas de lrclib.net */
object Lrclib {
    class Found(val lines: List<NowPlaying.Line>, val durationMs: Long)

    fun find(title: String, artist: String, durationMs: Long): Found? {
        // 1) búsqueda exacta
        val secs = durationMs / 1000
        var url = "https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}" +
                (if (secs > 0) "&duration=$secs" else "")
        Http.get(url)?.let { found(JSONObject(it)) }?.let { return it }

        // 2) búsqueda flexible con el título limpio ("- Remastered", "(feat. ...)")
        val clean = title.replace(Regex("\\s[-–].*$"), "").replace(Regex("\\s*[(\\[].*?[)\\]]"), "").trim()
        url = "https://lrclib.net/api/search?track_name=${enc(clean)}&artist_name=${enc(artist)}"
        firstSynced(Http.get(url))?.let { return it }

        // 3) Títulos estilo YouTube: "Artista - Canción (Video Oficial)", canal "ArtistaVEVO" / "Artista - Topic"
        val yt = youtubeGuess(title, artist)
        url = "https://lrclib.net/api/search?q=${enc(yt)}"
        return firstSynced(Http.get(url))
    }

    private fun firstSynced(txt: String?): Found? {
        val arr = try { JSONArray(txt ?: return null) } catch (e: Exception) { return null }
        for (i in 0 until arr.length()) {
            found(arr.getJSONObject(i))?.let { return it }
        }
        return null
    }

    private fun found(o: JSONObject): Found? {
        val s = o.optString("syncedLyrics")
        if (s.isBlank() || s == "null") return null
        return Found(parse(s), (o.optDouble("duration", 0.0) * 1000).toLong())
    }

    /** Limpia un título de YouTube y devuelve "artista canción" para buscar. */
    fun youtubeGuess(title: String, channel: String): String {
        var t = title
            .replace(Regex("(?i)\\s*[(\\[][^)\\]]*(official|oficial|video|audio|lyric|letra|visualizer|hd|4k|live|en vivo)[^)\\]]*[)\\]]"), "")
            .replace(Regex("(?i)\\s+(ft\\.?|feat\\.?)\\s+.*$"), "")
            .replace("|", " ")
            .trim()
        val ch = channel.replace(Regex("(?i)vevo$"), "").replace(Regex("(?i)\\s*-\\s*topic$"), "").trim()
        if (!t.contains(" - ") && ch.isNotEmpty() && !t.lowercase().contains(ch.lowercase())) t = "$ch $t"
        return t.replace(" - ", " ")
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
}
