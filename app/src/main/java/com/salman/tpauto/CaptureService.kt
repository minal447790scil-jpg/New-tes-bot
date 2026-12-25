package com.salman.tpauto

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: LinearLayout? = null
    private var infoView: TextView? = null
    private var lastPot: IntArray? = null
    private var running = false
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    1, buildNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(1, buildNotification())
            }
        } catch (e: Exception) {
            logError("startForeground", e)
            startForeground(1, buildNotification())
        }
        if (data != null && resultCode != 0) {
            try {
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projection = mgr.getMediaProjection(resultCode, data)
                // Android 14+: VirtualDisplay se pehle callback lazmi hai, warna crash
                projection?.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        running = false
                    }
                }, handler)
                startCapture()
                showOverlay()
                running = true
                handler.post(captureLoop)
            } catch (e: Exception) {
                logError("capture start", e)
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val channelId = "tpauto"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Teen Patti Auto", NotificationManager.IMPORTANCE_LOW)
        )
        return Notification.Builder(this, channelId)
            .setContentTitle("Teen Patti Auto chal raha hai")
            .setContentText("Screen se Pot parh raha hai")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "tpauto", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, handler
        )
    }

    private val captureLoop = object : Runnable {
        override fun run() {
            if (!running) return
            grabAndRead()
            handler.postDelayed(this, 2500)
        }
    }

    private fun grabAndRead() {
        val image = try {
            imageReader?.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
            // OCR ke liye chhota karo, tez chalega
            val scaled = Bitmap.createScaledBitmap(cropped, cropped.width / 2, cropped.height / 2, true)
            recognizer.process(InputImage.fromBitmap(scaled, 0))
                .addOnSuccessListener { text -> parseText(text) }
        } catch (e: Exception) {
            // frame miss ho gaya, agla frame ayega
        } finally {
            image.close()
        }
    }

    private fun parseText(text: com.google.mlkit.vision.text.Text) {
        val potRegex = Regex("""(?i)Pot[:\s]*([0-9]{2,6})\s*K""")
        val found = mutableListOf<Pair<Int, Int>>() // x position to pot value
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val m = potRegex.find(line.text) ?: continue
                val value = m.groupValues[1].toIntOrNull() ?: continue
                val x = line.boundingBox?.centerX() ?: 0
                found.add(x to value)
            }
        }
        parseRecord(text)
        if (found.size >= 3) {
            val sorted = found.sortedBy { it.first }.take(3)
            lastPot = intArrayOf(sorted[0].second, sorted[1].second, sorted[2].second)
        }
        updateOverlay()
    }

    /** Record table: har line mein ek "Win" hota hai, us ki x position se chair pata chalti hai.
     *  Upar wali line sab se nayi hoti hai, is liye ulta karke chronological banate hain. */
    private fun parseRecord(text: com.google.mlkit.vision.text.Text) {
        data class WinMark(val x: Int, val y: Int)
        val wins = mutableListOf<WinMark>()
        var screenWidth = 0
        for (block in text.textBlocks) {
            for (line in block.lines) {
                for (el in line.elements) {
                    val box = el.boundingBox ?: continue
                    if (box.right > screenWidth) screenWidth = box.right
                    if (el.text.equals("Win", ignoreCase = true)) {
                        wins.add(WinMark(box.centerX(), box.centerY()))
                    }
                }
            }
        }
        if (wins.size < 3 || screenWidth == 0) return
        // ek hi line ke duplicate Win hatao (y qareeb ho to ek hi round)
        val rows = wins.sortedBy { it.y }.fold(mutableListOf<WinMark>()) { acc, w ->
            if (acc.none { kotlin.math.abs(it.y - w.y) < 18 }) acc.add(w)
            acc
        }
        val chairs = charArrayOf('A', 'B', 'C')
        val newestFirst = rows.map { w ->
            val idx = when {
                w.x < screenWidth / 3 -> 0
                w.x < screenWidth * 2 / 3 -> 1
                else -> 2
            }
            chairs[idx]
        }
        val chronological = newestFirst.reversed().joinToString("")
        Store.mergeSequence(this, chronological)
    }

    private fun showOverlay() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E61A1428"))
            setPadding(24, 16, 24, 16)
        }
        infoView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            text = "Pot parh raha hai..."
        }
        layout.addView(infoView)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (chair in charArrayOf('A', 'B', 'C')) {
            val btn = Button(this).apply {
                text = "$chair jeeta"
                setOnClickListener {
                    Store.addRound(this@CaptureService, chair, lastPot)
                    updateOverlay()
                }
            }
            row.addView(btn)
        }
        layout.addView(row)
        val stopBtn = Button(this).apply {
            text = "Band karo"
            setOnClickListener { stopSelf() }
        }
        layout.addView(stopBtn)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 80
        }
        try {
            wm.addView(layout, params)
            overlay = layout
        } catch (e: Exception) {
            // overlay permission nahi mili, capture phir bhi chalega
        }
    }

    private fun updateOverlay() {
        val seq = Store.seq(this)
        val pred = Predictor.predict(seq, lastPot)
        val chairs = charArrayOf('A', 'B', 'C')
        val best = pred.indices.maxByOrNull { pred[it] } ?: 0
        val potText = lastPot?.let { "Pot A ${it[0]}K  B ${it[1]}K  C ${it[2]}K" } ?: "Pot abhi nahi mila"
        infoView?.text = "$potText\n" +
            "Andaza: ${chairs[best]} (${(pred[best] * 100).toInt()}%)  " +
            "A ${(pred[0] * 100).toInt()}% B ${(pred[1] * 100).toInt()}% C ${(pred[2] * 100).toInt()}%\n" +
            "Signal: ${Predictor.signal(seq, pred)}  |  Data: ${seq.length} rounds"
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(captureLoop)
        overlay?.let {
            try {
                (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it)
            } catch (e: Exception) {
            }
        }
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        super.onDestroy()
    }

    private fun logError(where: String, e: Exception) {
        getSharedPreferences("tpauto", Context.MODE_PRIVATE).edit()
            .putString("last_error", where + ": " + e.javaClass.simpleName + " " + (e.message ?: ""))
            .apply()
    }

    companion object {
        const val ACTION_STOP = "com.salman.tpauto.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
    }
}
