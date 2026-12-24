package com.ioswidgets.calendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

abstract class CalendarWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        refresh(context)

    override fun onDeleted(context: Context, ids: IntArray) {
        val prefs = Prefs(context)
        ids.forEach(prefs::forget)
    }

    protected fun refresh(context: Context) = Widgets.refresh(context, goAsync())
}

class AgendaWidget : CalendarWidget() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SELECT_DAY) return super.onReceive(context, intent)
        val uri = intent.data ?: return
        val id = uri.host?.toIntOrNull() ?: return
        val day = uri.lastPathSegment?.toLongOrNull() ?: return
        Prefs(context).selectDay(id, LocalDate.ofEpochDay(day), LocalDate.now())
        refresh(context)
    }

    companion object {
        const val ACTION_SELECT_DAY = "com.ioswidgets.calendar.SELECT_DAY"
    }
}

class UpNextWidget : CalendarWidget()

/** Runs for our own alarm and when the clock, time zone, language or app version changes. */
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Widgets.refresh(context, goAsync())
}

object Widgets {
    private const val TAG = "CalendarWidgets"
    private val worker = Executors.newSingleThreadExecutor()

    /** Redraws every widget off the main thread, then calls [done]. */
    fun refresh(context: Context, done: () -> Unit) {
        val app = context.applicationContext
        worker.execute {
            try {
                // Scheduling before [done] makes the system hand over changes made while we were drawing.
                if (redraw(app)) CalendarChangeJob.schedule(app) else CalendarChangeJob.cancel(app)
            } catch (e: Exception) {
                Log.e(TAG, "Could not refresh widgets", e)
            } finally {
                done()
            }
        }
    }

    // goAsync() returns null when a receiver is called directly rather than by the system.
    fun refresh(context: Context, pending: BroadcastReceiver.PendingResult?) =
        refresh(context) { pending?.finish() }

    /** Returns false when there are no widgets to draw. */
    private fun redraw(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        val agendas = manager.getAppWidgetIds(ComponentName(context, AgendaWidget::class.java))
        val upNexts = manager.getAppWidgetIds(ComponentName(context, UpNextWidget::class.java))
        if (agendas.isEmpty() && upNexts.isEmpty()) return false

        val prefs = Prefs(context)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val repository = CalendarRepository(context, prefs)
        val states = mutableMapOf<LocalDate, CalendarState>()
        fun stateFor(day: LocalDate) = states.getOrPut(day) { repository.load(day, day, zone) }

        for (id in agendas) {
            val day = prefs.selectedDay(id, today)
            val renderer = WidgetRenderer(
                context, prefs.widgetTheme(id), now, zone, weekStart = prefs.weekStart ?: DayOfWeek.MONDAY,
            )
            update(manager, id) { size -> renderer.agenda(stateFor(day), day, size, id) }
        }
        for (id in upNexts) {
            val renderer = WidgetRenderer(
                context, prefs.widgetTheme(id), now, zone, weekStart = prefs.weekStart ?: DayOfWeek.MONDAY,
            )
            update(manager, id) { size -> renderer.upNext(stateFor(today), size) }
        }
        val events = (stateFor(today) as? CalendarState.Ready)?.events.orEmpty()
        scheduleRefresh(context, Agenda.nextRefresh(events, now, zone))
        return true
    }

    private fun update(manager: AppWidgetManager, id: Int, render: (SizeF) -> RemoteViews) {
        try {
            manager.updateAppWidget(id, sized(manager.getAppWidgetOptions(id), render))
        } catch (e: RuntimeException) {
            Log.e(TAG, "Could not draw widget $id", e) // One bad widget must not stop the others.
        }
    }

    private fun sized(options: Bundle, render: (SizeF) -> RemoteViews): RemoteViews {
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                .orEmpty().filter { it.width > 0 && it.height > 0 }.distinct().take(4)
            if (sizes.isNotEmpty()) return RemoteViews(sizes.associateWith(render))
        }
        fun option(key: String) = options.getInt(key).toFloat()
        val portrait = SizeF(
            option(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), option(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
        )
        val landscape = SizeF(
            option(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH), option(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
        )
        fun usable(size: SizeF) = size.width > 0 && size.height > 0
        return when {
            !usable(portrait) -> render(SizeF(320f, 320f)) // The launcher has not measured it yet.
            !usable(landscape) || landscape == portrait -> render(portrait)
            else -> RemoteViews(render(landscape), render(portrait))
        }
    }

    /** Does not wake the phone: a sleeping screen needs no countdown. */
    private fun scheduleRefresh(context: Context, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, RefreshReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExact(AlarmManager.RTC, at, intent)
        } else {
            alarms.set(AlarmManager.RTC, at, intent)
        }
    }
}
