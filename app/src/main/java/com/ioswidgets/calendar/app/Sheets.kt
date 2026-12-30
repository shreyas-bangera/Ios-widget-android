package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Canvas
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import com.ioswidgets.calendar.Accent
import com.ioswidgets.calendar.CalendarInfo
import com.ioswidgets.calendar.CalendarRepository
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.EventColor
import com.ioswidgets.calendar.EventEditor
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Labels
import com.ioswidgets.calendar.Prefs
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Response
import com.ioswidgets.calendar.Theme
import com.ioswidgets.calendar.WidgetSettingsActivity
import com.ioswidgets.calendar.Widgets
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun Shell.title(id: Int) = context.text(context.getString(id), 17f, Face.SEMIBOLD).apply { gravity = Gravity.CENTER }

/** Which calendars to show, and the few settings the app has. */
class CalendarsSheet(private val shell: Shell) {
    private val context = shell.context
    private val prefs = Prefs(context)
    private val repository = CalendarRepository(context, prefs)
    private val list = context.column()
    private val body = context.column()

    fun open() {
        body.addView(list)
        settings()
        Sheet(shell, shell.title(R.string.calendars), body).open()
        shell.store.fetch({ repository.calendars() }) { fill(it.getOrDefault(emptyList())) }
    }

    private fun fill(calendars: List<CalendarInfo>) {
        list.removeAllViews()
        if (calendars.isEmpty()) {
            val allowed = repository.hasPermission()
            list.addView(context.text(context.getString(if (allowed) R.string.connect_account_body else R.string.connect_permission_body), 16f, Face.REGULAR, Ui.colors.secondary)
                .apply { setLineSpacing(0f, 1.15f) }, spaced(top = 10, bottom = 16, start = 6, end = 6))
            list.addView(context.wideButton(if (allowed) R.string.add_account else R.string.allow_access, 0, Ui.colors.tint, Ui.colors.onTint) {
                if (allowed) shell.launch(addAccount()) else shell.requestAccess()
            }, spaced())
            return
        }
        for ((account, own) in calendars.groupBy { it.account }) list.addView(account(account, own))
        val anyHidden = calendars.any { !it.enabled }
        list.addView(context.text(context.getString(if (anyHidden) R.string.show_all else R.string.hide_all), 17f, Face.MEDIUM, Ui.colors.tint).apply {
            gravity = Gravity.CENTER
            setPadding(0, 18.dp, 0, 6.dp)
            onTap {
                calendars.forEach { prefs.setCalendarEnabled(it.id, anyHidden) }
                changed()
                fill(calendars.map { it.copy(enabled = anyHidden) })
            }
        }, spaced())
    }

    private fun account(name: String, calendars: List<CalendarInfo>) = context.column {
        val group = Group(context)
        for (calendar in calendars) group.add(row(calendar), 54)
        val fold = Expander(context, group.view).apply { set(true, animate = false) }
        val arrow = context.icon(R.drawable.ic_forward, Ui.colors.secondary, 18).apply { rotation = 90f }
        addView(context.line {
            setPadding(6.dp, 22.dp, 8.dp, 10.dp)
            addView(context.text(name, 17f, Face.SEMIBOLD).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, weighted(end = 10))
            addView(arrow)
            onTap {
                fold.toggle()
                arrow.animate().rotation(if (fold.open) 90f else 0f).setDuration(260).start()
            }
        })
        addView(fold, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun row(calendar: CalendarInfo) = context.line {
        minimumHeight = 54.dp
        setPadding(16.dp, 8.dp, 16.dp, 8.dp)
        val mark = CheckDot(context, calendar.color or 0xFF000000.toInt()).apply { set(calendar.enabled, false) }
        addView(mark, LinearLayout.LayoutParams(24.dp, 24.dp).apply { marginEnd = 14.dp })
        addView(context.column {
            addView(context.text(calendar.name, 17f, Face.MEDIUM))
            if (!calendar.synced) addView(context.text(context.getString(R.string.not_synced), 13f, Face.REGULAR, Ui.colors.secondary), spaced(top = 2))
        }, weighted())
        background = pressable(0, 0f)
        contentDescription = calendar.name
        isSelected = calendar.enabled
        onTap {
            isSelected = !isSelected
            mark.set(isSelected, true)
            prefs.setCalendarEnabled(calendar.id, isSelected)
            changed()
        }
    }

    private fun changed() {
        shell.store.invalidate()
        Widgets.refresh(context.applicationContext) {}
    }

    private fun settings() {
        body.addView(context.heading(R.string.settings))
        val group = Group(context)
        val themes = mapOf(Theme.SYSTEM to R.string.theme_system, Theme.LIGHT to R.string.theme_light, Theme.DARK to R.string.theme_dark)
        choice(group, R.string.appearance, R.drawable.ic_sparkle, { context.getString(themes.getValue(prefs.defaultTheme)) }) {
            themes.map { (theme, name) ->
                MenuItem(context.getString(name), checked = prefs.defaultTheme == theme) {
                    prefs.defaultTheme = theme
                    Widgets.refresh(context.applicationContext) {}
                    shell.restyled()
                }
            }
        }
        val accents = Accent.entries.map { EventColor(null, if (Ui.colors.dark) it.tone.dark else it.tone.light, context.getString(it.label)) }
        ColorPicker(context, null, accents, Ui.colors.tint, R.string.accent_color) { picked ->
            prefs.accent = Accent.entries[accents.indexOfFirst { it.color == picked }]
            Widgets.refresh(context.applicationContext) {}
            shell.restyled()
        }.addTo(group)
        val starts = mapOf(null to R.string.week_auto, DayOfWeek.SUNDAY to R.string.sunday, DayOfWeek.MONDAY to R.string.monday, DayOfWeek.SATURDAY to R.string.saturday)
        choice(group, R.string.week_starts, R.drawable.ic_calendar, { context.getString(starts[prefs.weekStart] ?: R.string.week_auto) }) {
            starts.map { (day, name) ->
                MenuItem(context.getString(name), checked = prefs.weekStart == day) {
                    prefs.weekStart = day
                    Widgets.refresh(context.applicationContext) {}
                    shell.restyled()
                }
            }
        }
        val alerts = Toggle(context).apply {
            contentDescription = context.getString(R.string.event_alerts)
            set(prefs.eventAlerts, false)
            onToggle = {
                prefs.eventAlerts = it
                if (it) shell.mayNotify()
            }
        }
        group.row(context.getString(R.string.event_alerts), R.drawable.ic_bell, alerts) { alerts.performClick() }
        group.row(context.getString(R.string.widgets), R.drawable.ic_widgets, context.icon(R.drawable.ic_forward, Ui.colors.tertiary, 18)) {
            shell.launch(Intent(context, WidgetSettingsActivity::class.java))
        }
        body.addView(group.view, spaced())
        body.addView(context.text(context.getString(R.string.event_alerts_note), 13f, Face.REGULAR, Ui.colors.secondary).apply { setLineSpacing(0f, 1.15f) }, spaced(top = 10, start = 16, end = 16))
    }

    private fun choice(group: Group, label: Int, icon: Int, value: () -> String, items: () -> List<MenuItem>) {
        val shown = context.choice(value())
        group.row(context.getString(label), icon, shown) { Popover(shell, shown, items()).open() }
    }

    companion object {
        fun addAccount(): Intent = Intent(Settings.ACTION_ADD_ACCOUNT)
            .putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf(CalendarRepository.GOOGLE_ACCOUNT))
    }
}

/** A round tick box in a calendar's colour. */
@SuppressLint("ViewConstructor")
class CheckDot(context: android.content.Context, private val color: Int) : View(context) {
    private val fill = Ui.fill(color)
    private val ring = Ui.stroke(Ui.colors.tertiary, 1.6f)
    private val tick = Ui.stroke(0xFFFFFFFF.toInt(), 2.2f).apply { strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND }
    private val mark = android.graphics.Path()
    private val grow = Spring(epsilon = .002f, response = .3f, damping = .62f) { invalidate() }

    fun set(on: Boolean, animate: Boolean) = (if (on) 1f else 0f).let { if (animate) grow.animateTo(it) else grow.snapTo(it) }

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        canvas.drawCircle(c, c, c - 1f.dp, ring)
        val g = grow.value.coerceAtLeast(0f)
        if (g <= 0f) return
        canvas.drawCircle(c, c, c * minOf(g, 1.12f), fill)
        canvas.save()
        canvas.scale(g, g, c, c)
        mark.rewind()
        mark.moveTo(c * .6f, c * 1.04f)
        mark.lineTo(c * .9f, c * 1.36f)
        mark.lineTo(c * 1.42f, c * .68f)
        canvas.drawPath(mark, tick)
        canvas.restore()
    }
}

/** Invitations waiting for an answer. */
class InboxSheet(private val shell: Shell, private val invitations: List<Event>) {
    private val context = shell.context
    private val body = context.column()
    private var left = invitations.size

    fun open() {
        if (invitations.isEmpty()) empty() else invitations.forEach { body.addView(card(it), spaced(bottom = 14)) }
        Sheet(shell, shell.title(R.string.inbox), body).open()
    }

    private fun empty() {
        body.addView(context.icon(R.drawable.ic_inbox, Ui.colors.tertiary, 44).apply { layoutParams = LinearLayout.LayoutParams(MATCH, 44.dp).apply { topMargin = 120.dp } })
        body.addView(context.text(context.getString(R.string.no_invitations), 17f, Face.REGULAR, Ui.colors.secondary).apply { gravity = Gravity.CENTER }, spaced(top = 14))
    }

    private fun card(event: Event): View {
        val zone = ZoneId.systemDefault()
        val day = event.firstDay(zone)
        val holder = context.column()
        val group = Group(context)
        group.add(context.line {
            setPadding(16.dp, 14.dp, 14.dp, 12.dp)
            background = pressable(0, 0f)
            addView(View(context).apply { background = rounded(event.color or 0xFF000000.toInt(), 2f) }, LinearLayout.LayoutParams(4.dp, 40.dp).apply { marginEnd = 12.dp })
            addView(context.column {
                addView(context.text(event.title, 17f, Face.SEMIBOLD).apply { maxLines = 2 })
                val time = Labels(context, zone).timeRange(event, day)
                addView(context.text("${DateTimeFormatter.ofPattern("EEE d MMM").format(day)}, $time", 14f, Face.REGULAR, Ui.colors.secondary), spaced(top = 4))
            }, weighted(end = 8))
            if (event.recurring) addView(context.icon(R.drawable.ic_repeat, Ui.colors.tertiary, 18))
            onTap { shell.open(event) }
        })
        val answers = EventSheet.answers(context, Response.PENDING, true) { status ->
            shell.store.fetch({ EventEditor(context).load(event.id, event.begin, event.end) }) { result ->
                val details = result.getOrNull() ?: return@fetch shell.notice(R.string.could_not_save)
                if (shell.mayWrite()) EventSheet.respond(shell, details, status) {
                    holder.animate().alpha(0f).translationX(holder.width * .4f).setDuration(220).withEndAction {
                        body.removeView(holder)
                        if (--left == 0) empty()
                    }.start()
                }
            }
        }
        group.add(answers.apply { setPadding(12.dp, 0, 12.dp, 12.dp) }, divided = false)
        answers.layoutParams.height = 52.dp
        holder.addView(group.view)
        return holder
    }
}

/** Finds events by title, place or notes, from two years back to two years ahead. */
@SuppressLint("ViewConstructor")
class SearchScreen(shell: Shell) : Overlay(shell) {
    private val repository = CalendarRepository(context)
    private val results = EventList(context)
    private val field = EditText(context)
    private val top = context.line()
    private var asked = 0
    private var closing = false
    private val show = Spring(epsilon = .002f, response = .3f) {
        alpha = it.coerceIn(0f, 1f)
        top.translationY = (1 - it) * -24f.dp
        results.translationY = (1 - it) * 30f.dp
    }
    private val search = Runnable(::run)

    init {
        setBackgroundColor(Ui.colors.background)
        isClickable = true
        alpha = 0f
        addView(results, LayoutParams(MATCH, MATCH))
        val box = GlassView(context, null, 24f)
        box.addView(context.line {
            setPadding(14.dp, 0, 8.dp, 0)
            addView(context.icon(R.drawable.ic_search, Ui.colors.secondary, 18))
            addView(field, weighted(start = 8))
        }, LayoutParams(MATCH, MATCH))
        top.addView(box, LinearLayout.LayoutParams(0, 48.dp, 1f).apply { marginEnd = 10.dp })
        top.addView(context.roundButton(null, R.drawable.ic_close, R.string.close, ::back), LinearLayout.LayoutParams(48.dp, 48.dp))
        addView(top, LayoutParams(MATCH, 48.dp))
        field.apply {
            background = null
            setHint(R.string.search)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.sp(17f))
            setTextColor(Ui.colors.label)
            setHintTextColor(Ui.colors.secondary)
            isSingleLine = true
            typeface = Ui.face(Face.REGULAR)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setPadding(0, 0, 0, 0)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(text: Editable) {
                    removeCallbacks(search)
                    postDelayed(search, 140)
                }
                override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
            })
            setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
        }
        results.onEvent = {
            hideKeyboard()
            shell.open(it)
        }
        insetsChanged()
    }

    override fun insetsChanged() {
        (top.layoutParams as LayoutParams).setMargins(16.dp, shell.insetTop + 6.dp, 16.dp, 0)
        results.setPadding(0, shell.insetTop + 66.dp, 0, maxOf(shell.insetBottom, shell.keyboard) + 16.dp)
        requestLayout()
    }

    fun open() {
        shell.show(this)
        show.animateTo(1f)
        field.requestFocus()
        field.post { context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    fun run() {
        val query = field.text.toString().trim()
        val turn = ++asked
        if (query.isEmpty()) {
            results.submit(emptyList())
            return
        }
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        shell.store.fetch({ repository.search(query, today.minusYears(2), today.plusYears(2), zone) }) { result ->
            if (turn != asked) return@fetch
            val days = result.getOrDefault(emptyList()).groupBy { it.firstDay(zone) }.toSortedMap()
            val items = days.flatMap { (day, events) -> listOf(Item.Day(day)) + events.map { Item.Entry(it, day) } }
            results.submit(items.ifEmpty { listOf(Item.Note(context.getString(R.string.no_results))) })
            // Start at what is coming up; the past is above.
            val next = items.indexOfFirst { it is Item.Day && it.date >= today }
            results.setSelection(if (next >= 0) next else maxOf(0, items.size - 1))
        }
    }

    private fun hideKeyboard() = context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)

    override fun back() {
        if (closing) return
        closing = true
        hideKeyboard()
        show.animateTo(0f) { shell.gone(this) }
    }
}

/** The first thing a new user sees: what the app does and the one permission it needs. */
@SuppressLint("ViewConstructor")
class Welcome(shell: Shell, private val allow: () -> Unit, private val skip: () -> Unit) : Overlay(shell) {
    private val page = context.column { gravity = Gravity.CENTER_HORIZONTAL }
    private var closing = false
    private val show = Spring(epsilon = .002f, response = .45f) {
        alpha = it.coerceIn(0f, 1f)
        page.translationY = (1 - it) * 60f.dp
    }

    init {
        setBackgroundColor(Ui.colors.background)
        isClickable = true
        page.addView(android.widget.ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(84.dp, 84.dp))
        page.addView(context.text(context.getString(R.string.welcome), 32f, Face.DISPLAY_BOLD).apply { gravity = Gravity.CENTER }, spaced(top = 22, bottom = 34))
        for ((icon, title, text) in listOf(
            Triple(R.drawable.ic_calendar, R.string.welcome_one, R.string.welcome_one_body),
            Triple(R.drawable.ic_add, R.string.welcome_two, R.string.welcome_two_body),
            Triple(R.drawable.ic_widgets, R.string.welcome_three, R.string.welcome_three_body),
        )) {
            page.addView(context.line {
                addView(context.icon(icon, Ui.colors.tint, 30))
                addView(context.column {
                    addView(context.text(context.getString(title), 16f, Face.SEMIBOLD))
                    addView(context.text(context.getString(text), 15f, Face.REGULAR, Ui.colors.secondary).apply { setLineSpacing(0f, 1.12f) }, spaced(top = 3))
                }, weighted(start = 18))
            }, spaced(bottom = 24, start = 6, end = 6))
        }
        page.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
        page.addView(context.wideButton(R.string.allow_access, 0, Ui.colors.tint, Ui.colors.onTint) { allow() }, spaced())
        page.addView(context.text(context.getString(R.string.not_now), 17f, Face.SEMIBOLD, Ui.colors.tint).apply {
            gravity = Gravity.CENTER
            setPadding(0, 16.dp, 0, 14.dp)
            onTap(skip)
        }, spaced())
        val scroll = android.widget.ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(page, LayoutParams(MATCH, MATCH))
        }
        addView(scroll, LayoutParams(MATCH, MATCH))
        insetsChanged()
    }

    override fun insetsChanged() = page.setPadding(28.dp, shell.insetTop + 56.dp, 28.dp, shell.insetBottom + 10.dp)

    fun open(animate: Boolean) = apply {
        shell.show(this)
        if (animate) show.animateTo(1f) else show.snapTo(1f)
    }

    fun close() {
        if (closing) return
        closing = true
        show.animateTo(0f) { shell.gone(this) }
    }

    override fun back() = skip()
}
