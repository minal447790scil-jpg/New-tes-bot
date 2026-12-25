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

// build trigger
class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: LinearLayout? = null
    private var infoView: TextView? = null
    private var lastPot: IntArray? = null
    private var roundStartAt = 0L
    private var lastPotTotal = 0
    private var lockedPred: DoubleArray? = null
    private var lockedForRound = 0L
    private var lockedAtSeqLen = -1
    private var lockedAtTime = 0L
    private var calcStartAt = 0L
    private var lastSeqLength = -1
    private var running = false
    private var ocrBusy = false
    private var lastRecordSeq = ""
    private var lastRecordAt = 0L
    private var lastReadAt = 0L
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
            .setContentTitle("Teen Patti Auto is running")
            .setContentText("Reading Pot and Record from screen")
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
            handler.postDelayed(this, 1000)
        }
    }

    private fun grabAndRead() {
        if (ocrBusy) return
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
            // neeche wala hissa poori resolution par parho, Win/Fail chhota likha hota hai
            val top = (cropped.height * 0.35).toInt()
            val scaled = Bitmap.createBitmap(cropped, 0, top, cropped.width, cropped.height - top)
            ocrBusy = true
            recognizer.process(InputImage.fromBitmap(scaled, 0))
                .addOnSuccessListener { text -> parseText(text, scaled.width) }
                .addOnCompleteListener {
                    ocrBusy = false
                    lastReadAt = System.currentTimeMillis()
                    try { scaled.recycle(); cropped.recycle(); bitmap.recycle() } catch (e: Exception) {}
                }
        } catch (e: Exception) {
            // frame miss ho gaya, agla frame ayega
        } finally {
            image.close()
        }
    }

    private fun parseText(text: com.google.mlkit.vision.text.Text, imgWidth: Int) {
        val potRegex = Regex("""(?i)Pot[:\s]*([0-9][0-9,\.]*)\s*([KM])""")
        val found = mutableListOf<Pair<Int, Int>>() // x position to pot value
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val m = potRegex.find(line.text) ?: continue
                val num = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
                val value = if (m.groupValues[2].equals("M", true)) (num * 1000).toInt() else num.toInt()
                if (value <= 0) continue
                val x = line.boundingBox?.centerX() ?: 0
                found.add(x to value)
            }
        }
        parseRecord(text, imgWidth)
        if (found.size == 3) {
            val sorted = found.sortedBy { it.first }
            lastPot = intArrayOf(sorted[0].second, sorted[1].second, sorted[2].second)
            val total = lastPot!!.sum()
            // pot achanak gir jaye = naya round shuru, 10 second ka timer chalao
            if (roundStartAt == 0L || total < lastPotTotal * 0.6) {
                roundStartAt = System.currentTimeMillis()
            }
            if (total > lastPotTotal) lastPotTotal = total
            if (total < lastPotTotal * 0.6) lastPotTotal = total
        }
        updateOverlay()
    }

    /** Record table: har line mein ek Win aur do Fail hote hain.
     *  Win mile to us ki column winner, Win miss ho jaye to jis column mein
     *  Fail nahi hai wahi winner hai. Upar wali line sab se nayi hoti hai. */
    private fun parseRecord(text: com.google.mlkit.vision.text.Text, imgWidth: Int) {
        data class Mark(val x: Int, val y: Int, val win: Boolean)
        val marks = mutableListOf<Mark>()
        val headers = mutableMapOf<Char, Int>()
        val debug = StringBuilder()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                if (debug.length < 400) debug.append(line.text).append(" | ")
                for (el in line.elements) {
                    val box = el.boundingBox ?: continue
                    val t = el.text.trim().lowercase()
                    when {
                        t.contains("win") -> marks.add(Mark(box.centerX(), box.centerY(), true))
                        t.contains("fail") || t.contains("loss") || t.contains("lose") ->
                            marks.add(Mark(box.centerX(), box.centerY(), false))
                        t.length == 1 && t[0].uppercaseChar() in "ABC" &&
                            !headers.containsKey(t[0].uppercaseChar()) ->
                            headers[t[0].uppercaseChar()] = box.centerX()
                    }
                }
            }
        }
        val winCount = marks.count { it.win }
        getSharedPreferences("tpauto", Context.MODE_PRIVATE).edit()
            .putInt("last_wins_found", winCount)
            .putString("last_ocr_text", debug.toString())
            .apply()
        if (marks.size < 3 || imgWidth == 0) { lastRecordSeq = ""; return }
        val colA = headers['A'] ?: (imgWidth / 6)
        val colB = headers['B'] ?: (imgWidth / 2)
        val colC = headers['C'] ?: (imgWidth * 5 / 6)
        val boundAB = (colA + colB) / 2
        val boundBC = (colB + colC) / 2
        fun colOf(x: Int) = when {
            x < boundAB -> 0
            x < boundBC -> 1
            else -> 2
        }
        // marks ko lines (rows) mein baanto, y qareeb wale ek hi round
        val rows = mutableListOf<MutableList<Mark>>()
        for (m in marks.sortedBy { it.y }) {
            val row = rows.lastOrNull()
            if (row != null && kotlin.math.abs(row.first().y - m.y) < imgWidth / 36) row.add(m)
            else rows.add(mutableListOf(m))
        }
        val chairs = charArrayOf('A', 'B', 'C')
        val newestFirst = mutableListOf<Char>()
        for ((index, row) in rows.withIndex()) {
            val winCols = row.filter { it.win }.map { colOf(it.x) }.distinct()
            val failCols = row.filter { !it.win }.map { colOf(it.x) }.distinct()
            val winner = when {
                winCols.size == 1 -> winCols[0]
                failCols.size == 2 -> (0..2).first { it !in failCols }
                else -> null
            }
            if (winner == null) {
                // aakhri (sab se purani) aadhi dikhti row ignore karo,
                // baqi koi row unclear ho to poori read reject, warna
                // row skip hone se sequence shift ho jati hai
                if (index == rows.lastIndex) continue
                lastRecordSeq = ""
                return
            }
            newestFirst.add(chairs[winner])
        }
        if (newestFirst.size < 3 || winCount < 2) { lastRecordSeq = ""; return }
        val chronological = newestFirst.reversed().joinToString("")
        // Win count jo bhi ho, identical full sequence 2 consecutive
        // reads mein aye tab hi save karo
        val now = System.currentTimeMillis()
        if (chronological != lastRecordSeq) {
            lastRecordSeq = chronological
            lastRecordAt = now
            return
        }
        lastRecordAt = now
        val added = Store.mergeSequence(this, chronological)
        getSharedPreferences("tpauto", Context.MODE_PRIVATE).edit()
            .putInt("last_merge_added", added)
            .putString("last_record_seq", chronological)
            .apply()
    }

    private var dataView: TextView? = null
    private var predView: TextView? = null

    private fun showOverlay() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E61A1428"))
            setPadding(28, 18, 28, 18)
        }
        val dataTitle = TextView(this).apply {
            text = "DATA COLLECTION"
            setTextColor(Color.parseColor("#8B7FB8"))
            textSize = 12f
        }
        layout.addView(dataTitle)
        dataView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            text = "Reading data..."
        }
        layout.addView(dataView)
        val divider = TextView(this).apply {
            text = "------------------------------"
            setTextColor(Color.parseColor("#352B57"))
            textSize = 12f
        }
        layout.addView(divider)
        val predTitle = TextView(this).apply {
            text = "PREDICTION"
            setTextColor(Color.parseColor("#8B7FB8"))
            textSize = 12f
        }
        layout.addView(predTitle)
        predView = TextView(this).apply {
            setTextColor(Color.parseColor("#37D67A"))
            textSize = 26f
            text = "Building prediction..."
        }
        layout.addView(predView)
        infoView = predView
        val stopBtn = Button(this).apply {
            text = "Stop"
            setOnClickListener { stopSelf() }
        }
        val crossBtn = Button(this).apply { text = "✕ CLOSE" }
        val miniBtn = Button(this).apply {
            text = "TP"
            visibility = android.view.View.GONE
        }
        crossBtn.setOnClickListener {
            crossBtn.visibility = android.view.View.GONE
            dataTitle.visibility = android.view.View.GONE
            dataView?.visibility = android.view.View.GONE
            divider.visibility = android.view.View.GONE
            predTitle.visibility = android.view.View.GONE
            predView?.visibility = android.view.View.GONE
            stopBtn.visibility = android.view.View.GONE
            miniBtn.visibility = android.view.View.VISIBLE
        }
        miniBtn.setOnClickListener {
            miniBtn.visibility = android.view.View.GONE
            crossBtn.visibility = android.view.View.VISIBLE
            dataTitle.visibility = android.view.View.VISIBLE
            dataView?.visibility = android.view.View.VISIBLE
            divider.visibility = android.view.View.VISIBLE
            predTitle.visibility = android.view.View.VISIBLE
            predView?.visibility = android.view.View.VISIBLE
            stopBtn.visibility = android.view.View.VISIBLE
        }
        layout.addView(crossBtn)
        layout.addView(stopBtn)
        layout.addView(miniBtn)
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
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        layout.setOnTouchListener { _, ev ->
            when (ev.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY; startX = params.x; startY = params.y; true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (ev.rawX - downX).toInt()
                    params.y = startY + (ev.rawY - downY).toInt()
                    try { wm.updateViewLayout(layout, params) } catch (e: Exception) {}
                    true
                }
                else -> false
            }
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
        val chairs = charArrayOf('A', 'B', 'C')
        val potText = lastPot?.let { "Pot A ${it[0]}K  B ${it[1]}K  C ${it[2]}K" } ?: "Pot not found yet"
        val winsFound = getSharedPreferences("tpauto", Context.MODE_PRIVATE)
            .getInt("last_wins_found", 0)
        val gapWarn = getSharedPreferences("tpauto", Context.MODE_PRIVATE)
            .getBoolean("merge_gap", false)
        val statusLine = if (lastReadAt > 0)
            "\nLast read: " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date(lastReadAt)) else ""
        dataView?.text = "Stored rounds: ${seq.length}" +
            (if (seq.isNotEmpty()) "  |  Latest: ${seq.takeLast(15)}" else "") + "\n" +
            potText +
            (if (winsFound > 0) "\nRecord Win marks: $winsFound" else "") +
            (if (gapWarn) "\n⚠ Gap: overlap unclear, round not saved" else "") +
            statusLine

        val now = System.currentTimeMillis()
        // LOCKED state: prediction bilkul freeze. Sirf do surat mein khulegi:
        // 1) result store ho jaye (seq barhe), ya 2) 30 second guzar jayen
        //    (result capture na hua ho to purani prediction latki na rahe).
        // Khulne ke baad foran nayi prediction nahi ayegi, pehle poora
        // 5 second Calculating chalega, taake prediction bar bar na badle.
        if (lockedPred != null &&
            (seq.length > lockedAtSeqLen || now - lockedAtTime > 30000)
        ) {
            lockedPred = null
            lockedForRound = 0L
            lockedAtSeqLen = -1
            lockedAtTime = 0L
            calcStartAt = now
        }
        lastSeqLength = seq.length

        if (lockedPred == null) {
            // CALCULATING state: koi pick nahi dikhayenge, warna har second
            // badalti prediction lock ke baad change lagti hai.
            if (calcStartAt == 0L) calcStartAt = now
            val elapsed = (now - calcStartAt) / 1000
            if (elapsed >= 5) {
                val pred = Predictor.predict(seq, lastPot)
                val best = pred.indices.maxByOrNull { pred[it] } ?: 0
                lockedPred = pred
                lockedForRound = calcStartAt
                lockedAtSeqLen = seq.length
                lockedAtTime = now
                Store.logPrediction(this, chairs[best], seq.length)
            } else {
                predView?.text = "Calculating... ${5 - elapsed}s\n" +
                    "Prediction will lock after timer"
                return
            }
        }

        // LOCKED display: pick, percentages, margin, signal sab frozen
        // lockedPred se, live pred se kuch nahi liya jayega.
        val showPred = lockedPred!!
        val showBest = showPred.indices.maxByOrNull { showPred[it] } ?: 0
        val sortedPred = showPred.sortedDescending()
        val margin = (sortedPred[0] - sortedPred[1]) * 100
        val pickLine = if (margin < 2) {
            "No clear prediction (top chairs are close)"
        } else {
            "Next prediction: ${chairs[showBest]} (${(showPred[showBest] * 100).toInt()}%)"
        }
        predView?.text = "Prediction locked\n$pickLine\n" +
            "A ${(showPred[0] * 100).toInt()}%  B ${(showPred[1] * 100).toInt()}%  C ${(showPred[2] * 100).toInt()}%\n" +
            "Signal: ${Predictor.signal(seq, showPred)}"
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
        try { recognizer.close() } catch (e: Exception) {}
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
