package com.ioswidgets.calendar

import android.content.Context
import java.time.LocalDate

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    var defaultTheme: Theme
        get() = theme("theme") ?: Theme.SYSTEM
        set(value) = store.edit().putString("theme", value.name).apply()

    fun widgetTheme(widgetId: Int): Theme = theme("theme_$widgetId") ?: defaultTheme

    fun setWidgetTheme(widgetId: Int, theme: Theme) =
        store.edit().putString("theme_$widgetId", theme.name).apply()

    private fun theme(key: String) = store.getString(key, null)?.let { name -> Theme.entries.find { it.name == name } }

    /** Null until the user has switched this calendar on or off in the app. */
    fun calendarEnabled(id: Long): Boolean? =
        if (store.contains("calendar_$id")) store.getBoolean("calendar_$id", true) else null

    fun setCalendarEnabled(id: Long, enabled: Boolean) =
        store.edit().putBoolean("calendar_$id", enabled).apply()

    /** The day picked in the week strip. A pick lasts only for the day it was made on. */
    fun selectedDay(widgetId: Int, today: LocalDate): LocalDate =
        if (store.getLong("picked_on_$widgetId", Long.MIN_VALUE) == today.toEpochDay()) {
            LocalDate.ofEpochDay(store.getLong("day_$widgetId", today.toEpochDay()))
        } else {
            today
        }

    fun selectDay(widgetId: Int, day: LocalDate, today: LocalDate) = store.edit()
        .putLong("day_$widgetId", day.toEpochDay())
        .putLong("picked_on_$widgetId", today.toEpochDay())
        .apply()

    fun forget(widgetId: Int) = store.edit()
        .remove("theme_$widgetId").remove("day_$widgetId").remove("picked_on_$widgetId")
        .apply()
}
