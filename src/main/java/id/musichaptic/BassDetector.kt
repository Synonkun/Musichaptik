package id.musichaptic

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** Low-pass biquad + RMS. Dipakai pada jalur "bagikan layar" (data PCM). */
class BassFilter(private val sampleRate: Int) {
    private var b0 = 0.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0
    private var cutoff = -1

    fun setCutoff(hz: Int) {
        if (hz == cutoff) return
        cutoff = hz
        val w0 = 2.0 * PI * hz / sampleRate
        val cosW = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.7071)
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW) / 2.0) / a0
        b1 = (1.0 - cosW) / a0
        b2 = b0
        a1 = (-2.0 * cosW) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun rms(buf: ShortArray, n: Int): Double {
        var sum = 0.0
        for (i in 0 until n) {
            val x = buf[i] / 32768.0
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            sum += y * y
        }
        return sqrt(sum / n)
    }
}

/**
 * Deteksi hentakan dari deret energi: bandingkan energi sekarang dengan
 * rata-rata berjalan. Mengembalikan intensitas 0..1, atau 0.0 kalau bukan hentakan.
 */
class OnsetDetector(blocksPerSecond: Double, private val floor: Double) {
    private val avgAlpha = 1.0 - exp(-1.0 / (blocksPerSecond * 0.5))
    private val peakDecay = exp(ln(0.8) / blocksPerSecond)
    private var avg = 0.0
    private var peak = floor * 3.0
    private var prev = 0.0
    private var last = 0L

    fun update(e: Double, factor: Double, now: Long, minIntervalMs: Long): Double {
        peak = maxOf(e, peak * peakDecay, floor * 3.0)
        var out = 0.0
        if (e > floor && e > avg * factor && e > prev && now - last >= minIntervalMs) {
            out = (e / peak).coerceIn(0.0, 1.0)
            last = now
        }
        avg += avgAlpha * (e - avg)
        prev = e
        return out
    }
}
