package id.musichaptic

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Getaran lewat API standar Android (tanpa root).
 * Kalau HP mendukung kontrol amplitudo, kekuatan diatur lewat amplitudo.
 * Kalau tidak, kekuatan ditiru lewat durasi hentakan.
 */
class Haptics(context: Context) {

    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            legacyVibrator(context)
        }

    val hasAmplitude: Boolean = vibrator.hasAmplitudeControl()

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    /** level 0.0 .. 1.0 */
    fun pulse(level: Double) {
        val l = level.coerceIn(0.0, 1.0)
        val effect = if (hasAmplitude) {
            val dur = 60L + (20 * l).toLong()
            val amp = (30 + 225 * l).toInt().coerceIn(1, 255)
            VibrationEffect.createOneShot(dur, amp)
        } else {
            val dur = 40L + (40 * l).toLong()
            VibrationEffect.createOneShot(dur, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        vibrate(effect)
    }

    fun cancel() {
        try {
            vibrator.cancel()
        } catch (e: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(effect: VibrationEffect) {
        try {
            vibrator.vibrate(effect, attrs)
        } catch (e: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyVibrator(c: Context): Vibrator =
        c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
}
