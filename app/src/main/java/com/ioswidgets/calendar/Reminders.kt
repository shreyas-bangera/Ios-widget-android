package com.ioswidgets.calendar

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.CalendarContract.CalendarAlerts
import com.ioswidgets.calendar.app.CalendarActivity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

data class Reminder(
    val id: Long = 0,
    val title: String,
    val notes: String = "",
    /** Without a time this is midnight UTC of the day, as for all-day events. */
    val due: Long,
    val hasTime: Boolean = true,
    val repeat: Repeat = Repeat.NEVER,
    val done: Boolean = false,
) {
    fun dayDue(zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(due).atZone(if (hasTime) zone else ZoneOffset.UTC).toLocalDate()

    /** When to notify: the exact time, or nine in the morning for a reminder without one. */
    fun alertAt(zone: ZoneId): Long =
        if (hasTime) due else dayDue(zone).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

    /** The first repeat after [now], or null when this reminder does not repeat. */
    fun next(now: Long, zone: ZoneId): Reminder? {
        if (repeat == Repeat.NEVER || repeat == Repeat.CUSTOM) return null
        val start = Instant.ofEpochMilli(due).atZone(if (hasTime) zone else ZoneOffset.UTC)
        var times = 0L
        while (true) {
            times++
            var at = when (repeat) {
                Repeat.WEEKLY -> start.plusWeeks(times)
                Repeat.FORTNIGHTLY -> start.plusWeeks(2 * times)
                Repeat.MONTHLY -> start.plusMonths(times)
                Repeat.YEARLY -> start.plusYears(times)
                else -> start.plusDays(times)
            }
            if (repeat == Repeat.WEEKDAYS && at.dayOfWeek.value > 5) continue
            val next = copy(due = at.toInstant().toEpochMilli())
            if (next.alertAt(zone) > now) return next
        }
    }
}

/** Reminders live in a small database of our own: Android has no shared store for them. */
class Reminders(private val context: Context) {
    private val db get() = database(context)

    fun all(): List<Reminder> = db.query("reminders", null, null, null, null, null, "due").use {
        buildList {
            while (it.moveToNext()) {
                add(
                    Reminder(
                        it.getLong(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4) != 0,
                        Repeat.entries.find { repeat -> repeat.name == it.getString(5) } ?: Repeat.NEVER, it.getInt(6) != 0,
                    ),
                )
            }
        }
    }

    fun find(id: Long) = all().find { it.id == id }

    fun events(): List<Event> = all().map {
        Event(
            id = -it.id, title = it.title, begin = it.due, end = if (it.hasTime) it.due else it.due + DAY,
            allDay = !it.hasTime, color = COLOR, recurring = it.repeat != Repeat.NEVER, reminder = true, done = it.done,
        )
    }

    fun save(reminder: Reminder): Long {
        val values = ContentValues().apply {
            put("title", reminder.title)
            put("notes", reminder.notes)
            put("due", reminder.due)
            put("has_time", reminder.hasTime)
            put("repeat", reminder.repeat.name)
            put("done", reminder.done)
        }
        val id = if (reminder.id == 0L) {
            db.insert("reminders", null, values)
        } else {
            reminder.id.also { db.update("reminders", values, "_id = ?", arrayOf("$it")) }
        }
        changed(id)
        return id
    }

    fun delete(id: Long) {
        db.delete("reminders", "_id = ?", arrayOf("$id"))
        changed(id)
    }

    /** Ticks or unticks a reminder. Ticking a repeating one moves it on to its next date. */
    fun setDone(id: Long, done: Boolean) {
        val reminder = find(id) ?: return
        save(reminder.takeIf { done }?.next(System.currentTimeMillis(), ZoneId.systemDefault()) ?: reminder.copy(done = done))
    }

    private fun changed(id: Long) {
        context.getSystemService(NotificationManager::class.java).cancel(Alerts.REMINDER, id.toInt())
        scheduleNext()
        listeners.forEach { it() }
        Widgets.refresh(context) {}
    }

    /** One alarm is enough: when it fires, the one after it is set. */
    fun scheduleNext(now: Long = System.currentTimeMillis()) {
        val zone = ZoneId.systemDefault()
        val next = all().filter { !it.done }.map { it.alertAt(zone) }.filter { it > now }.minOrNull()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, AlertReceiver::class.java).setAction(Alerts.ACTION_DUE).putExtra(Alerts.EXTRA_AT, next ?: 0),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        when {
            next == null -> alarms.cancel(intent)
            Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms() ->
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
        }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "reminders.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) = db.execSQL(
            """CREATE TABLE reminders (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, notes TEXT NOT NULL,
               due INTEGER NOT NULL, has_time INTEGER NOT NULL, repeat TEXT NOT NULL, done INTEGER NOT NULL)""",
        )

        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit
    }

    companion object {
        /** Called on whichever thread made the change. */
        val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
        const val COLOR = 0xFFFF9500.toInt()
        const val DAY = 86_400_000L

        private var helper: Helper? = null

        @Synchronized
        private fun database(context: Context): SQLiteDatabase =
            (helper ?: Helper(context.applicationContext).also { helper = it }).writableDatabase

        @Synchronized
        internal fun closeForTest() {
            helper?.close()
            helper = null
        }
    }
}

object Alerts {
    const val ACTION_DUE = "com.ioswidgets.calendar.REMINDER_DUE"
    const val ACTION_COMPLETE = "com.ioswidgets.calendar.COMPLETE"
    const val EXTRA_AT = "at"
    const val REMINDER = "reminder"
    const val EVENT = "event"
    private const val CHANNEL = "alerts"

    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun reminder(context: Context, reminder: Reminder) {
        val complete = PendingIntent.getBroadcast(
            context, reminder.id.toInt(),
            Intent(context, AlertReceiver::class.java).setAction(ACTION_COMPLETE).setData(Uri.parse("reminder://${reminder.id}")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val zone = ZoneId.systemDefault()
        val open = CalendarActivity.showDay(context, reminder.dayDue(zone))
        post(context, REMINDER, reminder.id.toInt(), reminder.title, reminder.notes, open) {
            addAction(Notification.Action.Builder(null, context.getString(R.string.complete), complete).build())
        }
    }

    fun event(context: Context, event: Event, text: String) =
        post(context, EVENT, event.id.toInt(), event.title, text, CalendarActivity.showEvent(context, event)) {}

    private fun post(
        context: Context, tag: String, id: Int, title: String, text: String, open: Intent, extra: Notification.Builder.() -> Unit,
    ) {
        if (!allowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.alerts), NotificationManager.IMPORTANCE_HIGH),
        )
        val tap = PendingIntent.getActivity(
            context, (tag + id).hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_calendar)
            .setColor(0xFFFF383C.toInt())
            .setContentTitle(title)
            .setContentText(text.ifEmpty { null })
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(if (tag == EVENT) Notification.CATEGORY_EVENT else Notification.CATEGORY_REMINDER)
            .apply(extra)
            .build()
        manager.notify(tag, id, notification)
    }
}

/** Our own reminder alarms, and the calendar provider's broadcast when an event's alert is due. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        Thread {
            try {
                handle(context.applicationContext, intent)
            } finally {
                pending?.finish()
            }
        }.start()
    }

    private fun handle(context: Context, intent: Intent) {
        val reminders = Reminders(context)
        val now = System.currentTimeMillis()
        when (intent.action) {
            Alerts.ACTION_DUE -> {
                val at = intent.getLongExtra(Alerts.EXTRA_AT, now)
                val zone = ZoneId.systemDefault()
                reminders.all().filter { !it.done && it.alertAt(zone) in at..maxOf(at, now) }
                    .forEach { Alerts.reminder(context, it) }
                reminders.scheduleNext(maxOf(at, now))
            }
            Alerts.ACTION_COMPLETE -> intent.data?.host?.toLongOrNull()?.let { reminders.setDone(it, true) }
            CalendarContract.ACTION_EVENT_REMINDER -> if (Prefs(context).eventAlerts) eventAlerts(context, intent)
            else -> reminders.scheduleNext() // Boot, update or clock change: alarms were lost or moved.
        }
    }

    private fun eventAlerts(context: Context, intent: Intent) {
        val repository = CalendarRepository(context)
        if (!repository.hasPermission()) return
        val at = intent.data?.lastPathSegment?.toLongOrNull() ?: return
        val enabled = repository.calendars().filter { it.enabled }.map { it.id }.toSet()
        val labels = Labels(context, ZoneId.systemDefault())
        context.contentResolver.query(
            CalendarAlerts.CONTENT_URI,
            arrayOf(
                CalendarAlerts.EVENT_ID, CalendarAlerts.TITLE, CalendarAlerts.BEGIN, CalendarAlerts.END,
                CalendarAlerts.ALL_DAY, CalendarAlerts.EVENT_LOCATION, CalendarAlerts.CALENDAR_ID,
            ),
            "${CalendarAlerts.ALARM_TIME} = ?", arrayOf("$at"), null,
        )?.use {
            while (it.moveToNext()) {
                if (it.getLong(6) !in enabled) continue
                val event = Event(
                    it.getLong(0), it.getString(1).orEmpty().ifEmpty { context.getString(R.string.untitled) },
                    it.getLong(2), it.getLong(3), it.getInt(4) != 0, 0,
                )
                val time = labels.timeRange(event, event.firstDay(ZoneId.systemDefault()))
                Alerts.event(context, event, listOf(time, it.getString(5).orEmpty()).filter(String::isNotEmpty).joinToString(" · "))
            }
        }
    }
}
