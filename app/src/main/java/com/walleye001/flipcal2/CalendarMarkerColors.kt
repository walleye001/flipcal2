package com.walleye001.flipcal2

import android.content.Context
import android.graphics.Color
import android.util.TypedValue

internal class CalendarMarkerColors(context: Context) {
    private val assignments = context.getSharedPreferences("calendar_marker_colors", Context.MODE_PRIVATE)
    private val palette: IntArray

    init {
        val value = TypedValue()
        check(context.theme.resolveAttribute(R.attr.calendarMarkerPalette, value, true) && value.resourceId != 0) {
            "Missing calendar marker palette"
        }
        val colors = context.resources.obtainTypedArray(value.resourceId)
        try {
            palette = IntArray(colors.length()) { colors.getColor(it, Color.TRANSPARENT) }
        } finally {
            colors.recycle()
        }
        check(palette.isNotEmpty() && palette.all { Color.alpha(it) == 255 }) { "Invalid calendar marker palette" }
    }

    fun colorFor(event: CalendarEvent): Int {
        if (event.source != CalendarSource.LOCAL && event.source != CalendarSource.ICAL &&
            event.calendarColor != null) return event.calendarColor
        val calendarId = event.markerCalendarId ?: event.calendarId
        check(calendarId.isNotBlank()) { "Calendar marker requires a calendar ID" }
        val id = "${event.source}:$calendarId"
        val saved = assignments.getInt(id, -1)
        val index = if (saved >= 0) {
            saved % palette.size
        } else {
            val used = assignments.all.values.filterIsInstance<Int>().toSet()
            val slot = palette.indices.firstOrNull { it !in used } ?: Math.floorMod(id.hashCode(), palette.size)
            assignments.edit().putInt(id, slot).apply()
            slot
        }
        return palette[index]
    }
}
