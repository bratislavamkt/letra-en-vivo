package uy.marce.letras

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Reconoce canciones con los servidores de Shazam (no oficial).
 * El cálculo de la "huella" es una traducción a Kotlin del proyecto SongRec
 * (https://github.com/marin-m/SongRec, licencia GPL-3.0).
 * Puede dejar de andar si Shazam cambia algo de su lado.
 */
object Shazam {

    data class Match(
        val title: String,
        val artist: String,
        val album: String,
        val year: String,
        val coverUrl: String?,
        /** En qué milisegundo de la canción empezaba la grabación. */
        val offsetMs: Long
    )

    /** samples: audio mono, 16 kHz, 16 bits. Devuelve null si no reconoce nada (por ej. un locutor hablando). */
    fun recognize(samples: ShortArray): Match? {
        val sig = Fingerprint.make(samples)
        val uri = "data:audio/vnd.shazam.sig;base64," + Base64.encodeToString(sig.encode(), Base64.NO_WRAP)
        val now = System.currentTimeMillis()
        val body = JSONObject()
            .put("geolocation", JSONObject().put("altitude", 300).put("latitude", -34.9).put("longitude", -56.2))
            .put("signature", JSONObject()
                .put("samplems", (samples.size / 16).toLong())
                .put("timestamp", now)
                .put("uri", uri))
            .put("timestamp", now)
            .put("timezone", TimeZone.getDefault().id)
            .toString()

        val u1 = UUID.randomUUID().toString().uppercase()
        val u2 = UUID.randomUUID().toString()
        val url = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/$u1/$u2" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"

        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 10000
        c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 13; Pixel 6 Build/TQ3A.230901.001)")
        c.setRequestProperty("Content-Language", "en_US")
        c.setRequestProperty("Content-Type", "application/json")
        val txt = try {
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode != 200) return null
            c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }

        val json = JSONObject(txt)
        val matches = json.optJSONArray("matches")
        if (matches == null || matches.length() == 0) return null
        val track = json.optJSONObject("track") ?: return null
        val offsetSec = matches.getJSONObject(0).optDouble("offset", 0.0)

        var album = ""
        var year = ""
        val sections = track.optJSONArray("sections")
        if (sections != null) {
            for (i in 0 until sections.length()) {
                val meta = sections.getJSONObject(i).optJSONArray("metadata") ?: continue
                for (j in 0 until meta.length()) {
                    val m = meta.getJSONObject(j)
                    when (m.optString("title")) {
                        "Album" -> album = m.optString("text")
                        "Released" -> year = m.optString("text").take(4)
                    }
                }
            }
        }
        val cover = track.optJSONObject("images")?.optString("coverart")?.takeIf { it.isNotBlank() }
        return Match(
            title = track.optString("title"),
            artist = track.optString("subtitle"),
            album = album,
            year = year,
            coverUrl = cover,
            offsetMs = (offsetSec * 1000).toLong()
        )
    }
}

/** Huella de audio estilo Shazam (traducción de SongRec, src/core/fingerprinting/algorithm.rs). */
private class Fingerprint(private val numberSamples: Int) {
    private class Peak(val pass: Int, val magnitude: Int, val bin: Int)

    private val bands = Array(4) { ArrayList<Peak>() }

    private val ring = ShortArray(2048)
    private var ringIndex = 0
    private val re = DoubleArray(2048)
    private val im = DoubleArray(2048)
    private val fftOut = Array(256) { FloatArray(1025) }
    private var fftIndex = 0
    private val spread = Array(256) { FloatArray(1025) }
    private var spreadIndex = 0
    private var spreadDone = 0

    companion object {
        private val HANNING = FloatArray(2048) { i -> (0.5 - 0.5 * cos(2 * PI * (i + 1) / 2049.0)).toFloat() }

        fun make(samples: ShortArray): Fingerprint {
            val f = Fingerprint(samples.size)
            val chunk = ShortArray(128)
            var i = 0
            while (i + 128 <= samples.size) {
                System.arraycopy(samples, i, chunk, 0, 128)
                f.doFft(chunk)
                f.doSpreading()
                f.spreadDone++
                if (f.spreadDone >= 46) f.doPeaks()
                i += 128
            }
            return f
        }
    }

    private fun doFft(chunk: ShortArray) {
        System.arraycopy(chunk, 0, ring, ringIndex, 128)
        ringIndex = (ringIndex + 128) and 2047
        for (k in 0 until 2048) {
            re[k] = ring[(k + ringIndex) and 2047] * HANNING[k].toDouble()
            im[k] = 0.0
        }
        fft(re, im)
        val out = fftOut[fftIndex]
        for (k in 0..1024) {
            out[k] = max(((re[k] * re[k] + im[k] * im[k]) / (1 shl 17)).toFloat(), 0.0000000001f)
        }
        fftIndex = (fftIndex + 1) and 255
    }

    private fun doSpreading() {
        val real = fftOut[(fftIndex - 1) and 255]
        val s = spread[spreadIndex]
        System.arraycopy(real, 0, s, 0, 1025)
        for (p in 0..1022) s[p] = max(max(s[p], s[p + 1]), s[p + 2])
        val copy = s.copyOf()
        for (p in 0..1024) {
            for (former in intArrayOf(1, 3, 6)) {
                val f = spread[(spreadIndex - former) and 255]
                f[p] = max(f[p], copy[p])
            }
        }
        spreadIndex = (spreadIndex + 1) and 255
    }

    private fun doPeaks() {
        val f46 = fftOut[(fftIndex - 46) and 255]
        val s49 = spread[(spreadIndex - 49) and 255]
        for (bin in 10..1014) {
            if (f46[bin] < 1f / 64f || f46[bin] < s49[bin - 1]) continue
            var maxN = 0f
            for (o in intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)) maxN = max(maxN, s49[bin + o])
            if (f46[bin] <= maxN) continue
            var maxOther = maxN
            for (o in intArrayOf(-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249)) {
                maxOther = max(maxOther, spread[(spreadIndex + o) and 255][bin - 1])
            }
            if (f46[bin] <= maxOther) continue

            val pass = spreadDone - 46
            val mag = max(ln(f46[bin]), 1f / 64f) * 1477.3f + 6144f
            val before = max(ln(f46[bin - 1]), 1f / 64f) * 1477.3f + 6144f
            val after = max(ln(f46[bin + 1]), 1f / 64f) * 1477.3f + 6144f
            val v1 = mag * 2f - before - after
            val v2 = (after - before) * 32f / v1
            val v2i = if (v2.isNaN()) 0 else v2.toInt()
            val corrected = (bin * 64 + v2i) and 0xFFFF
            val hz = corrected * (16000f / 2f / 1024f / 64f)
            val band = when (hz.toInt()) {
                in 250..519 -> 0
                in 520..1449 -> 1
                in 1450..3499 -> 2
                in 3500..5500 -> 3
                else -> continue
            }
            bands[band].add(Peak(pass, mag.toInt().coerceIn(0, 65535), corrected))
        }
    }

    /** Formato binario de la firma (SongRec, signature_format.rs). */
    fun encode(): ByteArray {
        val peaksData = ArrayList<Pair<Int, ByteArray>>()
        for ((b, peaks) in bands.withIndex()) {
            if (peaks.isEmpty()) continue
            val buf = ByteBuffer.allocate(peaks.size * 10 + 16).order(ByteOrder.LITTLE_ENDIAN)
            var pass = 0
            for (p in peaks) {
                if (p.pass - pass >= 255) {
                    buf.put(0xff.toByte())
                    buf.putInt(p.pass)
                    pass = p.pass
                }
                buf.put((p.pass - pass).toByte())
                buf.putShort(p.magnitude.toShort())
                buf.putShort(p.bin.toShort())
                pass = p.pass
            }
            peaksData.add(b to buf.array().copyOf(buf.position()))
        }
        var total = 56
        for ((_, d) in peaksData) total += 8 + d.size + (4 - d.size % 4) % 4

        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0xcafe2580.toInt())
        out.putInt(0) // crc
        out.putInt(total - 48)
        out.putInt(0x94119c00.toInt())
        out.putInt(0); out.putInt(0); out.putInt(0)
        out.putInt(3 shl 27) // 16000 Hz
        out.putInt(0); out.putInt(0)
        out.putInt(numberSamples + (16000 * 0.24).toInt())
        out.putInt((15 shl 19) + 0x40000)
        out.putInt(0x40000000)
        out.putInt(total - 48)
        for ((b, d) in peaksData) {
            out.putInt(0x60030040 + b)
            out.putInt(d.size)
            out.put(d)
            repeat((4 - d.size % 4) % 4) { out.put(0) }
        }
        val bytes = out.array()
        val crc = CRC32()
        crc.update(bytes, 8, bytes.size - 8)
        ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc.value.toInt())
        return bytes
    }

    /** FFT compleja in-place de 2048 puntos (radix 2). */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
