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

// v22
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
            text = "Teen Patti Auto v${BuildConfig.VERSION_CODE}"
            setTextColor(Color.WHITE)
            textSize = 26f
        }
        root.addView(title)
        val help = TextView(this).apply {
            text = "1. Allow overlay permission\n" +
                "2. Tap Start and allow screen capture\n" +
                "3. Open Teen Patti in StreamKar and leave it\n" +
                "4. The floating panel shows data and prediction\n" +
                "5. Open Record after a round, winners save automatically"
            setTextColor(Color.parseColor("#B9B0D6"))
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        root.addView(help)

        val overlayBtn = Button(this).apply {
            text = "1. Allow overlay permission"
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
            text = "2. Start (screen permission)"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity,
                        "Allow overlay permission first (button 1)", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(mgr.createScreenCaptureIntent(), projectionRequest)
            }
        }
        root.addView(startBtn)

        val stopBtn = Button(this).apply {
            text = "Stop"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
                refresh()
            }
        }
        root.addView(stopBtn)

        val clearBtn = Button(this).apply {
            text = "Clear data"
            setOnClickListener {
                Store.clear(this@MainActivity)
                refresh()
                Toast.makeText(this@MainActivity, "Data cleared", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(clearBtn)

        val updateBtn = Button(this).apply {
            text = "Check for update"
            setOnClickListener { Updater.check(this@MainActivity, silent = false) }
        }
        root.addView(updateBtn)

        val copyBtn = Button(this).apply {
            text = "Copy stored sequence"
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("sequence", Store.seq(this@MainActivity)))
                Toast.makeText(this@MainActivity, "Sequence copied", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(copyBtn)
        val deleteBtn = Button(this).apply {
            text = "Delete last round"
            setOnClickListener { Store.deleteLast(this@MainActivity); refresh() }
        }
        root.addView(deleteBtn)
        val csvBtn = Button(this).apply {
            text = "Copy data as CSV"
            setOnClickListener {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("csv", Store.csv(this@MainActivity)))
                Toast.makeText(this@MainActivity, "CSV copied", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(csvBtn)

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(0, 32, 0, 0)
        }
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2001)
        }
        refresh()
        Updater.check(this, silent = true)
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
        Updater.check(this, silent = true)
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
        status.text = (if (err.isNotEmpty()) "Last error: $err\n" else "") +
            "Stored rounds: ${seq.length}\n" +
            "Sequence: ${seq.takeLast(60)}\n" +
            "Prediction: ${chairs[best]} (${(pred[best] * 100).toInt()}%)  " +
            "A ${(pred[0] * 100).toInt()}% B ${(pred[1] * 100).toInt()}% C ${(pred[2] * 100).toInt()}%\n" +
            "Signal: ${Predictor.signal(seq, pred)}\n" +
            Store.hitStats(this) + "\n" +
            "Win marks found on Record: $winsFound" +
            if (lastSeq.isNotEmpty()) "\nLast Record sequence: $lastSeq" else "" +
            if (ocrText.isNotEmpty()) "\n\nText read from screen:\n$ocrText" else ""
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
            Toast.makeText(this, "Running. Now open the game", Toast.LENGTH_LONG).show()
        } else if (requestCode == projectionRequest) {
            Toast.makeText(this, "Screen permission denied", Toast.LENGTH_SHORT).show()
        }
    }
}
