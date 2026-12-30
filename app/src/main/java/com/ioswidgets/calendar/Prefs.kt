package com.ioswidgets.calendar

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** What a tap on a widget opens. */
enum class WidgetView { MONTH, DAY, YEAR }

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    var defaultTheme: Theme
        get() = theme("theme") ?: Theme.SYSTEM
        set(value) = store.edit().putString("theme", value.name).apply()

    fun widgetTheme(widgetId: Int): Theme = theme("theme_$widgetId") ?: defaultTheme

    fun setWidgetTheme(widgetId: Int, theme: Theme) =
        store.edit().putString("theme_$widgetId", theme.name).apply()

    private fun theme(key: String) = store.getString(key, null)?.let { name -> Theme.entries.find { it.name == name } }

    /** Monday or Sunday, or null to follow the phone's region. */
    var weekStart: DayOfWeek?
        get() = store.getInt("week_start", 0).takeIf { it != 0 }?.let(DayOfWeek::of)
        set(value) = store.edit().putInt("week_start", value?.value ?: 0).apply()

    var accent: Accent
        get() = store.getString("accent", null)?.let { name -> Accent.entries.find { it.name == name } } ?: Accent.RED
        set(value) = store.edit().putString("accent", value.name).apply()

    /** List, unless another has been chosen since it became the main look. */
    var monthStyle: Int by int("month_view", 3)
    var dayStyle: Int by int("day_style", 0)
    var hourHeight: Int by int("hour_height", 60)

    /** Off by default because Google Calendar already sends alerts for the same events. */
    var eventAlerts: Boolean
        get() = store.getBoolean("event_alerts", false)
        set(value) = store.edit().putBoolean("event_alerts", value).apply()

    var widgetView: WidgetView
        get() = store.getString("widget_view", null)?.let { name -> WidgetView.entries.find { it.name == name } } ?: WidgetView.MONTH
        set(value) = store.edit().putString("widget_view", value.name).apply()

    /** Whether tapping an event on a widget opens that event, rather than only [widgetView]. */
    var widgetOpensEvents: Boolean
        get() = store.getBoolean("widget_opens_events", true)
        set(value) = store.edit().putBoolean("widget_opens_events", value).apply()

    var welcomed: Boolean
        get() = store.getBoolean("welcomed", false)
        set(value) = store.edit().putBoolean("welcomed", value).apply()

    /** The calendar last used for a new event, or -1. */
    var lastCalendar: Long
        get() = store.getLong("last_calendar", -1)
        set(value) = store.edit().putLong("last_calendar", value).apply()

    private fun int(key: String, default: Int) = object : ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = store.getInt(key, default)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) = store.edit().putInt(key, value).apply()
    }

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
