package id.musichaptic

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val reqPerm = 1
    private val reqProj = 2
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private val haptics by lazy { Haptics(this) }

    private val refresh = object : Runnable {
        override fun run() {
            val amp = if (haptics.hasAmplitude) "ya" else "tidak (kekuatan lewat durasi)"
            val energy = String.format("%.1f", HapticService.energy)
            statusView.text = "Status: ${HapticService.status}\n" +
                "Metode: ${HapticService.method}\n" +
                "Hentakan terkirim: ${HapticService.pulses}\n" +
                "Energi bass: $energy\n" +
                "Kontrol kekuatan getar: $amp"
            handler.postDelayed(this, 500)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Haptik Musik"
            textSize = 24f
        })

        statusView = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(statusView)

        root.addView(Button(this).apply {
            text = "Mulai"
            setOnClickListener { start() }
        })
        root.addView(Button(this).apply {
            text = "Berhenti"
            setOnClickListener {
                startService(
                    Intent(this@MainActivity, HapticService::class.java)
                        .setAction(HapticService.ACTION_STOP)
                )
            }
        })
        root.addView(Button(this).apply {
            text = "Tes getar"
            setOnClickListener { testPulse() }
        })

        addSlider(root, "Kekuatan", Prefs.STRENGTH, 100, Prefs.D_STRENGTH) { "$it%" }
        addSlider(root, "Sensitivitas", Prefs.SENS, 100, Prefs.D_SENS) { "$it%" }
        addSlider(root, "Batas bass", Prefs.CUTOFF, 190, Prefs.D_CUTOFF) { "${60 + it} Hz" }
        root.addView(TextView(this).apply {
            text = "Batas bass tidak mengubah suara musik. Makin tinggi, getar makin sering " +
                "dan dengung motor makin terdengar."
            textSize = 12f
        })
        addSlider(root, "Delay (Bluetooth)", Prefs.DELAY, 400, Prefs.D_DELAY) { "$it ms" }

        val sp = Prefs.sp(this)
        root.addView(CheckBox(this).apply {
            text = "Ikuti volume sistem"
            isChecked = sp.getBoolean(Prefs.VOLUME, true)
            setOnCheckedChangeListener { _, c -> sp.edit().putBoolean(Prefs.VOLUME, c).apply() }
        })
        root.addView(CheckBox(this).apply {
            text = "Pakai bagikan layar (cadangan jika Visualizer tidak bereaksi)"
            isChecked = sp.getBoolean(Prefs.PROJ, false)
            setOnCheckedChangeListener { _, c -> sp.edit().putBoolean(Prefs.PROJ, c).apply() }
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun addSlider(
        parent: LinearLayout, title: String, key: String,
        max: Int, def: Int, fmt: (Int) -> String
    ) {
        val sp = Prefs.sp(this)
        val label = TextView(this).apply { setPadding(0, dp(16), 0, 0) }
        val bar = SeekBar(this)
        bar.max = max
        bar.progress = sp.getInt(key, def)
        label.text = "$title: ${fmt(bar.progress)}"
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                label.text = "$title: ${fmt(p)}"
                sp.edit().putInt(key, p).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        parent.addView(label)
        parent.addView(bar)
    }

    private fun testPulse() {
        Thread {
            for (l in doubleArrayOf(0.2, 0.6, 1.0)) {
                haptics.pulse(l)
                Thread.sleep(500)
            }
        }.start()
    }

    private fun start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val perms = if (Build.VERSION.SDK_INT >= 33)
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            else arrayOf(Manifest.permission.RECORD_AUDIO)
            requestPermissions(perms, reqPerm)
            return
        }
        if (Prefs.sp(this).getBoolean(Prefs.PROJ, false)) {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val intent = if (Build.VERSION.SDK_INT >= 34)
                mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else mpm.createScreenCaptureIntent()
            @Suppress("DEPRECATION")
            startActivityForResult(intent, reqProj)
        } else {
            launch(HapticService.MODE_VIS, 0, null)
        }
    }

    private fun launch(mode: String, code: Int, data: Intent?) {
        val i = Intent(this, HapticService::class.java)
            .setAction(HapticService.ACTION_START)
            .putExtra(HapticService.EXTRA_MODE, mode)
        if (data != null) {
            i.putExtra(HapticService.EXTRA_CODE, code)
            i.putExtra(HapticService.EXTRA_DATA, data)
        }
        startForegroundService(i)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == reqPerm) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                start()
            } else {
                Toast.makeText(this, "Izin audio diperlukan", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqProj) {
            if (resultCode == RESULT_OK && data != null) {
                launch(HapticService.MODE_PROJ, resultCode, data)
            } else {
                Toast.makeText(this, "Izin tangkap audio ditolak", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }
}
