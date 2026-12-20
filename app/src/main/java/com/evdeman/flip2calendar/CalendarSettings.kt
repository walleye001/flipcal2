package com.evdeman.flip2calendar

import android.content.Context
import android.util.TypedValue
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

object CalendarSettings {
    const val KEY_HISTORY_DAYS = "history_days"
    const val DEFAULT_HISTORY_DAYS = 7
    const val MAX_HISTORY_DAYS = 30
    const val KEY_SYNC_MINUTES = "feed_sync_minutes"
    const val DEFAULT_SYNC_MINUTES = 60
    const val KEY_HIGH_CONTRAST = "high_contrast"
    const val KEY_THEME = "theme"
    const val KEY_DEFAULT_AGENDA = "default_agenda"
    const val KEY_SHOW_GOOGLE_EVENTS = "show_google_events"
    const val KEY_SHOW_ICAL_EVENTS = "show_ical_events"
    const val KEY_SHOW_ICLOUD_EVENTS = "show_icloud_events"
    const val KEY_SHOW_ICLOUD_DIAGNOSTICS = "show_icloud_diagnostics"
    const val KEY_SHOW_GOOGLE_DIAGNOSTICS = "show_google_diagnostics"
    const val KEY_SHOW_ICAL_DIAGNOSTICS = "show_ical_diagnostics"
    const val KEY_SHOW_DEVICE_DIAGNOSTICS = "show_device_diagnostics"
    val syncIntervals = listOf(0, 15, 60, 360, 720, 1440)
    val themeNames = listOf("Dark", "High contrast yellow", "Ocean", "Plum",
        "Studio", "Forest", "Midnight", "Miami", "Light", "Ice", "Stormtrooper", "SicEm", "Ember")

    fun historyDays(context: Context): Int =
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_HISTORY_DAYS, DEFAULT_HISTORY_DAYS)
            .coerceIn(0, MAX_HISTORY_DAYS)

    fun syncMinutes(context: Context): Int =
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SYNC_MINUTES, DEFAULT_SYNC_MINUTES)

    fun themeIndex(context: Context): Int {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val legacy = if (prefs.getBoolean(KEY_HIGH_CONTRAST, false)) 1 else 0
        return prefs.getInt(KEY_THEME, legacy).coerceIn(themeNames.indices)
    }

    fun applyTheme(activity: AppCompatActivity) {
        activity.setTheme(when (themeIndex(activity)) {
            1 -> R.style.Theme_Flip2Calendar_HighContrast
            2 -> R.style.Theme_Flip2Calendar_Ocean
            3 -> R.style.Theme_Flip2Calendar_Plum
            4 -> R.style.Theme_Flip2Calendar_Studio
            5 -> R.style.Theme_Flip2Calendar_Forest
            6 -> R.style.Theme_Flip2Calendar_Midnight
            7 -> R.style.Theme_Flip2Calendar_Miami
            8 -> R.style.Theme_Flip2Calendar_Light
            9 -> R.style.Theme_Flip2Calendar_Ice
            10 -> R.style.Theme_Flip2Calendar_Stormtrooper
            11 -> R.style.Theme_Flip2Calendar_SicEm
            12 -> R.style.Theme_Flip2Calendar_Ember
            else -> R.style.Theme_Flip2Calendar
        })
    }
}

internal fun themeColor(context: Context, attribute: Int): Int {
    val value = TypedValue()
    check(context.theme.resolveAttribute(attribute, value, true)) { "Missing theme color $attribute" }
    return if (value.resourceId != 0) ContextCompat.getColor(context, value.resourceId) else value.data
}
