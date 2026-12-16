package com.example.dokuzdakika

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var timeText: TextView
    private lateinit var stopAlarmBtn: Button
    private lateinit var toggleBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Android 13 ve üzeri için bildirim izni iste
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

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

        stopAlarmBtn = Button(this).apply {
            text = "ALARMI KAPAT (20 sn Mola)"
            textSize = 18f
            setBackgroundColor(Color.parseColor("#D32F2F"))
            setTextColor(Color.WHITE)
            visibility = View.GONE
            setPadding(32, 40, 32, 40)
            setOnClickListener { sendServiceAction(TimerService.ACTION_STOP_ALARM) }
        }

        toggleBtn = Button(this).apply {
            textSize = 18f
            setBackgroundColor(Color.parseColor("#1976D2"))
            setTextColor(Color.WHITE)
            setPadding(32, 36, 32, 36)
            setOnClickListener {
                if (TimerService.currentState == TimerService.TimerState.IDLE) {
                    sendServiceAction(TimerService.ACTION_START)
                } else {
                    sendServiceAction(TimerService.ACTION_STOP_ALL)
                }
            }
        }

        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 24, 0, 0) }

        layout.addView(statusText)
        layout.addView(timeText)
        layout.addView(stopAlarmBtn, btnParams)
        layout.addView(toggleBtn, btnParams)

        setContentView(layout)
        updateUI(TimerService.currentState, TimerService.currentSecondsLeft)
    }

    override fun onResume() {
        super.onResume()
        TimerService.onUpdateListener = { state, seconds ->
            runOnUiThread { updateUI(state, seconds) }
        }
        updateUI(TimerService.currentState, TimerService.currentSecondsLeft)
    }

    override fun onPause() {
        super.onPause()
        TimerService.onUpdateListener = null
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, TimerService::class.java).apply {
            this.action = action
        }
        if (action == TimerService.ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun updateUI(state: TimerService.TimerState, secondsLeft: Int) {
        val minutes = secondsLeft / 60
        val seconds = secondsLeft % 60
        timeText.text = String.format("%02d:%02d", minutes, seconds)

        statusText.text = when (state) {
            TimerService.TimerState.IDLE -> "Saat Kapalı"
            TimerService.TimerState.RUNNING -> "Odaklanma Süresi"
            TimerService.TimerState.ALARMING -> "SÜRE DOLDU!"
            TimerService.TimerState.COOLDOWN -> "Yeni Döngü Başlıyor..."
        }

        stopAlarmBtn.visibility = if (state == TimerService.TimerState.ALARMING) View.VISIBLE else View.GONE
        toggleBtn.text = if (state == TimerService.TimerState.IDLE) "Saati Başlat" else "Saati Tamamen Kapat"
    }
}
