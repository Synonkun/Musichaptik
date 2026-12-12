package id.musichaptic

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.audiofx.Visualizer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

class HapticService : Service() {

    companion object {
        const val ACTION_START = "id.musichaptic.START"
        const val ACTION_STOP = "id.musichaptic.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_MODE = "mode"
        const val MODE_VIS = "vis"
        const val MODE_PROJ = "proj"
        private const val CHANNEL = "haptic"
        private const val SR = 44100
        private const val BLOCK = 512

        @Volatile var running = false
        @Volatile var status = "Berhenti"
        @Volatile var method = "-"
        @Volatile var pulses = 0
        @Volatile var energy = 0.0
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var visualizer: Visualizer? = null
    private var worker: Thread? = null
    private var scheduler: ScheduledExecutorService? = null
    private var visDetector: OnsetDetector? = null
    private lateinit var haptics: Haptics
    private lateinit var sp: SharedPreferences
    private lateinit var am: AudioManager

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START || running) return START_NOT_STICKY

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_VIS
        if (!startAsForeground(mode == MODE_PROJ)) {
            stopSelf()
            return START_NOT_STICKY
        }

        haptics = Haptics(this)
        sp = Prefs.sp(this)
        am = getSystemService(AudioManager::class.java)
        scheduler = Executors.newSingleThreadScheduledExecutor()
        pulses = 0
        energy = 0.0
        running = true

        val ok = if (mode == MODE_PROJ) {
            startProjection(intent.getIntExtra(EXTRA_CODE, 0), intent.getParcelableExtra<Intent>(EXTRA_DATA))
        } else {
            startVisualizer()
        }
        if (!ok) {
            running = false
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---------- Jalur 1: Visualizer (tanpa dialog bagikan layar) ----------

    private fun startVisualizer(): Boolean {
        return try {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val size = maxOf(range[0], minOf(range[1], 1024))
            v.setCaptureSize(size)
            val rate = Visualizer.getMaxCaptureRate()
            visDetector = OnsetDetector(rate / 1000.0, 2.0)
            val res = v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(vis: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                override fun onFftDataCapture(vis: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                    if (fft != null && running) onFft(fft, samplingRate)
                }
            }, rate, false, true)
            if (res != Visualizer.SUCCESS) {
                v.release()
                status = "Visualizer ditolak sistem. Centang 'Pakai bagikan layar' lalu Mulai lagi."
                return false
            }
            v.setEnabled(true)
            visualizer = v
            method = "Visualizer (tanpa dialog)"
            status = "Aktif"
            true
        } catch (e: Exception) {
            status = "Visualizer gagal (${e.javaClass.simpleName}). Centang 'Pakai bagikan layar' lalu Mulai lagi."
            false
        }
    }

    private fun onFft(fft: ByteArray, samplingRateMilliHz: Int) {
        val det = visDetector ?: return
        val n = fft.size
        if (n < 8) return
        val binHz = samplingRateMilliHz / 1000.0 / n
        val cutoff = cutoffHz()
        var sum = 0.0
        var k = 1
        while (k < n / 2) {
            if (k * binHz - binHz / 2 >= cutoff) break
            val re = fft[2 * k].toInt()
            val im = fft[2 * k + 1].toInt()
            sum += (re * re + im * im).toDouble()
            k++
        }
        onEnergy(sqrt(sum), det)
    }

    // ---------- Jalur 2: bagikan layar (AudioPlaybackCapture) ----------

    @SuppressLint("MissingPermission")
    private fun startProjection(code: Int, data: Intent?): Boolean {
        if (data == null) {
            status = "Izin tangkap audio hilang"
            return false
        }
        return try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val proj = mpm.getMediaProjection(code, data)
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { stopSelf() }
                }
            }, main)
            projection = proj

            val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SR)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val rec = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(maxOf(minBuf, 4096) * 2)
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            record = rec
            method = "Bagikan layar"
            status = "Aktif"
            worker = Thread { projectionLoop(rec) }.also { it.start() }
            true
        } catch (e: Exception) {
            status = "Gagal tangkap audio: ${e.javaClass.simpleName}"
            false
        }
    }

    private fun projectionLoop(rec: AudioRecord) {
        val filter = BassFilter(SR)
        val det = OnsetDetector(SR / BLOCK.toDouble(), 0.008)
        val buf = ShortArray(BLOCK)
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) {
                    Thread.sleep(5)
                    continue
                }
                filter.setCutoff(cutoffHz())
                onEnergy(filter.rms(buf, n), det)
            }
        } catch (e: Exception) {
            status = "Error: ${e.javaClass.simpleName}"
        } finally {
            try { rec.stop() } catch (e: Exception) { }
            rec.release()
        }
    }

    // ---------- Bagian bersama ----------

    private fun cutoffHz(): Int = 60 + sp.getInt(Prefs.CUTOFF, Prefs.D_CUTOFF)

    private fun onEnergy(e: Double, det: OnsetDetector) {
        energy = e
        val hz = cutoffHz()
        val factor = 3.0 - 1.8 * sp.getInt(Prefs.SENS, Prefs.D_SENS) / 100.0
        // Makin tinggi batas bass, makin renggang jarak hentakan,
        // supaya dengung motor tidak mengganggu suara musik.
        val minInterval = 100L + (hz - 60) / 2
        var level = det.update(e, factor, SystemClock.elapsedRealtime(), minInterval)
        if (level <= 0.0) return

        level *= sp.getInt(Prefs.STRENGTH, Prefs.D_STRENGTH) / 50.0
        if (sp.getBoolean(Prefs.VOLUME, true)) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max > 0) {
                level *= am.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / max
            }
        }
        level = level.coerceIn(0.0, 1.0)
        if (level < 0.05) return

        pulses++
        val lv = level
        val delay = sp.getInt(Prefs.DELAY, Prefs.D_DELAY)
        if (delay > 0) {
            try {
                scheduler?.schedule(Runnable { haptics.pulse(lv) }, delay.toLong(), TimeUnit.MILLISECONDS)
            } catch (ex: Exception) {
            }
        } else {
            haptics.pulse(lv)
        }
    }

    private fun startAsForeground(projectionMode: Boolean): Boolean {
        return try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Haptik Musik", NotificationManager.IMPORTANCE_LOW)
            )
            val open = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val stop = PendingIntent.getService(
                this, 1,
                Intent(this, HapticService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(this, CHANNEL)
                .setContentTitle("Haptik Musik aktif")
                .setContentText("Getaran mengikuti bass")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentIntent(open)
                .addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                        "Stop", stop
                    ).build()
                )
                .setOngoing(true)
                .build()
            val type = if (projectionMode) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(1, n, type)
            true
        } catch (e: Exception) {
            status = "Gagal jadi layanan latar: ${e.javaClass.simpleName}"
            false
        }
    }

    override fun onDestroy() {
        val was = running
        running = false
        if (was) status = "Berhenti"
        try {
            visualizer?.setEnabled(false)
            visualizer?.release()
        } catch (e: Exception) {
        }
        visualizer = null
        scheduler?.shutdownNow()
        try { projection?.stop() } catch (e: Exception) { }
        projection = null
        if (::haptics.isInitialized) haptics.cancel()
        super.onDestroy()
    }
}
