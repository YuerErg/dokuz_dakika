package com.example.dokuzdakika

import android.content.Context

/** Kullanıcının seçtiği odak ve mola süreleri (telefonda kalıcı olarak saklanır). */
object TimerSettings {

    private const val PREFS = "timer_settings"
    private const val KEY_WORK_MINUTES = "work_minutes"
    private const val KEY_COOLDOWN_SECONDS = "cooldown_seconds"

    const val MIN_WORK_MINUTES = 1
    const val MAX_WORK_MINUTES = 60
    const val DEFAULT_WORK_MINUTES = 9

    val COOLDOWN_OPTIONS = intArrayOf(5, 10, 20, 30, 60)
    const val DEFAULT_COOLDOWN_SECONDS = 20

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isValidWorkMinutes(value: Int?): Boolean =
        value != null && value in MIN_WORK_MINUTES..MAX_WORK_MINUTES

    fun workMinutes(context: Context): Int {
        val value = prefs(context).getInt(KEY_WORK_MINUTES, DEFAULT_WORK_MINUTES)
        return if (isValidWorkMinutes(value)) value else DEFAULT_WORK_MINUTES
    }

    fun setWorkMinutes(context: Context, minutes: Int) {
        if (!isValidWorkMinutes(minutes)) return
        prefs(context).edit().putInt(KEY_WORK_MINUTES, minutes).apply()
    }

    fun cooldownSeconds(context: Context): Int {
        val value = prefs(context).getInt(KEY_COOLDOWN_SECONDS, DEFAULT_COOLDOWN_SECONDS)
        return if (value in COOLDOWN_OPTIONS) value else DEFAULT_COOLDOWN_SECONDS
    }

    fun setCooldownSeconds(context: Context, seconds: Int) {
        if (seconds !in COOLDOWN_OPTIONS) return
        prefs(context).edit().putInt(KEY_COOLDOWN_SECONDS, seconds).apply()
    }

    fun workDurationMs(context: Context): Long = workMinutes(context) * 60_000L
    fun cooldownDurationMs(context: Context): Long = cooldownSeconds(context) * 1000L
}
