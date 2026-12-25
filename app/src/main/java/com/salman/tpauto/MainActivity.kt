package com.salman.tpauto

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val projectionRequest = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#14101F"))
            setPadding(48, 64, 48, 48)
        }
        val title = TextView(this).apply {
            text = "Teen Patti Auto"
            setTextColor(Color.WHITE)
            textSize = 26f
        }
        root.addView(title)
        val help = TextView(this).apply {
            text = "1. Pehle overlay permission do\n" +
                "2. Phir Start dabao aur screen permission do\n" +
                "3. StreamKar mein Teen Patti khol kar chhor do\n" +
                "4. Upar floating panel Pot aur andaza dikhayega\n" +
                "5. Round khatam ho to panel par winner wala button dabao"
            setTextColor(Color.parseColor("#B9B0D6"))
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        root.addView(help)

        val overlayBtn = Button(this).apply {
            text = "1. Overlay permission do"
            setOnClickListener {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        root.addView(overlayBtn)

        val startBtn = Button(this).apply {
            text = "2. Start karo (screen permission)"
            setOnClickListener {
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(mgr.createScreenCaptureIntent(), projectionRequest)
            }
        }
        root.addView(startBtn)

        val stopBtn = Button(this).apply {
            text = "Band karo"
            setOnClickListener {
                startService(Intent(this@MainActivity, CaptureService::class.java).apply {
                    action = CaptureService.ACTION_STOP
                })
                refresh()
            }
        }
        root.addView(stopBtn)

        val clearBtn = Button(this).apply {
            text = "Data clear karo"
            setOnClickListener {
                Store.clear(this@MainActivity)
                refresh()
                Toast.makeText(this@MainActivity, "Data clear ho gaya", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(clearBtn)

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(0, 32, 0, 0)
        }
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private val refresher = object : Runnable {
        override fun run() {
            if (::status.isInitialized) refresh()
            status.postDelayed(this, 2000)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) {
            refresh()
            status.removeCallbacks(refresher)
            status.postDelayed(refresher, 2000)
        }
    }

    override fun onPause() {
        super.onPause()
        if (::status.isInitialized) status.removeCallbacks(refresher)
    }

    private fun refresh() {
        val seq = Store.seq(this)
        val pred = Predictor.predict(seq, null)
        val chairs = charArrayOf('A', 'B', 'C')
        val best = pred.indices.maxByOrNull { pred[it] } ?: 0
        val prefs = getSharedPreferences("tpauto", MODE_PRIVATE)
        val err = prefs.getString("last_error", "") ?: ""
        val winsFound = prefs.getInt("last_wins_found", 0)
        val lastSeq = prefs.getString("last_record_seq", "") ?: ""
        val ocrText = prefs.getString("last_ocr_text", "") ?: ""
        status.text = (if (err.isNotEmpty()) "Aakhri error: $err\n" else "") +
            "Data: ${seq.length} rounds\n" +
            "Sequence: ${seq.takeLast(60)}\n" +
            "Andaza: ${chairs[best]} (${(pred[best] * 100).toInt()}%)  " +
            "A ${(pred[0] * 100).toInt()}% B ${(pred[1] * 100).toInt()}% C ${(pred[2] * 100).toInt()}%\n" +
            "Signal: ${Predictor.signal(seq, pred)}\n" +
            "Record screen par Win mile: $winsFound" +
            if (lastSeq.isNotEmpty()) "\nAakhri Record sequence: $lastSeq" else "" +
            if (ocrText.isNotEmpty()) "\n\nApp screen par ye parh raha hai:\n$ocrText" else ""
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == projectionRequest && resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_DATA, data)
            }
            startForegroundService(intent)
            Toast.makeText(this, "Chal gaya, ab game kholo", Toast.LENGTH_LONG).show()
        } else if (requestCode == projectionRequest) {
            Toast.makeText(this, "Screen permission nahi mili", Toast.LENGTH_SHORT).show()
        }
    }
}
