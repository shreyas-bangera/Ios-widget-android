package com.ioswidgets.calendar.app

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.ioswidgets.calendar.CalendarInfo
import com.ioswidgets.calendar.CalendarRepository
import com.ioswidgets.calendar.Draft
import com.ioswidgets.calendar.EventColor
import com.ioswidgets.calendar.EventColors
import com.ioswidgets.calendar.EventDetails
import com.ioswidgets.calendar.EventEditor
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Kind
import com.ioswidgets.calendar.Labels
import com.ioswidgets.calendar.Look
import com.ioswidgets.calendar.Looks
import com.ioswidgets.calendar.Prefs
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Reminder
import com.ioswidgets.calendar.Reminders
import com.ioswidgets.calendar.Repeat
import com.ioswidgets.calendar.Rrule
import com.ioswidgets.calendar.Scope
import com.ioswidgets.calendar.Widgets
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Creates and edits events and reminders. */
class EditorSheet private constructor(
    private val shell: Shell,
    private val calendars: List<CalendarInfo>,
    /** The event colours of each calendar, by its id. */
    private val palettes: Map<Long, List<EventColor>>,
    private val original: EventDetails?,
    private val reminder: Reminder?,
    draft: Draft,
    private var asReminder: Boolean,
) {
    private val context = shell.context
    private val prefs = Prefs(context)
    private val zone = ZoneId.systemDefault()
    private val labels = Labels(context, zone)
    private val weekStart = weekStartOf(context, prefs)

    // What is being edited.
    private var start: LocalDateTime
    private var end: LocalDateTime
    private var allDay = draft.allDay
    private var calendar = calendars.find { it.id == draft.calendarId } ?: calendars.firstOrNull()
    private var repeat = Rrule.repeatOf(draft.rule)
    private val customRule = draft.rule
    private var until = Rrule.until(draft.rule, zone)
    private var alerts = draft.alerts
    private var busy = draft.busy
    private var color = draft.color
    private var look = original?.let { Looks(context).of(it.id) } ?: Look()
    private var pickers: LookPickers? = null
    private var hasTime = reminder?.hasTime ?: true

    init {
        fun local(at: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), if (draft.allDay) ZoneOffset.UTC else zone)
        start = local(draft.begin)
        // Shown as the last day itself, though stored as the midnight after it.
        end = if (draft.allDay) local(maxOf(draft.begin, draft.end - 1)).toLocalDate().atStartOfDay() else local(draft.end)
        reminder?.let {
            start = if (it.hasTime) local(it.due) else it.dayDue(zone).atTime(9, 0)
            repeat = it.repeat
        }
    }

    private val body = context.column()
    private val title = field(R.string.title, reminder?.title ?: draft.title, 19f, Face.SEMIBOLD, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    private val location = field(R.string.location, draft.location, capital = InputType.TYPE_TEXT_FLAG_CAP_WORDS)
    private val guests = field(R.string.invitees_hint, draft.guests.joinToString(", "), capital = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
    private val notes = field(R.string.notes, reminder?.notes ?: draft.notes, capital = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
    private val bar = View(context)
    private val suggestion = context.line()
    private lateinit var save: View
    private lateinit var sheet: Sheet
    private var saving = false
    private val untouched: List<Any?>

    init {
        untouched = state()
    }

    private fun state(): List<Any?> = listOf(
        title.text.toString(), location.text.toString(), guests.text.toString(), notes.text.toString(),
        start, end, allDay, calendar?.id, repeat, until, alerts, busy, hasTime, color, look,
    )

    private fun open() {
        val centre: View = if (original == null && reminder == null && calendar != null) {
            Segments(context, listOf(R.string.event, R.string.reminder), if (asReminder) 1 else 0) {
                asReminder = it == 1
                build()
            }.apply { layoutParams = FrameLayout.LayoutParams(212.dp, 44.dp) }
        } else {
            context.text(context.getString(if (asReminder) (if (reminder == null) R.string.new_reminder else R.string.reminder) else R.string.edit_event), 17f, Face.SEMIBOLD)
                .apply { gravity = Gravity.CENTER }
        }
        save = context.solidButton(Ui.colors.tint, R.drawable.ic_check, R.string.done) { save() }
        sheet = Sheet(shell, centre, body, save) {
            val changed = state() != untouched
            if (changed) Popover(shell, sheet.closeButton, listOf(
                MenuItem(context.getString(R.string.discard), destructive = true) { sheet.dismiss() },
                MenuItem(context.getString(R.string.keep_editing)) {},
            )).open()
            !changed
        }
        title.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(text: Editable) = titled()
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
        })
        build()
        titled()
        sheet.open()
        if (original == null && reminder == null) {
            title.postDelayed({
                title.requestFocus()
                context.getSystemService(InputMethodManager::class.java).showSoftInput(title, 0)
            }, 280)
        }
    }

    // The form

    private fun build() {
        for (view in listOf(title, location, guests, notes, bar, suggestion)) (view.parent as? android.view.ViewGroup)?.removeView(view)
        body.removeAllViews()
        if (asReminder) reminderForm() else eventForm()
    }

    private fun heading(build: Group.() -> Unit) {
        val group = Group(context)
        group.add(context.line {
            paintBar()
            addView(bar, LinearLayout.LayoutParams(5.dp, 26.dp).apply { marginStart = 14.dp })
            addView(title, weighted())
        })
        group.build()
        body.addView(group.view, spaced(bottom = 0))
        body.addView(suggestion, spaced(top = 8))
        suggestion.visibility = View.GONE
        guess(title.text.toString())
    }

    private fun paintBar() {
        bar.background = rounded(if (asReminder) Reminders.COLOR else (color ?: calendar?.color ?: Ui.colors.blue) or 0xFF000000.toInt(), 3f)
    }

    private fun eventForm() {
        heading {}
        val times = Group(context)
        dateRows(times, R.string.starts, { start }, { allDay }) { moveStart(it) }
        dateRows(times, R.string.ends, { end }, { allDay }) {
            end = it
            refresh()
        }
        val whole = Toggle(context).apply {
            contentDescription = context.getString(R.string.all_day_title)
            set(allDay, false)
            onToggle = {
                allDay = it
                alerts = if (it) emptyList() else listOf(DEFAULT_ALERT)
                build()
            }
        }
        times.row(context.getString(R.string.all_day_title), end = whole) { whole.performClick() }
        body.addView(times.view, spaced(top = 16))

        val repeats = Group(context)
        repeatRows(repeats, withEnd = true)
        body.addView(repeats.view, spaced(top = 16))

        val place = Group(context)
        place.add(withIcon(R.drawable.ic_location, location), 52)
        place.add(withIcon(R.drawable.ic_people, guests), 52)
        body.addView(place.view, spaced(top = 16))

        body.addView(context.heading(R.string.options))
        val options = Group(context)
        choiceRow(options, R.string.calendar, R.drawable.ic_calendar, { calendar?.name.orEmpty() }) {
            calendars.map { info ->
                MenuItem(info.name, checked = info.id == calendar?.id, color = info.color) {
                    calendar = info
                    color = color?.let { EventColors.nearest(palettes[info.id].orEmpty(), it)?.color }
                    build() // Each account has colours of its own.
                }
            }
        }
        calendar?.let { info ->
            ColorPicker(context, info.color, palettes[info.id].orEmpty(), color) {
                color = it
                paintBar()
                pickers?.refresh()
            }.addTo(options, ::toggle)
        }
        val automatic = { Kind.of(title.text.toString()).takeIf { it != Kind.EVENT } ?: if (allDay) Kind.STAR else Kind.EVENT }
        pickers = LookPickers(shell, look, automatic, { (color ?: calendar?.color ?: Ui.colors.blue) or 0xFF000000.toInt() }) { look = it }
            .apply { addTo(options, ::toggle) }
        val choices = if (allDay) listOf(0, 1440, 2880, 10_080) else listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10_080)
        fun alertRow(index: Int) = choiceRow(options, if (index == 0) R.string.alert else R.string.second_alert, R.drawable.ic_bell, {
            alerts.getOrNull(index)?.let { EventSheet.alertLabel(context, it, allDay) } ?: context.getString(R.string.none)
        }) {
            val now = alerts.getOrNull(index)
            fun set(minutes: Int?) {
                val had = alerts.isEmpty()
                alerts = alerts.toMutableList().apply {
                    if (index < size) removeAt(index)
                    if (minutes != null) add(minOf(index, size), minutes)
                }.distinct()
                if (had != alerts.isEmpty()) build() // The second alert appears once there is a first.
            }
            listOf(MenuItem(context.getString(R.string.none), checked = now == null) { set(null) }) +
                (choices + listOfNotNull(now)).distinct().sorted().map { MenuItem(EventSheet.alertLabel(context, it, allDay), checked = it == now) { set(it) } }
        }
        alertRow(0)
        if (alerts.isNotEmpty()) alertRow(1)
        choiceRow(options, R.string.show_as, R.drawable.ic_busy, { context.getString(if (busy) R.string.busy else R.string.free) }) {
            listOf(MenuItem(context.getString(R.string.busy), checked = busy) { busy = true }, MenuItem(context.getString(R.string.free), checked = !busy) { busy = false })
        }
        body.addView(options.view, spaced())

        body.addView(context.heading(R.string.details))
        val details = Group(context)
        details.add(withIcon(R.drawable.ic_notes, notes))
        body.addView(details.view, spaced())
    }

    private fun reminderForm() {
        heading { add(notes) }
        body.addView(context.heading(R.string.date_time))
        val times = Group(context)
        dateRows(times, R.string.date, { start }, { true }) {
            start = it
            refresh()
        }
        val timed = Toggle(context).apply { set(hasTime, false) }
        val clock = picker(TimePicker(context, start.toLocalTime()) {
            start = start.toLocalDate().atTime(it)
            refresh()
        })
        val value = pill { labels.clock(start.toLocalTime()) }
        value.setOnClickListener { value.tick(); toggle(clock) }
        value.visibility = if (hasTime) View.VISIBLE else View.GONE
        timed.contentDescription = context.getString(R.string.time)
        timed.onToggle = {
            hasTime = it
            value.visibility = if (it) View.VISIBLE else View.GONE
            if (!it) clock.set(false)
        }
        times.row(context.getString(R.string.time), end = context.line {
            addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = 10.dp })
            addView(timed)
        })
        times.add(clock, divided = false)
        body.addView(times.view, spaced())
        val repeats = Group(context)
        repeatRows(repeats, withEnd = false)
        body.addView(repeats.view, spaced(top = 16))
        if (reminder != null) {
            val delete = Group(context)
            delete.row(context.getString(R.string.delete_reminder), R.drawable.ic_trash, color = Ui.colors.red, tap = { row ->
                Popover(shell, row, listOf(MenuItem(context.getString(R.string.delete_reminder), destructive = true) {
                    write { Reminders(it).delete(reminder.id) }
                })).open()
            })
            body.addView(delete.view, spaced(top = 24))
        }
    }

    // Rows

    private val live = ArrayList<() -> Unit>()

    /** Rewrites every pill after a time has changed. */
    private fun refresh() = live.forEach { it() }

    private var opened: Expander? = null

    /** One picker is open at a time, as on iOS. */
    private fun toggle(picker: Expander) {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(body.windowToken, 0)
        if (opened !== picker) opened?.set(false)
        picker.toggle()
        opened = picker
    }

    private fun picker(view: View) = Expander(context, FrameLayout(context).apply {
        setPadding(8.dp, 4.dp, 8.dp, 8.dp)
        addView(view, FrameLayout.LayoutParams(MATCH, WRAP))
    })

    private fun pill(value: () -> String): TextView = context.text(value(), 16f, Face.MEDIUM).apply {
        background = pressable(Ui.colors.field, 18f)
        setPadding(13.dp, 9.dp, 13.dp, 9.dp)
        live += {
            text = value()
            // An end before the start is struck through until it is put right.
            val wrong = !asReminder && value() in listOf(date(end), labels.clock(end.toLocalTime())) && !valid()
            paintFlags = if (wrong) paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
    }

    private fun date(at: LocalDateTime): String =
        if (at.toLocalDate() == LocalDate.now()) context.getString(R.string.today) else EventSheet.MEDIUM.format(at)

    private fun dateRows(group: Group, label: Int, get: () -> LocalDateTime, dateOnly: () -> Boolean, set: (LocalDateTime) -> Unit) {
        val days = DayPicker(context, get().toLocalDate(), weekStart) { set(it.atTime(get().toLocalTime())) }
        val dayPicker = picker(days)
        val day = pill { date(get()) }
        day.setOnClickListener {
            day.tick()
            days.set(get().toLocalDate())
            toggle(dayPicker)
        }
        val ends = context.line { addView(day) }
        var timePicker: Expander? = null
        if (!dateOnly()) {
            val holder = FrameLayout(context)
            timePicker = picker(holder)
            val time = pill { labels.clock(get().toLocalTime()) }
            time.setOnClickListener {
                time.tick()
                if (!timePicker.open) {
                    holder.removeAllViews()
                    holder.addView(TimePicker(context, get().toLocalTime()) { set(get().toLocalDate().atTime(it)) })
                }
                toggle(timePicker)
            }
            ends.addView(time, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = 8.dp })
        }
        group.row(context.getString(label), end = ends)
        group.add(dayPicker, divided = false)
        timePicker?.let { group.add(it, divided = false) }
    }

    private fun choiceRow(group: Group, label: Int, icon: Int, value: () -> String, items: () -> List<MenuItem>) {
        val shown = context.choice(value())
        group.row(context.getString(label), icon, shown) {
            Popover(shell, shown, items().map { item ->
                MenuItem(item.label, item.icon, item.checked, item.destructive, item.color) {
                    item.pick()
                    shown.text = value()
                }
            }).open()
        }
    }

    private fun repeatRows(group: Group, withEnd: Boolean) {
        val options = Repeat.entries.filter { it != Repeat.CUSTOM || Rrule.repeatOf(customRule) == Repeat.CUSTOM }
        choiceRow(group, R.string.repeat, R.drawable.ic_repeat, { context.getString(repeat.label) }) {
            options.map {
                MenuItem(context.getString(it.label), checked = it == repeat) {
                    val was = repeat
                    repeat = it
                    if (withEnd && (was == Repeat.NEVER) != (it == Repeat.NEVER)) build()
                }
            }
        }
        if (!withEnd || repeat == Repeat.NEVER) return
        val days = DayPicker(context, until ?: start.toLocalDate().plusMonths(1), weekStart) {
            until = it
            refresh()
        }
        val expander = picker(days)
        val value = pill { until?.let(EventSheet.MEDIUM::format) ?: context.getString(R.string.repeat_never) }
        value.setOnClickListener {
            Popover(shell, value, listOf(
                MenuItem(context.getString(R.string.repeat_never), checked = until == null) {
                    until = null
                    expander.set(false)
                    refresh()
                },
                MenuItem(context.getString(R.string.on_date), checked = until != null) {
                    until = until ?: start.toLocalDate().plusMonths(1)
                    days.set(until!!)
                    refresh()
                    if (!expander.open) toggle(expander)
                },
            )).open()
        }
        group.row(context.getString(R.string.end_repeat), end = value)
        group.add(expander, divided = false)
    }

    private fun withIcon(icon: Int, field: View) = context.line {
        addView(context.icon(icon).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 16.dp })
        addView(field, weighted())
    }

    private fun field(hint: Int, value: String, size: Float = 17f, face: Face = Face.REGULAR, capital: Int) = EditText(context).apply {
        setText(value)
        setHint(hint)
        background = null
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.sp(size))
        typeface = Ui.face(face)
        setTextColor(Ui.colors.label)
        setHintTextColor(Ui.colors.tertiary)
        inputType = InputType.TYPE_CLASS_TEXT or capital
        imeOptions = EditorInfo.IME_ACTION_DONE
        minimumHeight = 52.dp
        gravity = Gravity.CENTER_VERTICAL
        setPadding(14.dp, 14.dp, 14.dp, 14.dp)
        typeface = Ui.face(face) // Setting the input type may have replaced it.
    }

    // Changes

    private fun moveStart(to: LocalDateTime) {
        // The end keeps its distance.
        end = end.plusSeconds(ChronoUnit.SECONDS.between(start, to))
        start = to
        refresh()
    }

    private fun valid() = if (allDay) end.toLocalDate() >= start.toLocalDate() else end >= start

    private fun titled() {
        save.alpha = if (title.text.isBlank()) .45f else 1f
        pickers?.refresh()
        guess(title.text.toString())
    }

    /** Offers a day and time found in the title, as a button rather than by changing things unasked. */
    private fun guess(text: String) {
        val guess = if (original != null || reminder != null) null else QuickText.read(text, LocalDate.now())
        suggestion.removeAllViews()
        suggestion.visibility = if (guess == null) View.GONE else View.VISIBLE
        if (guess == null) return
        val day = guess.day ?: start.toLocalDate()
        val time = guess.from?.let { from -> labels.clock(from) + guess.to?.let { " – " + labels.clock(it) }.orEmpty() }
        val words = listOfNotNull(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM").format(day), time).joinToString(", ")
        suggestion.addView(context.line {
            background = pressable(Ui.colors.blue.alpha(.16f), 20f)
            setPadding(12.dp, 10.dp, 16.dp, 10.dp)
            addView(context.icon(R.drawable.ic_sparkle, Ui.colors.blue, 16).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 8.dp })
            addView(context.text(words, 15f, Face.SEMIBOLD, Ui.colors.blue))
            springy()
            setOnClickListener {
                confirm()
                apply(guess, day)
            }
        })
    }

    private fun apply(guess: Guess, day: LocalDate) {
        val from = guess.from
        if (from == null) {
            if (asReminder) hasTime = false else allDay = true
            start = day.atTime(start.toLocalTime())
            end = start
            if (!asReminder) alerts = emptyList()
        } else {
            allDay = false
            hasTime = true
            start = day.atTime(from)
            end = guess.to?.let { if (it > from) day.atTime(it) else day.plusDays(1).atTime(it) } ?: start.plusHours(1)
        }
        title.setText(guess.title)
        title.setSelection(title.length())
        build()
    }

    // Saving

    private fun save() {
        if (saving) return
        if (title.text.isBlank()) {
            title.requestFocus()
            shell.notice(R.string.needs_title)
            return
        }
        if (asReminder) {
            val due = if (hasTime) start.atZone(zone) else start.toLocalDate().atStartOfDay(ZoneOffset.UTC)
            val next = Reminder(
                reminder?.id ?: 0, title.text.toString().trim(), notes.text.toString().trim(),
                due.toInstant().toEpochMilli(), hasTime, repeat, reminder?.done ?: false,
            )
            shell.mayNotify()
            write { Reminders(it).save(next) }
            return
        }
        if (!valid()) {
            shell.notice(R.string.ends_before)
            return
        }
        if (!shell.mayWrite()) return
        val calendar = calendar ?: return
        val typed = guests.text.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (typed.any { !android.util.Patterns.EMAIL_ADDRESS.matcher(it).matches() }) {
            shell.notice(R.string.bad_email)
            return
        }
        fun millis(at: LocalDateTime) = at.atZone(if (allDay) ZoneOffset.UTC else zone).toInstant().toEpochMilli()
        val draft = Draft(
            calendarId = calendar.id, title = title.text.toString().trim(), location = location.text.toString().trim(),
            notes = notes.text.toString().trim(),
            begin = millis(if (allDay) start.toLocalDate().atStartOfDay() else start),
            end = millis(if (allDay) end.toLocalDate().plusDays(1).atStartOfDay() else end),
            allDay = allDay, rule = Rrule.build(repeat, customRule, until, allDay, zone),
            alerts = alerts, guests = typed, busy = busy, color = color,
        )
        if (original == null) {
            prefs.lastCalendar = calendar.id
            write { Looks(it).set(EventEditor(it).insert(draft), look) }
        } else if (!original.recurring) {
            write { Looks(it).set(EventEditor(it).update(original, draft, Scope.FUTURE), look) }
        } else {
            chooseScope(shell, save) { scope -> write { Looks(it).set(EventEditor(it).update(original, draft, scope), look) } }
        }
    }

    private fun write(work: (Context) -> Unit) {
        saving = true
        val app = context.applicationContext
        val day = start.toLocalDate()
        shell.store.fetch({ work(app) }) {
            saving = false
            it.exceptionOrNull()?.let { error -> return@fetch shell.failed(error) }
            save.confirm()
            shell.store.invalidate()
            Widgets.refresh(app) {}
            sheet.dismiss()
            shell.goTo(day)
        }
    }

    companion object {
        private const val DEFAULT_ALERT = 30

        fun weekStartOf(context: Context, prefs: Prefs): DayOfWeek =
            prefs.weekStart ?: java.time.temporal.WeekFields.of(context.resources.configuration.locales[0]).firstDayOfWeek

        /** The calendars that can be written to, in order, with the event colours of each. */
        private fun choices(context: Context): Map<CalendarInfo, List<EventColor>> {
            val repository = CalendarRepository(context)
            return repository.calendars().filter { it.writable }.associateWith(repository::eventColors)
        }

        /** A new event or reminder. Without a [time], it starts at the next full hour. */
        fun create(shell: Shell, day: LocalDate, time: LocalTime? = null, reminder: Boolean = false, preset: (Draft) -> Draft = { it }) {
            val context = shell.context
            val prefs = Prefs(context)
            val zone = ZoneId.systemDefault()
            shell.store.fetch({ choices(context) }) { result ->
                val palettes = result.getOrDefault(emptyMap())
                val calendars = palettes.keys.toList()
                val first = calendars.find { it.id == prefs.lastCalendar } ?: calendars.find { it.primary && it.enabled }
                    ?: calendars.find { it.enabled } ?: calendars.firstOrNull()
                val hour = LocalTime.now().hour + 1
                val start = (time?.let(day::atTime) ?: day.atStartOfDay().plusHours(minOf(hour, 23).toLong())).atZone(zone)
                val draft = preset(Draft(first?.id ?: -1, begin = start.toInstant().toEpochMilli(), end = start.plusHours(1).toInstant().toEpochMilli(), alerts = listOf(DEFAULT_ALERT)))
                EditorSheet(shell, calendars, palettes.mapKeys { it.key.id }, null, null, draft, reminder || first == null).open()
            }
        }

        fun edit(shell: Shell, details: EventDetails) {
            val context = shell.context
            shell.store.fetch({ choices(context) }) {
                val palettes = it.getOrDefault(emptyMap())
                EditorSheet(shell, palettes.keys.toList(), palettes.mapKeys { it.key.id }, details, null, details.draft, false).open()
            }
        }

        fun edit(shell: Shell, reminder: Reminder) =
            EditorSheet(shell, emptyList(), emptyMap(), null, reminder, Draft(-1, begin = reminder.due, end = reminder.due), true).open()

        fun chooseScope(shell: Shell, anchor: View, pick: (Scope) -> Unit) = Popover(
            shell, anchor, shell.context.getString(R.string.repeating_question), listOf(
                MenuItem(shell.context.getString(R.string.save_this)) { pick(Scope.THIS) },
                MenuItem(shell.context.getString(R.string.save_future)) { pick(Scope.FUTURE) },
            ),
        ).open()
    }
}
