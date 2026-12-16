package com.example.dokuzdakika

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings

class TimerService : Service() {

    enum class TimerState { IDLE, RUNNING, ALARMING, COOLDOWN }

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP_ALARM = "ACTION_STOP_ALARM"
        const val ACTION_STOP_ALL = "ACTION_STOP_ALL"
        const val ACTION_TIME_UP = "ACTION_TIME_UP"

        // Kanal kimlikleri yeni: eski "dokuz_dakika_channel" kanalının önemi
        // sonradan değiştirilemediği için yeni kanallar açılıyor.
        private const val TIMER_CHANNEL_ID = "dokuz_dakika_timer"
        private const val ALARM_CHANNEL_ID = "dokuz_dakika_alarm"
        private const val OLD_CHANNEL_ID = "dokuz_dakika_channel"

        private const val NOTIF_ID = 1001        // sürekli duran sayaç bildirimi
        private const val ALARM_NOTIF_ID = 1002  // süre dolunca çıkan alarm bildirimi

        // Odak ve mola süreleri artık TimerSettings'ten okunuyor.
        private const val ALARM_WAKELOCK_MS = 10 * 60 * 1000L
        private const val VOLUME_RAMP_MS = 9000L   // en kısıktan en yükseğe 9 saniye

        private const val PREFS = "timer_state"
        private const val KEY_STATE = "state"
        private const val KEY_END_AT = "end_at"
        private const val KEY_PHASE_DURATION = "phase_duration"
        private const val KEY_BOOT = "boot_count"

        @Volatile
        var currentState: TimerState = TimerState.IDLE
            private set

        /** Aşamanın biteceği an (SystemClock.elapsedRealtime cinsinden). */
        @Volatile
        var endAtElapsed: Long = 0L
            private set

        /** Şu anki aşamanın toplam süresi (halkadaki ilerleme oranı için). */
        @Volatile
        var phaseDurationMs: Long = 0L
            private set

        /** Kalan süre (ms); her zaman bitiş anından hesaplanır, bu yüzden kayma olmaz. */
        fun remainingMs(): Long = when (currentState) {
            TimerState.RUNNING, TimerState.COOLDOWN ->
                (endAtElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            else -> 0L
        }

        /** Ekranda gösterilecek kalan saniye (yukarı yuvarlanmış). */
        fun secondsLeft(): Int = ((remainingMs() + 999) / 1000).toInt()

        private fun bootCount(context: Context): Int =
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

        /** Süreç öldürülüp yeniden açıldığında durumu kayıttan geri yükler. */
        fun restoreState(context: Context) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val state = runCatching {
                TimerState.valueOf(prefs.getString(KEY_STATE, null) ?: "IDLE")
            }.getOrDefault(TimerState.IDLE)
            // Telefon yeniden başlatıldıysa elapsedRealtime sıfırlanmıştır; eski kayıt geçersiz.
            if (state == TimerState.IDLE || prefs.getInt(KEY_BOOT, -2) != bootCount(context)) {
                currentState = TimerState.IDLE
                endAtElapsed = 0L
                phaseDurationMs = 0L
                return
            }
            currentState = state
            endAtElapsed = prefs.getLong(KEY_END_AT, 0L)
            phaseDurationMs = prefs.getLong(KEY_PHASE_DURATION, 0L)
        }

        private fun saveState(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_STATE, currentState.name)
                .putLong(KEY_END_AT, endAtElapsed)
                .putLong(KEY_PHASE_DURATION, phaseDurationMs)
                .putInt(KEY_BOOT, bootCount(context))
                .apply()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private lateinit var audioManager: AudioManager
    private lateinit var alarmManager: AlarmManager
    private var wakeLock: PowerManager.WakeLock? = null

    private var originalVolume = -1   // -1: geri yüklenecek bir ses seviyesi yok
    private var currentVolume = 1
    private var maxVolume = 1
    private var volumeStepMs = 1000L

    /**
     * Yedek sayaç: asıl tetikleyici AlarmManager'dır. Bu döngü yalnızca bitiş anı
     * geçmiş mi diye bakar; saniye saymaz, bu yüzden gecikmeler birikmez.
     */
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (currentState != TimerState.RUNNING && currentState != TimerState.COOLDOWN) return
            val remaining = endAtElapsed - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                onTimeUp()
            } else {
                // Bir sonraki tam saniyeye hizala
                handler.postDelayed(this, ((remaining - 1) % 1000) + 1)
            }
        }
    }

    private val volumeStepRunnable = object : Runnable {
        override fun run() {
            if (currentState == TimerState.ALARMING && currentVolume < maxVolume) {
                currentVolume++
                setAlarmVolume(currentVolume)
                handler.postDelayed(this, volumeStepMs)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        createNotificationChannels()
        restoreState(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundCompat()
                startPhase(TimerState.RUNNING)
            }
            ACTION_TIME_UP -> {
                startForegroundCompat()
                if (currentState == TimerState.IDLE) {
                    stopAll()
                    stopSelf()
                } else {
                    onTimeUp()
                }
            }
            ACTION_STOP_ALARM -> {
                if (currentState == TimerState.ALARMING) {
                    startForegroundCompat()
                    startPhase(TimerState.COOLDOWN)
                } else if (currentState == TimerState.IDLE) {
                    stopSelf()
                }
            }
            ACTION_STOP_ALL -> {
                // Yanlışlıkla kapatmayı önlemek için sadece odak süresinde (veya zaten kapalıyken) durdurulabilir
                if (currentState == TimerState.RUNNING || currentState == TimerState.IDLE) {
                    stopAll()
                    stopSelf()
                }
            }
            else -> {
                // Bilinmeyen/boş intent: kayıtlı durumdan devam et ya da kapan.
                if (currentState == TimerState.IDLE) {
                    stopSelf()
                } else {
                    startForegroundCompat()
                    resume()
                }
            }
        }
        // Süreç öldürülürse sistem servisi boş intent ile yeniden başlatmasın;
        // gerekirse AlarmManager servisi zaten uyandırır.
        return START_NOT_STICKY
    }

    // ---------------- Aşama geçişleri ----------------

    private fun startPhase(state: TimerState) {
        stopAlarmSound()
        cancelScheduled()
        currentState = state
        // Süreler her aşama başında güncel ayarlardan okunur
        phaseDurationMs = if (state == TimerState.COOLDOWN) {
            TimerSettings.cooldownDurationMs(this)
        } else {
            TimerSettings.workDurationMs(this)
        }
        endAtElapsed = SystemClock.elapsedRealtime() + phaseDurationMs
        saveState(this)
        scheduleTimeUp()
        updateNotification()
        handler.post(tickRunnable)
    }

    /** Süreç yeniden doğduğunda kaldığı yerden devam eder. */
    private fun resume() {
        when (currentState) {
            TimerState.RUNNING, TimerState.COOLDOWN -> {
                if (endAtElapsed - SystemClock.elapsedRealtime() <= 0) {
                    onTimeUp()
                } else {
                    scheduleTimeUp()
                    updateNotification()
                    handler.removeCallbacks(tickRunnable)
                    handler.post(tickRunnable)
                }
            }
            TimerState.ALARMING -> startAlarming()
            TimerState.IDLE -> Unit
        }
    }

    private fun onTimeUp() {
        // Eski bir aşamadan kalmış geç bir tetiklemeyi yok say
        if (endAtElapsed - SystemClock.elapsedRealtime() > 1000) return
        when (currentState) {
            TimerState.RUNNING -> startAlarming()
            TimerState.COOLDOWN -> startPhase(TimerState.RUNNING)
            else -> Unit
        }
    }

    private fun startAlarming() {
        cancelScheduled()
        currentState = TimerState.ALARMING
        saveState(this)
        acquireWakeLock(ALARM_WAKELOCK_MS)
        updateNotification()
        showAlarmNotification()
        startAlarmSound()
    }

    private fun stopAll() {
        stopAlarmSound()
        cancelScheduled()
        releaseWakeLock()
        currentState = TimerState.IDLE
        endAtElapsed = 0L
        phaseDurationMs = 0L
        saveState(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager().cancel(NOTIF_ID)
    }

    // ---------------- Zamanlama ----------------

    private fun timeUpPendingIntent(): PendingIntent {
        val intent = Intent(this, TimerService::class.java).apply { action = ACTION_TIME_UP }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, 2, intent, flags)
        } else {
            PendingIntent.getService(this, 2, intent, flags)
        }
    }

    /**
     * Bitiş anını AlarmManager'a bırakır. setAlarmClock, telefon derin uykudayken
     * (Doze) bile tam zamanında çalışır; bu sayede sürekli wake lock tutmaya gerek kalmaz.
     */
    private fun scheduleTimeUp() {
        val pi = timeUpPendingIntent()
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()

        if (canExact) {
            val triggerWallClock = System.currentTimeMillis() +
                (endAtElapsed - SystemClock.elapsedRealtime())
            val showIntent = PendingIntent.getActivity(
                this, 3, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerWallClock, showIntent), pi)
            releaseWakeLock()
        } else {
            // Kesin alarm izni yoksa: yaklaşık alarm + bu aşama boyunca wake lock (yedek).
            alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, endAtElapsed, pi)
            acquireWakeLock(endAtElapsed - SystemClock.elapsedRealtime() + 60_000L)
        }
    }

    private fun cancelScheduled() {
        handler.removeCallbacks(tickRunnable)
        alarmManager.cancel(timeUpPendingIntent())
    }

    // ---------------- Wake lock ----------------

    private fun acquireWakeLock(timeoutMs: Long) {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DokuzDakika::TimerWakeLock")
                .apply { setReferenceCounted(false) }
        }
        wakeLock?.acquire(timeoutMs.coerceAtLeast(1000L))
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
    }

    // ---------------- Alarm sesi ----------------

    private fun setAlarmVolume(volume: Int) {
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0)
        } catch (e: SecurityException) {
            // "Rahatsız Etmeyin" açıkken bazı cihazlar izin vermez; mevcut seviyede çalmaya devam.
        }
    }

    private fun alarmUris(): List<Uri> = listOfNotNull(
        // Önce uygulamanın kendi klasik zilli saat sesi
        Uri.parse("android.resource://$packageName/${R.raw.alarm_bell}"),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        Settings.System.DEFAULT_ALARM_ALERT_URI
    )

    private fun startAlarmSound() {
        if (mediaPlayer != null) return

        maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        if (originalVolume < 0) {
            originalVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        }
        currentVolume = 1
        setAlarmVolume(currentVolume)

        for (uri in alarmUris()) {
            val player = MediaPlayer()
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
                player.setDataSource(this, uri)
                player.isLooping = true
                player.prepare()
                player.start()
                mediaPlayer = player
                break
            } catch (e: Exception) {
                player.release()
            }
        }
        // Hiçbir ses açılamazsa alarm bildiriminin titreşimi yine çalışır.

        handler.removeCallbacks(volumeStepRunnable)
        // 1. seviyeden maksimuma 9 saniyede eşit adımlarla çık
        volumeStepMs = if (maxVolume > 1) VOLUME_RAMP_MS / (maxVolume - 1) else VOLUME_RAMP_MS
        handler.postDelayed(volumeStepRunnable, volumeStepMs)
    }

    private fun stopAlarmSound() {
        handler.removeCallbacks(volumeStepRunnable)
        mediaPlayer?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (e: IllegalStateException) {
            }
            it.release()
        }
        mediaPlayer = null
        if (originalVolume >= 0) {
            setAlarmVolume(originalVolume)   // 0 da dahil, kullanıcının seviyesine geri dön
            originalVolume = -1
        }
        notificationManager().cancel(ALARM_NOTIF_ID)
        releaseWakeLock()
    }

    // ---------------- Bildirimler ----------------

    private fun notificationManager() =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun startForegroundCompat() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification() {
        if (currentState != TimerState.IDLE) {
            notificationManager().notify(NOTIF_ID, buildNotification())
        }
    }

    private fun openAppPendingIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun stopAlarmAction(): Notification.Action {
        val intent = Intent(this, TimerService::class.java).apply { action = ACTION_STOP_ALARM }
        val pi = PendingIntent.getService(
            this, 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause),
            "ALARMI KAPAT", pi
        ).build()
    }

    private fun newBuilder(channelId: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

    /**
     * Sürekli duran sayaç bildirimi. Geri sayımı sistemin kronometresi gösterir,
     * bu yüzden bildirim her saniye yeniden gönderilmez (pil dostu).
     */
    private fun buildNotification(): Notification {
        val builder = newBuilder(TIMER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        when (currentState) {
            TimerState.RUNNING, TimerState.COOLDOWN -> {
                val remaining = (endAtElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0)
                builder.setContentTitle(
                    if (currentState == TimerState.RUNNING) "Odaklanma süresi" else "Mola (yeni döngü)"
                )
                    .setContentText("Uygulamayı açmak için dokun")
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setWhen(System.currentTimeMillis() + remaining)
                    .setShowWhen(true)
            }
            TimerState.ALARMING -> {
                builder.setContentTitle("SÜRE DOLDU! Alarm çalıyor")
                    .setContentText("Kapatmak için dokun")
                    .setShowWhen(false)
                    .addAction(stopAlarmAction())
            }
            TimerState.IDLE -> {
                builder.setContentTitle("9 Dakika kapalı").setShowWhen(false)
            }
        }
        return builder.build()
    }

    /** Süre dolunca: yüksek öncelikli, kilit ekranında tam ekran açılan alarm bildirimi. */
    private fun showAlarmNotification() {
        val builder = newBuilder(ALARM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle("SÜRE DOLDU!")
            .setContentText("${TimerSettings.cooldownSeconds(this)} saniyelik mola için alarmı kapat")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppPendingIntent())
            .setFullScreenIntent(openAppPendingIntent(), true)
            .setOngoing(true)
            .addAction(stopAlarmAction())

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            builder.setPriority(Notification.PRIORITY_MAX)
                .setVibrate(longArrayOf(0, 600, 400, 600, 400, 600))
        }
        notificationManager().notify(ALARM_NOTIF_ID, builder.build())
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = notificationManager()

        nm.deleteNotificationChannel(OLD_CHANNEL_ID)

        val timer = NotificationChannel(
            TIMER_CHANNEL_ID, "Sayaç", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Geri sayım sürerken görünen bildirim" }

        val alarm = NotificationChannel(
            ALARM_CHANNEL_ID, "Alarm", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Süre dolduğunda çıkan alarm"
            setSound(null, null)   // ses MediaPlayer ile, kademeli yükselerek çalınıyor
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 400, 600, 400, 600)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }
        nm.createNotificationChannels(listOf(timer, alarm))
    }

    override fun onDestroy() {
        // Servis kapanırken alarmın sesi/ses seviyesi askıda kalmasın
        stopAlarmSound()
        handler.removeCallbacks(tickRunnable)
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
