package com.example.dokuzdakika

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private enum class TimerState { IDLE, RUNNING, ALARMING, COOLDOWN }

    private val workDuration = 9 * 60 // 9 dakika
    private val cooldownDuration = 20 // 20 saniye

    private var state = TimerState.IDLE
    private var secondsLeft = workDuration

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var audioManager: AudioManager? = null
    private var originalVolume = 0
    private var currentVolume = 1
    private var maxVolume = 1

    private lateinit var statusText: TextView
    private lateinit var timeText: TextView
    private lateinit var stopAlarmBtn: Button
    private lateinit var toggleBtn: Button

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (state == TimerState.RUNNING || state == TimerState.COOLDOWN) {
                if (secondsLeft > 0) {
                    secondsLeft--
                    updateUI()
                    handler.postDelayed(this, 1000L)
                } else {
                    if (state == TimerState.RUNNING) {
                        startAlarm()
                    } else {
                        startRunning()
                    }
                }
            }
        }
    }

    private val volumeStepRunnable = object : Runnable {
        override fun run() {
            if (state == TimerState.ALARMING && currentVolume < maxVolume) {
                currentVolume++
                audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, currentVolume, 0)
                handler.postDelayed(this, 1500L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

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
            setOnClickListener { startCooldown() }
        }

        toggleBtn = Button(this).apply {
            textSize = 18f
            setBackgroundColor(Color.parseColor("#1976D2"))
            setTextColor(Color.WHITE)
            setPadding(32, 36, 32, 36)
            setOnClickListener {
                if (state == TimerState.IDLE) startRunning() else stopAll()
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
        updateUI()
    }

    private fun startRunning() {
        stopAlarmSound()
        handler.removeCallbacks(tickRunnable)
        state = TimerState.RUNNING
        secondsLeft = workDuration
        updateUI()
        handler.postDelayed(tickRunnable, 1000L)
    }

    private fun startCooldown() {
        stopAlarmSound()
        handler.removeCallbacks(tickRunnable)
        state = TimerState.COOLDOWN
        secondsLeft = cooldownDuration
        updateUI()
        handler.postDelayed(tickRunnable, 1000L)
    }

    private fun startAlarm() {
        handler.removeCallbacks(tickRunnable)
        state = TimerState.ALARMING
        updateUI()

        val am = audioManager ?: return
        maxVolume = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        originalVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
        currentVolume = 1
        am.setStreamVolume(AudioManager.STREAM_ALARM, currentVolume, 0)

        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            setDataSource(this@MainActivity, alarmUri)
            isLooping = true
            prepare()
            start()
        }

        handler.postDelayed(volumeStepRunnable, 1500L)
    }

    private fun stopAlarmSound() {
        handler.removeCallbacks(volumeStepRunnable)
        mediaPlayer?.let {
            if (it.isPlaying) it.stop()
            it.release()
        }
        mediaPlayer = null
        if (originalVolume > 0) {
            audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, originalVolume, 0)
        }
    }

    private fun stopAll() {
        stopAlarmSound()
        handler.removeCallbacks(tickRunnable)
        state = TimerState.IDLE
        secondsLeft = workDuration
        updateUI()
    }

    private fun updateUI() {
        val minutes = secondsLeft / 60
        val seconds = secondsLeft % 60
        timeText.text = String.format("%02d:%02d", minutes, seconds)

        statusText.text = when (state) {
            TimerState.IDLE -> "Saat Kapalı"
            TimerState.RUNNING -> "Odaklanma Süresi"
            TimerState.ALARMING -> "SÜRE DOLDU!"
            TimerState.COOLDOWN -> "Yeni Döngü Başlıyor..."
        }

        stopAlarmBtn.visibility = if (state == TimerState.ALARMING) View.VISIBLE else View.GONE
        toggleBtn.text = if (state == TimerState.IDLE) "Saati Başlat" else "Saati Tamamen Kapat"
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }
}
