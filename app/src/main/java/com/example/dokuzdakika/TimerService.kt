package com.example.dokuzdakika

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

class TimerService : Service() {

    enum class TimerState { IDLE, RUNNING, ALARMING, COOLDOWN }

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP_ALARM = "ACTION_STOP_ALARM"
        const val ACTION_STOP_ALL = "ACTION_STOP_ALL"

        private const val CHANNEL_ID = "dokuz_dakika_channel"
        private const val NOTIF_ID = 1001

        const val WORK_DURATION = 9 * 60 // 9 dakika
        const val COOLDOWN_DURATION = 20 // 20 saniye

        var currentState: TimerState = TimerState.IDLE
        var currentSecondsLeft: Int = WORK_DURATION
        var onUpdateListener: ((TimerState, Int) -> Unit)? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var audioManager: AudioManager? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var originalVolume = 0
    private var currentVolume = 1
    private var maxVolume = 1

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (currentState == TimerState.RUNNING || currentState == TimerState.COOLDOWN) {
                if (currentSecondsLeft > 0) {
                    currentSecondsLeft--
                    notifyUIAndNotification()
                    handler.postDelayed(this, 1000L)
                } else {
                    if (currentState == TimerState.RUNNING) {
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
            if (currentState == TimerState.ALARMING && currentVolume < maxVolume) {
                currentVolume++
                audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, currentVolume, 0)
                handler.postDelayed(this, 1500L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                acquireWakeLock()
                startForegroundCompat()
                startRunning()
            }
            ACTION_STOP_ALARM -> {
                if (currentState == TimerState.ALARMING) {
                    startCooldown()
                }
            }
            ACTION_STOP_ALL -> {
                stopAll()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DokuzDakika::TimerWakeLock")
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(12 * 60 * 60 * 1000L) // 12 saat güvenlik sınırı
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
    }

    private fun startRunning() {
        stopAlarmSound()
        handler.removeCallbacks(tickRunnable)
        currentState = TimerState.RUNNING
        currentSecondsLeft = WORK_DURATION
        notifyUIAndNotification()
        handler.postDelayed(tickRunnable, 1000L)
    }

    private fun startCooldown() {
        stopAlarmSound()
        handler.removeCallbacks(tickRunnable)
        currentState = TimerState.COOLDOWN
        currentSecondsLeft = COOLDOWN_DURATION
        notifyUIAndNotification()
        handler.postDelayed(tickRunnable, 1000L)
    }

    private fun startAlarm() {
        handler.removeCallbacks(tickRunnable)
        currentState = TimerState.ALARMING
        notifyUIAndNotification()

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
            setDataSource(this@TimerService, alarmUri)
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
        releaseWakeLock()
        currentState = TimerState.IDLE
        currentSecondsLeft = WORK_DURATION
        onUpdateListener?.invoke(currentState, currentSecondsLeft)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun notifyUIAndNotification() {
        onUpdateListener?.invoke(currentState, currentSecondsLeft)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val minutes = currentSecondsLeft / 60
        val seconds = currentSecondsLeft % 60
        val timeStr = String.format("%02d:%02d", minutes, seconds)

        val title = when (currentState) {
            TimerState.RUNNING -> "Odaklanma: $timeStr"
            TimerState.ALARMING -> "SÜRE DOLDU! Alarm Çalıyor"
            TimerState.COOLDOWN -> "Mola (Yeni Döngü): $timeStr"
            TimerState.IDLE -> "9 Dakika Kapalı"
        }

        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder.setContentTitle(title)
            .setContentText("Uygulamayı açmak için dokun")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)

        if (currentState == TimerState.ALARMING) {
            val stopAlarmIntent = Intent(this, TimerService::class.java).apply {
                action = ACTION_STOP_ALARM
            }
            val stopAlarmPi = PendingIntent.getService(
                this, 1, stopAlarmIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            @Suppress("DEPRECATION")
            builder.addAction(android.R.drawable.ic_media_pause, "ALARMI KAPAT", stopAlarmPi)
        }

        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "9 Dakika Sayacı",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
