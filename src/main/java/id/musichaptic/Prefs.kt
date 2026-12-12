package id.musichaptic

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val STRENGTH = "strength"   // 0..100, 50 = normal
    const val SENS = "sens"           // 0..100
    const val CUTOFF = "cutoff"       // 0..190, frekuensi = 60 + nilai (Hz)
    const val DELAY = "delay"         // 0..400 ms (untuk Bluetooth)
    const val VOLUME = "volume"       // ikuti volume sistem
    const val PROJ = "proj"           // paksa metode bagikan layar

    const val D_STRENGTH = 50
    const val D_SENS = 60
    const val D_CUTOFF = 10           // 70 Hz
    const val D_DELAY = 0

    fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("haptic", Context.MODE_PRIVATE)
}
