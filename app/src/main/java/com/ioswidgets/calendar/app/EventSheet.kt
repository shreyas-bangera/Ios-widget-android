package com.ioswidgets.calendar.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract.Attendees
import android.text.Html
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.ioswidgets.calendar.Cover
import com.ioswidgets.calendar.Draft
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.EventDetails
import com.ioswidgets.calendar.EventEditor
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Guest
import com.ioswidgets.calendar.Kind
import com.ioswidgets.calendar.Looks
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Response
import com.ioswidgets.calendar.Rrule
import com.ioswidgets.calendar.Scope
import com.ioswidgets.calendar.Widgets
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One event: when, where, with whom, and what can be done about it. */
class EventSheet(private val shell: Shell, private val details: EventDetails) {
    private val context = shell.context
    private val zone = ZoneId.systemDefault()
    private val body = context.column()
    private lateinit var sheet: Sheet
    private val looks = Looks(context)
    private var look = looks.of(details.id)
    private var color = details.color or 0xFF000000.toInt()
    private val automatic = Kind.of(Event(details.id, details.draft.title, 0, 0, details.draft.allDay, 0, details.videoUrl))
    private val top = context.column()
    private val cover = CoverView(context, shell.store)
    private var pickers: LookPickers? = null

    fun open() {
        build()
        val edit = if (details.editable) context.capsule(R.string.edit, action = ::edit) else null
        sheet = Sheet(shell, View(context), body, edit)
        sheet.open()
    }

    private fun edit() {
        sheet.dismiss()
        EditorSheet.edit(shell, details)
    }

    /** The picture with the title on it, or the title alone, as chosen. */
    private fun showTop() {
        val draft = details.draft
        val title = draft.title.ifBlank { context.getString(R.string.untitled) }
        val chosen = look.coverFor(automatic)
        top.removeAllViews()
        if (chosen == Cover.None) {
            top.addView(context.line {
                addView(View(context).apply { background = rounded(color, 3f) }, LinearLayout.LayoutParams(5.dp, MATCH).apply { marginEnd = 14.dp })
                addView(context.text(title, 27f, Face.DISPLAY_BOLD).apply { setTextIsSelectable(true) }, weighted())
            }, spaced(top = 6, bottom = 2, start = 4))
        } else {
            cover.show(chosen, look.kind ?: automatic, color, title)
            top.addView(cover, spaced(top = 2))
        }
        pickers?.refresh()
    }

    private fun build() {
        val draft = details.draft
        body.addView(top, spaced())
        showTop()
        body.addView(context.line {
            gravity = Gravity.TOP
            addView(context.icon(R.drawable.ic_calendar).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(16.dp, 1.dp, 14.dp, 0) })
            addView(context.column {
                val (day, time) = whenText(draft)
                addView(context.text(day, 17f, Face.SEMIBOLD))
                addView(context.text(time, 16f, Face.REGULAR, Ui.colors.secondary), spaced(top = 5))
                if (details.recurring) {
                    val repeat = Rrule.repeatOf(draft.rule)
                    val until = Rrule.until(draft.rule, zone)?.let { context.getString(R.string.until_date, MEDIUM.format(it)) }.orEmpty()
                    addView(context.text(context.getString(R.string.repeats, context.getString(repeat.label)) + until, 16f, Face.REGULAR, Ui.colors.secondary), spaced(top = 4))
                }
            }, weighted())
        }, spaced(top = 18, bottom = 18))

        details.videoUrl?.let { url ->
            body.addView(context.wideButton(R.string.join_call, R.drawable.ic_camera, Ui.colors.green, 0xFFFFFFFF.toInt()) {
                shell.launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }, spaced(bottom = 14))
        }

        val group = Group(context)
        if (draft.location.isNotBlank()) {
            val link = Regex("""https?://\S+""").find(draft.location)?.value
            group.row(draft.location, R.drawable.ic_location, tap = {
                shell.launch(Intent(Intent.ACTION_VIEW, Uri.parse(link ?: ("geo:0,0?q=" + Uri.encode(draft.location)))))
            })
        }
        group.row(context.getString(R.string.calendar), R.drawable.ic_calendar, context.line {
            addView(View(context).apply { background = rounded(details.calendar.color or 0xFF000000.toInt(), 6f) }, LinearLayout.LayoutParams(12.dp, 12.dp).apply { marginEnd = 9.dp })
            addView(context.text(details.calendar.name, 17f, Face.REGULAR, Ui.colors.secondary).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, weighted(WRAP))
            if (details.editable) addView(arrow())
        }, tap = if (details.editable) { _ -> edit() } else null)
        if (details.colors.isNotEmpty()) colorRow(group)
        pickers = LookPickers(shell, look, { automatic }, { color }) {
            look = it
            looks.set(details.id, it)
            showTop()
            shell.store.invalidate() // The lists show the icon too.
        }.apply { addTo(group) }
        if (draft.alerts.isNotEmpty()) {
            group.row(context.getString(R.string.alert), R.drawable.ic_bell, context.text(draft.alerts.joinToString("\n") { alertLabel(context, it, draft.allDay) }, 16f, Face.REGULAR, Ui.colors.secondary).apply { gravity = Gravity.END })
        }
        busyRow(group)
        body.addView(group.view, spaced())

        if (details.guests.isNotEmpty()) {
            body.addView(context.heading(R.string.invitees))
            val people = Group(context)
            details.guests.take(MOST_GUESTS).forEach { people.add(guest(it), 60) }
            val rest = details.guests.size - MOST_GUESTS
            if (rest > 0) people.row(context.getString(R.string.more_events, rest), color = Ui.colors.secondary)
            body.addView(people.view, spaced())
        }

        if (draft.notes.isNotBlank()) {
            body.addView(context.heading(R.string.notes))
            val notes = Group(context)
            notes.add(context.text("", 16f).apply {
                // Google stores rich notes as HTML and plain ones as text.
                text = if (Regex("<(br|p|a|b|i|ul|div|span)\\b", RegexOption.IGNORE_CASE).containsMatchIn(draft.notes)) {
                    Html.fromHtml(draft.notes, Html.FROM_HTML_MODE_COMPACT).trim()
                } else {
                    draft.notes.trim()
                }
                setPadding(16.dp, 14.dp, 16.dp, 14.dp)
                setLineSpacing(0f, 1.15f)
                setLinkTextColor(Ui.colors.blue)
                if (urls.isEmpty()) Linkify.addLinks(this, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES)
                movementMethod = LinkMovementMethod.getInstance()
            })
            body.addView(notes.view, spaced())
        }

        if (details.invited) {
            body.addView(context.heading(R.string.your_answer))
            body.addView(answers(context, details.response, fresh = details.response == Response.PENDING) { status ->
                respond(shell, details, status) { sheet.dismiss() }
            }, LinearLayout.LayoutParams(MATCH, 46.dp))
        }

        if (details.editable) {
            val delete = Group(context)
            delete.row(context.getString(R.string.delete_event), R.drawable.ic_trash, color = Ui.colors.red, tap = { row -> confirmDelete(row) })
            body.addView(delete.view, spaced(top = 24))
        }
    }

    private fun colorRow(group: Group) {
        var saved = details.draft.color
        lateinit var picker: ColorPicker
        fun paint(picked: Int?) {
            color = (picked ?: details.calendar.color) or 0xFF000000.toInt()
            showTop()
        }
        fun save(color: Int?, scope: Scope) {
            val context = context.applicationContext
            shell.store.fetch({ EventEditor(context).setColor(details, color, scope) }) {
                it.exceptionOrNull()?.let { error ->
                    picker.set(saved)
                    paint(saved)
                    return@fetch shell.failed(error)
                }
                saved = color
                shell.store.invalidate()
                Widgets.refresh(context) {}
                // This occurrence is now an event of its own, so what is shown here no longer describes it.
                if (details.recurring && scope == Scope.THIS) sheet.dismiss()
            }
        }
        picker = ColorPicker(context, details.calendar.color, details.colors, saved) { color ->
            if (details.recurring) {
                picker.set(saved) // Until it is clear which events are meant.
                Popover(shell, picker.grid, context.getString(R.string.color_question), listOf(
                    MenuItem(context.getString(R.string.color_this)) { picker.set(color); paint(color); save(color, Scope.THIS) },
                    MenuItem(context.getString(R.string.color_all)) { picker.set(color); paint(color); save(color, Scope.FUTURE) },
                )).open()
            } else {
                paint(color)
                save(color, Scope.FUTURE)
            }
        }
        picker.addTo(group)
    }

    private fun arrow() = context.icon(R.drawable.ic_forward, Ui.colors.tertiary, 18).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 6.dp }

    private fun busyRow(group: Group) {
        val shown = context.text(context.getString(if (details.draft.busy) R.string.busy else R.string.free), 17f, Face.REGULAR, Ui.colors.secondary)
        if (!details.editable) {
            group.row(context.getString(R.string.show_as), R.drawable.ic_busy, shown)
            return
        }
        var saved = details.draft.busy
        fun save(busy: Boolean, scope: Scope) {
            val context = context.applicationContext
            shell.store.fetch({ EventEditor(context).update(details, details.draft.copy(busy = busy), scope) }) {
                it.exceptionOrNull()?.let { error -> return@fetch shell.failed(error) }
                saved = busy
                shown.setText(if (busy) R.string.busy else R.string.free)
                shell.store.invalidate()
                if (details.recurring) sheet.dismiss() // What is shown here may now be an event of its own.
            }
        }
        group.row(context.getString(R.string.show_as), R.drawable.ic_busy, context.line {
            addView(shown)
            addView(arrow())
        }) { row ->
            Popover(shell, shown, listOf(true, false).map { busy ->
                MenuItem(context.getString(if (busy) R.string.busy else R.string.free), checked = busy == saved) {
                    if (busy != saved) if (details.recurring) EditorSheet.chooseScope(shell, row) { save(busy, it) } else save(busy, Scope.FUTURE)
                }
            }).open()
        }
    }

    /** The day, and the time on it. */
    private fun whenText(draft: Draft): Pair<String, String> {
        val event = Event(details.id, draft.title, draft.begin, draft.end, draft.allDay, 0)
        val first = event.firstDay(zone)
        val last = event.lastDay(zone)
        val labels = com.ioswidgets.calendar.Labels(context, zone)
        return when {
            draft.allDay && first == last -> FULL.format(first) to context.getString(R.string.all_day)
            draft.allDay -> "${MEDIUM.format(first)} – ${MEDIUM.format(last)}" to context.getString(R.string.all_day)
            first == last -> FULL.format(first) to labels.timeRange(event, first)
            else -> "${MEDIUM.format(first)} – ${MEDIUM.format(last)}" to "${labels.tight(draft.begin)} – ${labels.tight(draft.end)}"
        }
    }

    private fun guest(guest: Guest) = context.line {
        setPadding(14.dp, 9.dp, 14.dp, 9.dp)
        val name = guest.name.ifBlank { guest.email }
        val hue = Math.floorMod(guest.email.lowercase().hashCode(), 360).toFloat()
        addView(context.text(name.take(1).uppercase(), 15f, Face.SEMIBOLD, 0xFFFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(android.graphics.Color.HSVToColor(floatArrayOf(hue, .45f, .72f)), 16f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(32.dp, 32.dp).apply { marginEnd = 14.dp })
        addView(context.column {
            addView(context.text(name, 16f, Face.MEDIUM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (guest.organizer) addView(context.text(context.getString(R.string.organizer), 13f, Face.REGULAR, Ui.colors.secondary), spaced(top = 2))
        }, weighted(end = 8))
        val (label, color) = when (guest.status) {
            Attendees.ATTENDEE_STATUS_ACCEPTED -> R.string.accepted to Ui.colors.green
            Attendees.ATTENDEE_STATUS_DECLINED -> R.string.declined to Ui.colors.red
            Attendees.ATTENDEE_STATUS_TENTATIVE -> R.string.maybe to ORANGE
            else -> R.string.invited to Ui.colors.secondary
        }
        addView(context.text(context.getString(label), 14f, Face.MEDIUM, color))
    }

    private fun confirmDelete(anchor: View) {
        val delete = { scope: Scope ->
            val context = context.applicationContext
            shell.store.fetch({ EventEditor(context).delete(details, scope) }) {
                it.exceptionOrNull()?.let(shell::failed)
                shell.store.invalidate()
                Widgets.refresh(context) {}
            }
            sheet.dismiss()
        }
        val items = if (details.recurring) listOf(
            MenuItem(context.getString(R.string.delete_this), destructive = true) { delete(Scope.THIS) },
            MenuItem(context.getString(R.string.delete_future), destructive = true) { delete(Scope.FUTURE) },
        ) else listOf(MenuItem(context.getString(R.string.delete_event), destructive = true) { delete(Scope.FUTURE) })
        val message = if (details.recurring) R.string.repeating_question else R.string.delete_question
        Popover(shell, anchor, context.getString(message), items).open()
    }

    companion object {
        private const val MOST_GUESTS = 12
        private const val ORANGE = 0xFFFF9500.toInt()
        val FULL: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
        val MEDIUM: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy")

        fun alertLabel(context: Context, minutes: Int, allDay: Boolean): String {
            val resources = context.resources
            return when {
                allDay && minutes == 0 -> context.getString(R.string.on_the_day)
                minutes == 0 -> context.getString(R.string.at_time)
                minutes % 10_080 == 0 -> resources.getQuantityString(R.plurals.weeks_before, minutes / 10_080, minutes / 10_080)
                minutes % 1440 == 0 -> resources.getQuantityString(R.plurals.days_before, minutes / 1440, minutes / 1440)
                minutes % 60 == 0 -> resources.getQuantityString(R.plurals.hours_before, minutes / 60, minutes / 60)
                else -> resources.getQuantityString(R.plurals.minutes_before, minutes, minutes)
            }
        }

        /** Accept, Maybe and Decline. The current answer is filled in unless none has been given. */
        fun answers(context: Context, current: Response, fresh: Boolean, pick: (Int) -> Unit): LinearLayout = context.line {
            val choices = listOf(
                Triple(R.string.accept, Attendees.ATTENDEE_STATUS_ACCEPTED, Ui.colors.green),
                Triple(R.string.maybe, Attendees.ATTENDEE_STATUS_TENTATIVE, ORANGE),
                Triple(R.string.decline, Attendees.ATTENDEE_STATUS_DECLINED, Ui.colors.red),
            )
            for ((label, status, color) in choices) {
                val chosen = !fresh && (current == Response.ACCEPTED && status == Attendees.ATTENDEE_STATUS_ACCEPTED ||
                    current == Response.TENTATIVE && status == Attendees.ATTENDEE_STATUS_TENTATIVE)
                addView(context.text(context.getString(label), 15f, Face.SEMIBOLD, if (chosen) 0xFFFFFFFF.toInt() else color).apply {
                    gravity = Gravity.CENTER
                    background = pressable(if (chosen) color else color.alpha(if (Ui.colors.dark) .2f else .14f), 22f)
                    isSelected = chosen
                    springy()
                    setOnClickListener {
                        confirm()
                        pick(status)
                    }
                }, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (childCount > 0) marginStart = 8.dp })
            }
        }

        fun respond(shell: Shell, details: EventDetails, status: Int, done: () -> Unit) {
            val context = shell.context.applicationContext
            shell.store.fetch({ EventEditor(context).respond(details, status) }) {
                if (it.isFailure) {
                    shell.notice(R.string.could_not_save)
                    return@fetch
                }
                shell.store.invalidate()
                Widgets.refresh(context) {}
                done()
            }
        }
    }
}

/** A text button in a glass capsule, sized to its label. */
fun Context.capsule(label: Int, color: Int = Ui.colors.label, action: () -> Unit): View = GlassView(this, null, 22f).apply {
    addView(text(context.getString(label), 16f, Face.SEMIBOLD, color).apply {
        gravity = Gravity.CENTER
        setPadding(18.dp, 0, 18.dp, 0)
    }, android.widget.FrameLayout.LayoutParams(WRAP, MATCH))
    layoutParams = android.widget.FrameLayout.LayoutParams(WRAP, 44.dp)
    springy()
    onTap(action)
}

fun Context.wideButton(label: Int, icon: Int, fill: Int, color: Int, action: () -> Unit): View = line {
    gravity = Gravity.CENTER
    minimumHeight = 50.dp
    background = pressable(fill, 25f)
    if (icon != 0) addView(icon(icon, color).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 10.dp })
    addView(text(context.getString(label), 17f, Face.SEMIBOLD, color))
    springy()
    onTap(action)
}
