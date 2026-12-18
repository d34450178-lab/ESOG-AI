package com.esog.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var overlay: TextView? = null
    private var overlayRoot: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var minimized = false
    private var contentPanel: LinearLayout? = null
    private var minimizeButton: Button? = null
    private var busy = false
    private var latestRecognizedText = ""

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, "esog_capture").setContentTitle("ESOG AI работает")
                .setContentText("Распознавание текста экрана включено").setSmallIcon(android.R.drawable.ic_menu_view).build()
        else Notification.Builder(this).setContentTitle("ESOG AI работает")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        startForeground(7, notification)
        val code = intent?.getIntExtra("resultCode", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("projectionData")
        if (data != null) {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(code, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, null)
            startCapture()
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("esog_capture", "ESOG screen recognition", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startCapture() {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader?.setOnImageAvailableListener({ source ->
            val image = source.acquireLatestImage()
            if (image != null && !busy) {
                busy = true
                recognize(image)
            } else image?.close()
        }, null)
        display = projection?.createVirtualDisplay(
            "ESOG-AI-Capture", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, null
        )
        showOverlay()
    }

    private fun recognize(image: Image) {
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride
            val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(buffer)
            val bitmap = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            padded.recycle()
            image.close()
            val input = InputImage.fromBitmap(bitmap, 0)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(input)
                .addOnSuccessListener { result ->
                    latestRecognizedText = result.text.take(2000)
                    overlay?.post {
                        overlay?.text = if (latestRecognizedText.isBlank())
                            "Задание пока не распознано. Наведи его на экран."
                        else
                            "Задание распознано. Нажми кнопку, чтобы скопировать вопрос и варианты."
                    }
                }
                .addOnCompleteListener { busy = false; bitmap.recycle() }
        } catch (_: Exception) {
            image.close()
            busy = false
        }
    }

    private fun showOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xEE20202A.toInt())
            setPadding(12, 8, 12, 10)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "ESOG AI  ·  перетащи, чтобы переместить"
            textSize = 12f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(4, 8, 4, 8)
        }
        minimizeButton = Button(this).apply {
            text = "−"
            textSize = 18f
            setOnClickListener { toggleMinimized() }
        }
        val close = Button(this).apply {
            text = "×"
            textSize = 18f
            setOnClickListener { stopSelf() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, WindowManager.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(minimizeButton)
        header.addView(close)
        header.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                val params = overlayParams ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = startX + (event.rawX - touchX).toInt()
                        params.y = startY + (event.rawY - touchY).toInt()
                        wm.updateViewLayout(root, params)
                        return true
                    }
                }
                return false
            }
        })
        val statusLabel = TextView(this).apply {
            text = "Ожидаю задание на экране… без показа распознанного текста."
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(6, 8, 6, 10)
            maxLines = 9
        }
        overlay = statusLabel
        val copy = Button(this).apply {
            text = "Скопировать вопрос и варианты"
            setOnClickListener {
                val recognized = latestRecognizedText.trim()
                if (recognized.isBlank()) {
                    statusLabel.text = "Пока нечего копировать. Подожди распознавания задания."
                } else {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("ESOG AI — задание", recognized))
                    text = "Скопировано"
                    postDelayed({ text = "Скопировать вопрос и варианты" }, 1200)
                    statusLabel.text = "Вопрос и варианты скопированы. Вставь их в чат."
                }
            }
        }
        contentPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(statusLabel)
            addView(copy)
        }
        root.addView(header)
        root.addView(contentPanel)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        overlayParams = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 80 }
        overlayRoot = root
        wm.addView(root, overlayParams)
    }

    private fun toggleMinimized() {
        minimized = !minimized
        contentPanel?.visibility = if (minimized) View.GONE else View.VISIBLE
        minimizeButton?.text = if (minimized) "+" else "−"
    }

    override fun onDestroy() {
        (getSystemService(WINDOW_SERVICE) as WindowManager).let { wm ->
            overlayRoot?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        }
        overlayRoot = null
        overlay = null
        display?.release(); reader?.close(); projection?.stop()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
