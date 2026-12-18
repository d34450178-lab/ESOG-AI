package com.esog.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val captureRequest = 4102
    private val notificationRequest = 4103
    private lateinit var status: TextView
    private var waitingOverlaySettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
        }
        val title = TextView(this).apply {
            text = "ESOG AI"
            textSize = 28f
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "Нажми кнопку ниже. Android попросит необходимые разрешения: уведомления, отображение поверх приложений и захват экрана. Подтверждай запросы в системных окнах."
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        val allowAll = Button(this).apply {
            text = "Разрешить всё и продолжить"
            setOnClickListener { requestNeededPermissions() }
        }
        layout.addView(title)
        layout.addView(status)
        layout.addView(allowAll)
        setContentView(layout)
    }

    private fun requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationRequest)
            return
        }
        continuePermissionFlow()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == notificationRequest) continuePermissionFlow()
    }

    private fun continuePermissionFlow() {
        if (!Settings.canDrawOverlays(this)) {
            waitingOverlaySettings = true
            status.text = "Включи «Разрешить отображение поверх других приложений» для ESOG AI и вернись сюда."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        waitingOverlaySettings = false
        status.text = "Теперь подтверди захват экрана в системном окне Android."
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
    }

    override fun onResume() {
        super.onResume()
        if (waitingOverlaySettings && Settings.canDrawOverlays(this)) {
            waitingOverlaySettings = false
            continuePermissionFlow()
        }
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, CaptureService::class.java).apply {
                putExtra("resultCode", resultCode)
                putExtra("projectionData", data)
            }
            startForegroundService(service)
            status.text = "Распознавание запущено. Переключись в нужное приложение; остановить можно уведомлением."
        } else if (requestCode == captureRequest) {
            status.text = "Захват экрана не разрешён. Нажми кнопку, чтобы попробовать снова."
        }
    }
}
