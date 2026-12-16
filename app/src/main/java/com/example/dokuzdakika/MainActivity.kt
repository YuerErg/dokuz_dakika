package com.example.dokuzdakika

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQ_NOTIFICATIONS = 101
        private const val UI_REFRESH_MS = 250L
    }

    private lateinit var statusText: TextView
    private lateinit var timeText: TextView
    private lateinit var hintText: TextView
    private lateinit var stopAlarmBtn: Button
    private lateinit var toggleBtn: Button

    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastShownState: TimerService.TimerState? = null

    /** Ekranı servisin durumundan okur; saniye bitiş anından hesaplandığı için kaymaz. */
    private val uiRefresh = object : Runnable {
        override fun run() {
            updateUI(TimerService.currentState, TimerService.secondsLeft())
            uiHandler.postDelayed(this, UI_REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TimerService.restoreState(this)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(64, 64, 64, 64)
        }

        statusText = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }

        timeText = TextView(this).apply {
            textSize = 72f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 64)
        }

        stopAlarmBtn = styledButton("#D32F2F").apply {
            text = "ALARMI KAPAT (20 sn Mola)"
            visibility = View.GONE
            setOnClickListener { sendServiceAction(TimerService.ACTION_STOP_ALARM) }
        }

        toggleBtn = styledButton("#1976D2").apply {
            setOnClickListener {
                if (TimerService.currentState == TimerService.TimerState.IDLE) {
                    sendServiceAction(TimerService.ACTION_START)
                } else {
                    sendServiceAction(TimerService.ACTION_STOP_ALL)
                }
            }
        }

        hintText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#FFB74D"))
            gravity = Gravity.CENTER
            setPadding(0, 48, 0, 0)
            visibility = View.GONE
        }

        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 24, 0, 0) }

        layout.addView(statusText)
        layout.addView(timeText)
        layout.addView(stopAlarmBtn, btnParams)
        layout.addView(toggleBtn, btnParams)
        layout.addView(hintText)

        setContentView(layout)

        // Android 13 ve üzeri için bildirim izni iste
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }

        updateUI(TimerService.currentState, TimerService.secondsLeft())
    }

    override fun onResume() {
        super.onResume()
        TimerService.restoreState(this)
        updatePermissionHint()
        uiHandler.post(uiRefresh)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(uiRefresh)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATIONS) {
            if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(
                    this,
                    "Bildirim izni olmadan alarm, kilit ekranında görünmez.",
                    Toast.LENGTH_LONG
                ).show()
            }
            updatePermissionHint()
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun updatePermissionHint() {
        if (hasNotificationPermission()) {
            hintText.visibility = View.GONE
        } else {
            hintText.text = "Bildirim izni kapalı: süre dolunca alarm sesi çalar ama " +
                "kilit ekranında alarm görünmez. İzni Ayarlar > Uygulamalar > 9 Dakika > " +
                "Bildirimler bölümünden açabilirsin."
            hintText.visibility = View.VISIBLE
        }
    }

    /** Dokunma efekti (ripple) korunan, yuvarlak köşeli renkli buton. */
    private fun styledButton(colorHex: String): Button = Button(this).apply {
        val shape = GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = 24f
        }
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#40FFFFFF")), shape, null)
        textSize = 18f
        setTextColor(Color.WHITE)
        setPadding(32, 40, 32, 40)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, TimerService::class.java).apply { this.action = action }
        if (action == TimerService.ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    /** Alarm çalarken uygulama kilit ekranının üstünde açılabilsin ve ekranı yaksın. */
    private fun setShowOnLockScreen(show: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(show)
            setTurnScreenOn(show)
        } else {
            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (show) window.addFlags(flags) else window.clearFlags(flags)
        }
    }

    private fun updateUI(state: TimerService.TimerState, secondsLeft: Int) {
        val minutes = secondsLeft / 60
        val seconds = secondsLeft % 60
        timeText.text = String.format(Locale.US, "%02d:%02d", minutes, seconds)

        if (state == lastShownState) return
        lastShownState = state

        statusText.text = when (state) {
            TimerService.TimerState.IDLE -> "Saat Kapalı"
            TimerService.TimerState.RUNNING -> "Odaklanma Süresi"
            TimerService.TimerState.ALARMING -> "SÜRE DOLDU!"
            TimerService.TimerState.COOLDOWN -> "Yeni Döngü Başlıyor..."
        }

        stopAlarmBtn.visibility =
            if (state == TimerService.TimerState.ALARMING) View.VISIBLE else View.GONE
        toggleBtn.text =
            if (state == TimerService.TimerState.IDLE) "Saati Başlat" else "Saati Tamamen Kapat"
        setShowOnLockScreen(state == TimerService.TimerState.ALARMING)
    }
}
