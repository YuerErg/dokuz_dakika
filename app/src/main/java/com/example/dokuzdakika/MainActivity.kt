package com.example.dokuzdakika

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQ_NOTIFICATIONS = 101
        private const val UI_REFRESH_MS = 200L

        private val COLOR_BG = Color.parseColor("#121212")
        private val COLOR_SURFACE = Color.parseColor("#1E1E1E")
        private val COLOR_BORDER = Color.parseColor("#3A3A3A")
        private val COLOR_TEXT_DIM = Color.parseColor("#9E9E9E")
        private val COLOR_FOCUS = Color.parseColor("#26A69A")    // odak: deniz yeşili
        private val COLOR_COOLDOWN = Color.parseColor("#FFB74D") // mola: turuncu
        private val COLOR_ALARM = Color.parseColor("#EF5350")    // alarm: kırmızı
        private val COLOR_STOP = Color.parseColor("#424242")     // durdur: gri
    }

    private lateinit var statusText: TextView
    private lateinit var timeText: TextView
    private lateinit var ringView: RingView
    private lateinit var settingsPanel: LinearLayout
    private lateinit var workInput: EditText
    private lateinit var workError: TextView
    private val cooldownChips = mutableListOf<TextView>()
    private lateinit var stopAlarmBtn: Button
    private lateinit var toggleBtn: Button
    private lateinit var hintText: TextView

    private var selectedCooldown = TimerSettings.DEFAULT_COOLDOWN_SECONDS
    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastShownState: TimerService.TimerState? = null

    private val uiRefresh = object : Runnable {
        override fun run() {
            refreshTimer()
            uiHandler.postDelayed(this, UI_REFRESH_MS)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TimerService.restoreState(this)
        selectedCooldown = TimerSettings.cooldownSeconds(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }

        // --- Durum yazısı ---
        statusText = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }
        root.addView(statusText)

        // --- Halka + sayaç ---
        val metrics = resources.displayMetrics
        val ringSize = (minOf(metrics.widthPixels, metrics.heightPixels) * 0.68f).toInt()
        val ringFrame = FrameLayout(this)
        ringView = RingView(this)
        timeText = TextView(this).apply {
            textSize = 56f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        ringFrame.addView(ringView, FrameLayout.LayoutParams(ringSize, ringSize))
        ringFrame.addView(
            timeText,
            FrameLayout.LayoutParams(ringSize, ringSize).apply { gravity = Gravity.CENTER }
        )
        root.addView(
            ringFrame,
            LinearLayout.LayoutParams(ringSize, ringSize).apply { setMargins(0, dp(24), 0, dp(24)) }
        )

        // --- Ayarlar (sadece sayaç kapalıyken düzenlenebilir) ---
        settingsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        settingsPanel.addView(label("Odak süresi"))

        val workRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        workInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(2))
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            gravity = Gravity.CENTER
            textSize = 24f
            setTextColor(Color.WHITE)
            setHintTextColor(COLOR_TEXT_DIM)
            hint = TimerSettings.DEFAULT_WORK_MINUTES.toString()
            setSelectAllOnFocus(true)
            background = roundedBox(COLOR_SURFACE, COLOR_BORDER)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setText(TimerSettings.workMinutes(this@MainActivity).toString())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    onWorkInputChanged()
                }
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    hideKeyboard()
                    true
                } else {
                    false
                }
            }
        }
        workRow.addView(workInput, LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT))
        workRow.addView(TextView(this).apply {
            text = "dakika"
            textSize = 18f
            setTextColor(Color.LTGRAY)
            setPadding(dp(12), 0, 0, 0)
        })
        settingsPanel.addView(workRow)

        workError = TextView(this).apply {
            text = "${TimerSettings.MIN_WORK_MINUTES} ile ${TimerSettings.MAX_WORK_MINUTES} arasında bir sayı yaz"
            textSize = 13f
            setTextColor(COLOR_ALARM)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        settingsPanel.addView(workError)

        settingsPanel.addView(label("Mola süresi").apply { setPadding(0, dp(20), 0, dp(8)) })
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (seconds in TimerSettings.COOLDOWN_OPTIONS) {
            val chip = TextView(this).apply {
                text = "$seconds sn"
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                tag = seconds
                setOnClickListener { selectCooldown(seconds) }
            }
            cooldownChips.add(chip)
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
            )
        }
        settingsPanel.addView(
            chipRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            settingsPanel,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // --- Butonlar ---
        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(16), 0, 0) }

        stopAlarmBtn = styledButton(COLOR_ALARM).apply {
            visibility = View.GONE
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener { sendServiceAction(TimerService.ACTION_STOP_ALARM) }
        }
        toggleBtn = styledButton(COLOR_FOCUS).apply {
            setOnClickListener { onToggleClicked() }
        }
        root.addView(stopAlarmBtn, btnParams)
        root.addView(toggleBtn, LinearLayout.LayoutParams(btnParams).apply { topMargin = dp(24) })

        hintText = TextView(this).apply {
            textSize = 13f
            setTextColor(COLOR_COOLDOWN)
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
            visibility = View.GONE
        }
        root.addView(hintText)

        // Küçük ekranda / yatay modda sığmazsa kaydırılabilsin
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(COLOR_BG)
            addView(root, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER })
        }
        setContentView(scroll)

        updateCooldownChips()

        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
        refreshTimer()
    }

    override fun onResume() {
        super.onResume()
        TimerService.restoreState(this)
        lastShownState = null   // durum metinlerini zorla yenile
        updatePermissionHint()
        uiHandler.post(uiRefresh)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(uiRefresh)
    }

    // ---------------- Ayarlar ----------------

    private fun parseWorkInput(): Int? = workInput.text.toString().trim().toIntOrNull()

    private fun onWorkInputChanged() {
        val value = parseWorkInput()
        if (TimerSettings.isValidWorkMinutes(value)) {
            workError.visibility = View.GONE
            TimerSettings.setWorkMinutes(this, value!!)
        } else if (workInput.text.isNotEmpty()) {
            workError.visibility = View.VISIBLE
        } else {
            workError.visibility = View.GONE
        }
        refreshTimer()
    }

    private fun selectCooldown(seconds: Int) {
        if (TimerService.currentState != TimerService.TimerState.IDLE) return
        selectedCooldown = seconds
        TimerSettings.setCooldownSeconds(this, seconds)
        updateCooldownChips()
    }

    private fun updateCooldownChips() {
        for (chip in cooldownChips) {
            val selected = chip.tag == selectedCooldown
            chip.background = if (selected) {
                roundedBox(COLOR_COOLDOWN, COLOR_COOLDOWN)
            } else {
                roundedBox(COLOR_SURFACE, COLOR_BORDER)
            }
            chip.setTextColor(if (selected) Color.BLACK else Color.LTGRAY)
        }
    }

    /** Sayaç çalışırken ayarlar kilitlenir. */
    private fun setSettingsEnabled(enabled: Boolean) {
        workInput.isEnabled = enabled
        cooldownChips.forEach { it.isEnabled = enabled }
        settingsPanel.alpha = if (enabled) 1f else 0.4f
        if (!enabled) {
            workInput.clearFocus()
            hideKeyboard()
        }
    }

    // ---------------- Butonlar ----------------

    private fun onToggleClicked() {
        if (TimerService.currentState != TimerService.TimerState.IDLE) {
            sendServiceAction(TimerService.ACTION_STOP_ALL)
            return
        }
        val minutes = parseWorkInput()
        if (!TimerSettings.isValidWorkMinutes(minutes)) {
            workError.visibility = View.VISIBLE
            workInput.requestFocus()
            return
        }
        TimerSettings.setWorkMinutes(this, minutes!!)
        TimerSettings.setCooldownSeconds(this, selectedCooldown)
        workInput.clearFocus()
        hideKeyboard()
        sendServiceAction(TimerService.ACTION_START)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, TimerService::class.java).apply { this.action = action }
        if (action == TimerService.ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    // ---------------- Ekran güncelleme ----------------

    private fun refreshTimer() {
        val state = TimerService.currentState

        when (state) {
            TimerService.TimerState.IDLE -> {
                val minutes = parseWorkInput()
                timeText.text = if (TimerSettings.isValidWorkMinutes(minutes)) {
                    String.format(Locale.US, "%02d:00", minutes)
                } else {
                    "--:--"
                }
                ringView.ringColor = COLOR_FOCUS
                ringView.progress = 1f
                ringView.alpha = 0.35f
            }
            TimerService.TimerState.RUNNING, TimerService.TimerState.COOLDOWN -> {
                val secs = TimerService.secondsLeft()
                timeText.text = String.format(Locale.US, "%02d:%02d", secs / 60, secs % 60)
                val total = TimerService.phaseDurationMs
                ringView.ringColor =
                    if (state == TimerService.TimerState.RUNNING) COLOR_FOCUS else COLOR_COOLDOWN
                ringView.progress = if (total > 0) TimerService.remainingMs().toFloat() / total else 0f
                ringView.alpha = 1f
            }
            TimerService.TimerState.ALARMING -> {
                timeText.text = "00:00"
                ringView.ringColor = COLOR_ALARM
                ringView.progress = 1f
                // Yavaşça yanıp sönen halka
                ringView.alpha = if ((SystemClock.elapsedRealtime() / 600) % 2 == 0L) 1f else 0.45f
            }
        }

        if (state == lastShownState) return
        lastShownState = state

        statusText.text = when (state) {
            TimerService.TimerState.IDLE -> "Hazır"
            TimerService.TimerState.RUNNING -> "Odaklanma süresi"
            TimerService.TimerState.ALARMING -> "SÜRE DOLDU!"
            TimerService.TimerState.COOLDOWN -> "Mola, yeni döngü başlıyor"
        }

        val idle = state == TimerService.TimerState.IDLE
        setSettingsEnabled(idle)

        stopAlarmBtn.text = "YENİ DÖNGÜYÜ BAŞLAT\n(${TimerSettings.cooldownSeconds(this)} sn mola)"
        if (state == TimerService.TimerState.ALARMING) {
            growAlarmButton()
        } else {
            alarmBtnAnimator?.cancel()
            stopAlarmBtn.visibility = View.GONE
        }

        // Saat sadece odak süresinde durdurulabilir; alarm ve molada buton gizlenir
        val canToggle = idle || state == TimerService.TimerState.RUNNING
        toggleBtn.visibility = if (canToggle) View.VISIBLE else View.GONE
        toggleBtn.text = if (idle) "Başlat" else "Durdur"
        setButtonColor(toggleBtn, if (idle) COLOR_FOCUS else COLOR_STOP)

        setShowOnLockScreen(state == TimerService.TimerState.ALARMING)
    }

    private var alarmBtnAnimator: ValueAnimator? = null

    /** Alarm çalarken "yeni döngü" butonu aşağıya doğru büyüyerek açılır. */
    private fun growAlarmButton() {
        val start = dp(56)
        val end = maxOf(dp(160), (resources.displayMetrics.heightPixels * 0.28f).toInt())
        stopAlarmBtn.visibility = View.VISIBLE
        alarmBtnAnimator?.cancel()
        alarmBtnAnimator = ValueAnimator.ofInt(start, end).apply {
            duration = 600L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                stopAlarmBtn.layoutParams = stopAlarmBtn.layoutParams.apply { height = it.animatedValue as Int }
            }
            start()
        }
    }

    // ---------------- Yardımcılar ----------------

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(COLOR_TEXT_DIM)
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, dp(8))
    }

    private fun roundedBox(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(12).toFloat()
    }

    /** Dokunma efekti (ripple) korunan, yuvarlak köşeli renkli buton. */
    private fun styledButton(color: Int): Button = Button(this).apply {
        textSize = 18f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        setButtonColor(this, color)
    }

    private fun setButtonColor(button: Button, color: Int) {
        val shape = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(28).toFloat()
        }
        button.background =
            RippleDrawable(ColorStateList.valueOf(Color.parseColor("#40FFFFFF")), shape, null)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(workInput.windowToken, 0)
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
}
