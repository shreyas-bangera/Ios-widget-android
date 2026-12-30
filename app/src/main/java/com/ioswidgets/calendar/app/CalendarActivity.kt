package com.ioswidgets.calendar.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.ioswidgets.calendar.Alerts
import com.ioswidgets.calendar.CalendarRepository
import com.ioswidgets.calendar.Draft
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.EventEditor
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.NotSyncedYet
import com.ioswidgets.calendar.Prefs
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Reminders
import com.ioswidgets.calendar.Scope
import com.ioswidgets.calendar.Widgets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle

/** The calendar: years, months and days in one window, with sheets and menus over them. */
class CalendarActivity : Activity(), Shell {
    enum class Level { YEAR, MONTH, DAY }

    override val context: Context get() = this
    override lateinit var store: EventStore
    override lateinit var backdrop: Backdrop
    override var insetTop = 0
    override var insetBottom = 0
    override var keyboard = 0
    override val covered get() = overlays.any { it is Sheet }

    private lateinit var prefs: Prefs
    private lateinit var repository: CalendarRepository
    private lateinit var root: FrameLayout
    private lateinit var scene: FrameLayout
    private val corners = Corners()
    private var receded = false

    lateinit var year: YearView
        private set
    lateinit var month: MonthView
        private set
    lateinit var day: DayScreen
        private set
    private lateinit var agenda: EventList

    private lateinit var back: BackPill
    private lateinit var actions: Capsule
    private lateinit var modeButton: View
    private lateinit var todayPill: View
    private lateinit var tray: GlassView
    private lateinit var plus: View
    private lateinit var badge: TextView
    private val overlays = ArrayList<Overlay>()
    private var welcome: Welcome? = null
    private var invitations: List<Event> = emptyList()

    var level = Level.MONTH
        private set
    private var zoomMonth = 0

    /** 0 is the year, 1 the month. */
    private val zoom = Spring(1f, epsilon = .0008f, response = .46f, damping = .96f) { place() }

    /** 0 is the month, 1 the day. */
    private val split = Spring(0f, epsilon = .0008f, response = .44f, damping = .96f) { place() }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Ui.themed(base))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.init(this)
        prefs = Prefs(this)
        repository = CalendarRepository(this, prefs)
        store = EventStore(this)
        buildScreens()
        buildBars()
        setContentView(root)
        edgeToEdge()
        store.listen(::changed)
        store.onStale = ::stale

        val start = state?.getLong(DAY)?.let(LocalDate::ofEpochDay) ?: LocalDate.now()
        month.select(start)
        month.show(monthIndex(start))
        go(state?.getString(LEVEL)?.let(Level::valueOf) ?: Level.MONTH, animate = false, at = start)
        when {
            state != null -> Unit
            !repository.hasPermission() && (!prefs.welcomed || intent.hasExtra(SET_UP)) -> welcome(animate = false)
            else -> handle(intent, animate = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent, animate = true)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(LEVEL, level.name)
        out.putLong(DAY, current().toEpochDay())
    }

    override fun onStart() {
        super.onStart()
        store.start()
        refreshToday()
    }

    override fun onStop() {
        store.stop()
        root.removeCallbacks(midnight)
        super.onStop()
    }

    override fun onDestroy() {
        store.close()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) store.trim()
    }

    // Building

    private fun buildScreens() {
        val weekStart = EditorSheet.weekStartOf(this, prefs)
        root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        scene = FrameLayout(this).apply { outlineProvider = corners }
        backdrop = Backdrop(this).apply { busy = { split.value in .15f..<.85f || zoom.value in .15f..<.85f } }
        year = YearView(this, weekStart)
        month = MonthView(this, store, weekStart).apply { setStyle(MonthStyle.entries[prefs.monthStyle.coerceIn(0, 3)], false) }
        day = DayScreen(this, store, prefs, weekStart)
        agenda = EventList(this).apply { setBackgroundColor(Ui.colors.background) }

        val fill = FrameLayout.LayoutParams(MATCH, MATCH)
        backdrop.addView(month, fill)
        backdrop.addView(agenda, FrameLayout.LayoutParams(MATCH, MATCH))
        backdrop.addView(year, fill)
        backdrop.addView(day, fill)
        scene.addView(backdrop, fill)
        root.addView(scene, fill)

        year.onMonth = { index ->
            month.show(index)
            go(Level.MONTH)
        }
        month.onDay = ::picked
        month.onHoldDay = { EditorSheet.create(this, it) }
        month.onStyle = ::setMonthStyle
        month.onMonth = { index ->
            if (level == Level.MONTH) back.label(yearLabel(), true)
            if (month.style == MonthStyle.LIST && monthIndex(month.selected) != index) {
                val now = LocalDate.now()
                month.select(if (monthIndex(now) == index) now else monthStart(index))
                fillAgenda()
            }
        }
        month.onListMoved = { agenda.translationY = month.listTop - month.shortestGrid }
        for (list in listOf(agenda, day.feed)) {
            list.onEvent = ::open
            list.onTick = ::tickOff
        }
        agenda.onOpenDay = { go(Level.DAY, at = it) }
        day.timeline.onEvent = ::open
        day.timeline.onCreate = { date, minute -> EditorSheet.create(this, date, LocalTime.of(minute / 60, minute % 60)) }
        day.timeline.onMoved = ::move
        day.onDay = {
            if (level == Level.DAY) back.label(monthLabel(it), true)
        }
    }

    private fun buildBars() {
        back = BackPill(this, backdrop).apply { onTap(::up) }
        scene.addView(back, FrameLayout.LayoutParams(WRAP, 44.dp, Gravity.START or Gravity.TOP))

        actions = Capsule(this, backdrop)
        actions.add(R.drawable.ic_search, R.string.search) { SearchScreen(this).open() }
        modeButton = actions.add(R.drawable.ic_month_details, R.string.view_as, folds = true) { viewMenu() }
        scene.addView(actions, FrameLayout.LayoutParams(WRAP, 44.dp, Gravity.END or Gravity.TOP))

        todayPill = GlassView(this, backdrop, 24f).apply {
            addView(context.text(getString(R.string.today), 17f, Face.SEMIBOLD).apply {
                gravity = Gravity.CENTER
                setPadding(20.dp, 0, 20.dp, 0)
            }, FrameLayout.LayoutParams(WRAP, MATCH))
            springy()
            onTap(::today)
        }
        scene.addView(todayPill, FrameLayout.LayoutParams(WRAP, 48.dp, Gravity.START or Gravity.BOTTOM))

        val bottom = Capsule(this, backdrop)
        bottom.add(R.drawable.ic_calendar, R.string.calendars) { CalendarsSheet(this).open() }
        val inbox = bottom.add(R.drawable.ic_inbox, R.string.inbox) { InboxSheet(this, invitations).open() } as FrameLayout
        badge = text("", 11f, Face.SEMIBOLD, Ui.colors.onTint).apply {
            gravity = Gravity.CENTER
            background = rounded(Ui.colors.tint, 9f)
            minWidth = 18.dp
            setPadding(5.dp, 0, 5.dp, 0)
            visibility = View.GONE
        }
        inbox.addView(badge, FrameLayout.LayoutParams(WRAP, 18.dp, Gravity.TOP or Gravity.END).apply { topMargin = 5.dp; marginEnd = 3.dp })
        tray = bottom
        scene.addView(tray, FrameLayout.LayoutParams(WRAP, 48.dp, Gravity.END or Gravity.BOTTOM))
        plus = solidButton(Ui.colors.tint, R.drawable.ic_add, R.string.new_event) { create() }.apply {
            background = pressable(Ui.colors.tint, PLUS / 2f)
            elevation = 8f.dp
        }
        scene.addView(plus, FrameLayout.LayoutParams(PLUS.dp, PLUS.dp, Gravity.END or Gravity.BOTTOM))
    }

    @Suppress("DEPRECATION")
    private fun edgeToEdge() {
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val dark = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (Ui.colors.dark) 0 else dark, dark)
        } else {
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (!Ui.colors.dark) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = flags
        }
        darkClock(!Ui.colors.dark)
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val typing = insets.getInsets(WindowInsets.Type.ime()).bottom
                inset(bars.left, bars.top, bars.right, bars.bottom, typing)
            } else {
                val bottom = insets.stableInsetBottom
                val covered = insets.systemWindowInsetBottom
                inset(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, bottom, if (covered > bottom) covered else 0)
            }
            insets
        }
    }

    /** The status bar needs white icons when a sheet leaves only black behind it. */
    @Suppress("DEPRECATION")
    private fun darkClock(dark: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val flag = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) flag else 0, flag)
        } else {
            val flag = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            val now = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility = if (dark) now or flag else now and flag.inv()
        }
    }

    private fun inset(left: Int, top: Int, right: Int, bottom: Int, typing: Int) {
        root.setPadding(left, 0, right, 0)
        insetTop = top
        insetBottom = bottom
        keyboard = typing
        year.insets(top, bottom)
        month.insetTop = top
        day.insets(top, bottom)
        (agenda.layoutParams as FrameLayout.LayoutParams).topMargin = month.shortestGrid.toInt()
        // The list hangs below the screen by as much as a longer month pushes it down.
        agenda.setPadding(0, 6.dp, 0, bottom + 72.dp + (2 * MonthStyle.LIST.rowHeight).toInt().dp)
        for (view in listOf(back, actions, todayPill, tray, plus)) {
            val low = if (view === plus) 10 - (PLUS - 48) / 2 else 10
            (view.layoutParams as FrameLayout.LayoutParams).setMargins(16.dp, top + 6.dp, if (view === tray) (16 + PLUS + 12).dp else 16.dp, bottom + low.dp)
            view.requestLayout()
        }
        overlays.forEach { it.insetsChanged() }
        place()
    }

    // Moving between year, month and day

    private fun current(): LocalDate = when (level) {
        Level.DAY -> day.day
        else -> if (monthIndex(month.selected) == month.month) month.selected else monthStart(month.month)
    }

    fun go(to: Level, animate: Boolean = true, at: LocalDate = current()) {
        val from = level
        level = to
        when (to) {
            Level.YEAR -> {
                zoomMonth = month.month
                year.show(zoomMonth)
            }
            Level.MONTH -> {
                zoomMonth = month.month
                if (from == Level.DAY) {
                    month.prepareSplit(day.day)
                    fillAgenda()
                }
            }
            Level.DAY -> {
                month.prepareSplit(at)
                day.openAt(at)
            }
        }
        val zoomTo = if (to == Level.YEAR) 0f else 1f
        val splitTo = if (to == Level.DAY) 1f else 0f
        if (animate) {
            zoom.animateTo(zoomTo)
            split.animateTo(splitTo)
        } else {
            zoom.snapTo(zoomTo)
            split.snapTo(splitTo)
        }
        back.show(to != Level.YEAR, animate)
        actions.unfold(to != Level.YEAR, animate)
        back.label(if (to == Level.DAY) monthLabel(at) else yearLabel(), animate)
        modeIcon()
        watchBack()
    }

    private fun up() = go(if (level == Level.DAY) Level.MONTH else Level.YEAR)

    private fun yearLabel() = "${Math.floorDiv(month.month, 12)}"

    private fun monthLabel(at: LocalDate): String {
        val name = at.month.getDisplayName(TextStyle.FULL_STANDALONE, resources.configuration.locales[0]).replaceFirstChar { it.titlecase() }
        return if (at.year == LocalDate.now().year) name else "$name ${at.year}"
    }

    /** Puts every screen where the two springs say it should be. */
    private fun place() {
        val z = zoom.value
        val s = split.value
        // While zooming, scale finished pictures of the two screens rather than draw their text anew.
        val layer = if (zoom.running && z > 0f && z < 1f) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        if (year.layerType != layer) {
            year.setLayerType(layer, null)
            month.setLayerType(layer, null)
        }
        if (z < 1f && year.width > 0) {
            // The tapped month grows until its grid is the month screen's grid; the year grows with it.
            val cell = year.gridOf(zoomMonth)
            val full = month.width.toFloat()
            val scale = lerp(cell.width() / full, 1f, z)
            val x = lerp(cell.left, 0f, z)
            val y = lerp(cell.top, month.gridTop + 46f.dp, z)
            month.pivotX = 0f
            month.pivotY = 0f
            month.scaleX = scale
            month.scaleY = scale
            month.translationX = x
            month.translationY = y - (month.gridTop + 46f.dp) * scale
            month.alpha = ramp(z, .1f, .6f)
            val grown = scale * full / cell.width()
            year.pivotX = 0f
            year.pivotY = 0f
            year.scaleX = grown
            year.scaleY = grown
            year.translationX = x - cell.left * grown
            year.translationY = y - cell.top * grown
            year.alpha = 1 - ramp(z, .25f, .75f)
        } else {
            month.scaleX = 1f
            month.scaleY = 1f
            month.translationX = 0f
            month.translationY = 0f
            month.alpha = 1f
            year.alpha = if (z < 1f) 1f else 0f
        }
        year.visibility = if (year.alpha <= 0f) View.INVISIBLE else View.VISIBLE
        month.visibility = if (z <= 0f || s >= 1f) View.INVISIBLE else View.VISIBLE
        month.split = s.coerceIn(0f, 1f)
        day.reveal(s.coerceIn(0f, 1f), month.splitTravel)
        val listed = month.style == MonthStyle.LIST
        agenda.alpha = if (listed) ramp(z, .5f, 1f) * (1 - ramp(s, 0f, .5f)) else 0f
        agenda.visibility = if (agenda.alpha <= 0f) View.INVISIBLE else View.VISIBLE
    }

    private fun picked(date: LocalDate) {
        val again = date == month.selected // A second tap goes into the day.
        month.select(date)
        if (month.style == MonthStyle.LIST && !again) fillAgenda() else go(Level.DAY, at = date)
    }

    private fun today() {
        val now = LocalDate.now()
        when (level) {
            Level.YEAR -> year.animateToToday()
            Level.MONTH -> {
                month.select(now)
                month.animateTo(monthIndex(now))
                fillAgenda()
            }
            Level.DAY -> {
                day.show(now, true)
                if (day.style != DayStyle.LIST) day.timeline.startAtUsefulHour()
            }
        }
    }

    override fun goTo(day: LocalDate) = when (level) {
        Level.DAY -> this.day.show(day, true)
        else -> {
            month.select(day)
            if (level == Level.MONTH) month.animateTo(monthIndex(day))
            fillAgenda()
        }
    }

    // Contents

    private fun changed() {
        month.invalidate()
        day.changed()
        fillAgenda()
    }

    private fun stale() {
        day.stale()
        store.fetch({ repository.invitations(LocalDate.now(), ZoneId.systemDefault()) }) {
            invitations = it.getOrDefault(emptyList())
            badge.text = if (invitations.size > 99) "99+" else "${invitations.size}"
            badge.visibility = if (invitations.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun fillAgenda() {
        if (month.style != MonthStyle.LIST) return
        val events = store.on(month.selected)
        agenda.submit(listOf(Item.Day(month.selected)) + events.map { Item.Entry(it, month.selected) }
            .ifEmpty { listOf(Item.Note(getString(R.string.no_events))) })
    }

    private val midnight = Runnable(::refreshToday)

    private fun refreshToday() {
        month.refreshToday()
        day.refreshToday()
        year.invalidate()
        val zone = ZoneId.systemDefault()
        val next = LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - System.currentTimeMillis()
        root.removeCallbacks(midnight)
        root.postDelayed(midnight, next + 50)
    }

    private fun setMonthStyle(style: MonthStyle) {
        month.setStyle(style, true)
        prefs.monthStyle = style.ordinal
        fillAgenda()
        modeIcon()
        if (style == MonthStyle.LIST) {
            agenda.visibility = View.VISIBLE
            agenda.alpha = 0f
            agenda.animate().alpha(1f).setStartDelay(120).setDuration(220).start()
        } else {
            agenda.animate().cancel()
            place()
        }
    }

    private fun modeIcon() {
        val icon = if (level == Level.DAY) DAY_STYLES.getValue(day.style).second else MONTH_STYLES.getValue(month.style).second
        actions.icon(1, icon)
    }

    private fun viewMenu() {
        val items = if (level == Level.DAY) {
            DAY_STYLES.map { (style, look) ->
                MenuItem(getString(look.first), look.second, style == day.style) {
                    day.choose(style)
                    modeIcon()
                }
            }
        } else {
            MONTH_STYLES.map { (style, look) ->
                MenuItem(getString(look.first), look.second, style == month.style) { setMonthStyle(style) }
            }
        }
        Popover(this, modeButton, items).open()
    }

    private fun create(reminder: Boolean = false) {
        val at = if (level == Level.DAY) day.day else if (monthIndex(month.selected) == month.month) month.selected else current()
        EditorSheet.create(this, at, reminder = reminder)
    }

    // Events

    override fun open(event: Event) {
        if (event.reminder) {
            store.fetch({ Reminders(this).find(-event.id) }) { it.getOrNull()?.let { found -> EditorSheet.edit(this, found) } }
        } else {
            openEvent(event.id, event.begin, event.end)
        }
    }

    private fun openEvent(id: Long, begin: Long, end: Long) = store.fetch({ EventEditor(this).load(id, begin, end) }) {
        val details = it.getOrNull()
        if (details == null) notice(R.string.event_gone) else EventSheet(this, details).open()
    }

    private fun tickOff(event: Event) = store.fetch({ Reminders(this).setDone(-event.id, !event.done) }) { store.invalidate() }

    /** Saves an event that was dragged to another time. */
    private fun move(event: Event, date: LocalDate, minute: Int) {
        val at = date.atTime(minute / 60, minute % 60).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val app = applicationContext
        if (event.reminder) {
            store.fetch({
                val reminders = Reminders(app)
                reminders.find(-event.id)?.let { reminders.save(it.copy(due = at)) }
            }) { store.invalidate() }
            return
        }
        if (!mayWrite()) return
        store.fetch({ EventEditor(app).load(event.id, event.begin, event.end) }) { result ->
            val details = result.getOrNull()
            if (details == null || !details.editable) return@fetch notice(R.string.not_yours)
            val draft: Draft = details.draft.copy(begin = at, end = at + event.end - event.begin)
            fun save(scope: Scope) = store.fetch({ EventEditor(app).update(details, draft, scope) }) {
                it.exceptionOrNull()?.let(::failed) ?: day.timeline.confirm()
                store.invalidate()
                Widgets.refresh(app) {}
            }
            if (details.recurring) EditorSheet.chooseScope(this, day.timeline, ::save) else save(Scope.FUTURE)
        }
    }

    // Intents: from the widgets, shortcuts, notifications and other apps

    private fun handle(intent: Intent, animate: Boolean) {
        val data = intent.data
        val zone = ZoneId.systemDefault()
        val begin = intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0)
        val end = intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0)
        // Read at the moment of the tap, so a change of setting works at once.
        val widget = intent.hasExtra(WIDGET)
        val view = if (widget) Level.valueOf(prefs.widgetView.name) else Level.DAY
        fun date(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        if (animate && intent.action != Intent.ACTION_MAIN) overlays.toList().forEach { gone(it) }
        when {
            intent.hasExtra(SET_UP) -> if (repository.hasPermission()) CalendarsSheet(this).open() else welcome(animate)
            intent.action == NEW_REMINDER -> EditorSheet.create(this, LocalDate.now(), reminder = true)
            intent.action == Intent.ACTION_INSERT || intent.action == Intent.ACTION_EDIT && data?.lastPathSegment?.toLongOrNull() == null -> {
                val at = if (begin > 0) Instant.ofEpochMilli(begin).atZone(zone) else null
                val whole = intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
                EditorSheet.create(this, at?.toLocalDate() ?: LocalDate.now(), at?.toLocalTime()?.takeIf { !intent.hasExtra(DAY_ONLY) }) { draft ->
                    // Other apps give all-day events in local time; they are stored as UTC days.
                    val first = date(draft.begin).toEpochDay() * Reminders.DAY
                    draft.copy(
                        title = intent.getStringExtra(Events.TITLE).orEmpty(),
                        location = intent.getStringExtra(Events.EVENT_LOCATION).orEmpty(),
                        notes = intent.getStringExtra(Events.DESCRIPTION).orEmpty(),
                        allDay = whole,
                        begin = if (whole) first else draft.begin,
                        end = if (whole) first + Reminders.DAY else if (end > draft.begin) end else draft.end,
                        alerts = if (whole) emptyList() else draft.alerts,
                    )
                }
            }
            data?.pathSegments?.firstOrNull() == "events" -> data.lastPathSegment?.toLongOrNull()?.let {
                if (begin > 0) arrive(view, if (intent.hasExtra(WHOLE_DAY)) LocalDate.ofEpochDay(begin / Reminders.DAY) else date(begin), animate)
                if (!widget || prefs.widgetOpensEvents) openEvent(it, begin, end)
            }
            data?.pathSegments?.firstOrNull() == "time" -> data.lastPathSegment?.toLongOrNull()?.let {
                arrive(view, date(it), animate)
            }
        }
    }

    private fun arrive(at: Level, date: LocalDate, animate: Boolean) {
        if (at == Level.DAY) return go(Level.DAY, animate, date)
        if (level == Level.DAY) day.openAt(date) // The month opens out of the day that is showing.
        month.select(date)
        month.show(monthIndex(date))
        go(at, animate)
        fillAgenda()
    }

    // Permissions

    private fun welcome(animate: Boolean) {
        if (welcome != null) return
        welcome = Welcome(this, ::requestAccess) {
            prefs.welcomed = true
            closeWelcome()
        }.open(animate)
    }

    private fun closeWelcome() {
        welcome?.close()
        welcome = null
    }

    override fun requestAccess() =
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), CALENDAR)

    override fun mayWrite(): Boolean {
        if (repository.canWrite()) return true
        requestAccess()
        return false
    }

    override fun mayNotify() {
        if (Build.VERSION.SDK_INT >= 33 && !Alerts.allowed(this)) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFY)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (code != CALENDAR || permissions.isEmpty()) return
        if (repository.hasPermission()) {
            prefs.welcomed = true
            closeWelcome()
            store.stop()
            store.start()
            overlays.filterIsInstance<Sheet>().forEach { it.dismiss() }
            Widgets.refresh(applicationContext) {}
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
            // Android will not ask again, so the only way left is the settings screen.
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    override fun onResume() {
        super.onResume()
        if (welcome != null && repository.hasPermission()) {
            closeWelcome()
            store.stop()
            store.start()
        }
    }

    // Shell

    override fun show(overlay: Overlay) {
        overlays += overlay
        root.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))
        scene.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        watchBack()
    }

    override fun gone(overlay: Overlay) {
        root.removeView(overlay)
        overlays -= overlay
        if (overlay === welcome) welcome = null
        if (overlays.isEmpty()) scene.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (overlays.none { it is Sheet }) recede(0f)
        watchBack()
    }

    override fun recede(amount: Float) {
        // With one sheet over another, only the first one moves the screens.
        if (overlays.count { it is Sheet } > 1) return
        if ((amount > .5f) != receded) {
            receded = !receded
            darkClock(!Ui.colors.dark && !receded)
        }
        val scale = 1 - .07f * amount
        scene.scaleX = scale
        scene.scaleY = scale
        corners.radius = 38f.dp * amount
        scene.clipToOutline = amount > 0f
        scene.invalidateOutline()
    }

    override fun notice(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun failed(error: Throwable) = notice(if (error is NotSyncedYet) R.string.still_syncing else R.string.could_not_save)

    override fun launch(intent: Intent) = try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        notice(R.string.no_app)
    }

    private var photo: ((Uri) -> Unit)? = null

    override fun pickPhoto(then: (Uri) -> Unit) {
        photo = then
        // Neither way needs permission: the user hands over the one picture they pick.
        val intent = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES) else Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent.setType("image/*"), PHOTO)
        } catch (_: ActivityNotFoundException) {
            notice(R.string.no_app)
        }
    }

    @Deprecated("The framework has no other way to get a result")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(code, result, data)
        if (code != PHOTO) return
        val then = photo
        photo = null
        data?.data?.takeIf { result == RESULT_OK }?.let { then?.invoke(it) }
    }

    override fun restyled() {
        root.postDelayed({ recreate() }, 180) // After the menu has closed.
    }

    // Back

    private var watching: Any? = null

    /** Listens for back only while there is somewhere to go back to, so that leaving the app animates. */
    private fun watchBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val wanted = overlays.isNotEmpty() || level != Level.MONTH
        if (wanted == (watching != null)) return
        val old = watching as? OnBackInvokedCallback
        if (old != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(old)
            watching = null
            return
        }
        val callback = if (Build.VERSION.SDK_INT >= 34) object : OnBackAnimationCallback {
            override fun onBackInvoked() = goBack()
            override fun onBackProgressed(event: BackEvent) = overlays.lastOrNull()?.backProgress(event.progress) ?: Unit
            override fun onBackCancelled() = overlays.lastOrNull()?.backProgress(0f) ?: Unit
        } else OnBackInvokedCallback(::goBack)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        watching = callback
    }

    private fun goBack() {
        val top = overlays.lastOrNull()
        if (top != null) top.back() else go(Level.MONTH)
    }

    /** Newer versions use [watchBack] instead. */
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Android 12 and earlier")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (overlays.isNotEmpty() || level != Level.MONTH) goBack() else super.onBackPressed()
    }

    companion object {
        private const val DAY = "day"
        private const val LEVEL = "level"
        private const val PLUS = 54
        private const val CALENDAR = 1
        private const val NOTIFY = 2
        private const val PHOTO = 3
        private const val SET_UP = "set_up"
        private const val DAY_ONLY = "day_only"
        private const val WHOLE_DAY = "whole_day"
        private const val WIDGET = "widget"
        const val NEW_REMINDER = "com.ioswidgets.calendar.NEW_REMINDER"

        private val MONTH_STYLES = mapOf(
            MonthStyle.COMPACT to (R.string.compact to R.drawable.ic_month_compact),
            MonthStyle.STACKED to (R.string.stacked to R.drawable.ic_month_stacked),
            MonthStyle.DETAILS to (R.string.details to R.drawable.ic_month_details),
            MonthStyle.LIST to (R.string.list to R.drawable.ic_list),
        )
        private val DAY_STYLES = mapOf(
            DayStyle.SINGLE to (R.string.single_day to R.drawable.ic_single_day),
            DayStyle.MULTI to (R.string.multi_day to R.drawable.ic_multi_day),
            DayStyle.LIST to (R.string.list to R.drawable.ic_list),
        )

        private fun intent(context: Context, action: String, data: Uri) = Intent(action, data, context, CalendarActivity::class.java)

        private fun noon(day: LocalDate) = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        fun setUp(context: Context): Intent = Intent(context, CalendarActivity::class.java).putExtra(SET_UP, true)

        fun showDay(context: Context, day: LocalDate): Intent = intent(context, Intent.ACTION_VIEW, EventEditor.timeUri(noon(day)))

        /** Marks an intent as a tap on a widget, which opens the view chosen for that. */
        fun fromWidget(intent: Intent): Intent = intent.putExtra(WIDGET, true)

        fun newEvent(context: Context, day: LocalDate): Intent = intent(context, Intent.ACTION_INSERT, Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, noon(day)).putExtra(DAY_ONLY, true)

        fun showEvent(context: Context, event: Event): Intent {
            if (event.reminder) return showDay(context, event.firstDay(ZoneId.systemDefault()))
            return intent(context, Intent.ACTION_VIEW, ContentUris.withAppendedId(Events.CONTENT_URI, event.id))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
                .apply { if (event.allDay) putExtra(WHOLE_DAY, true) }
        }
    }
}

/** "‹ 2026" in glass. It stretches to fit as the words in it change. */
class BackPill(context: Context, source: Backdrop) : GlassView(context, source, 22f) {
    private val name = context.text("", 17f, Face.SEMIBOLD).apply { maxLines = 1 }
    private var from = 0f
    private var to = 0f
    private val stretch = Spring(1f, epsilon = .003f, response = .34f, damping = .8f) {
        name.alpha = ramp(it, .2f, .9f)
        requestLayout()
    }
    private val appear = Spring(1f, epsilon = .003f, response = .32f) {
        alpha = it.coerceIn(0f, 1f)
        scaleX = lerp(.7f, 1f, it)
        scaleY = scaleX
        visibility = if (it <= 0f) INVISIBLE else VISIBLE
    }

    init {
        addView(context.line {
            setPadding(10.dp, 0, 0, 0)
            addView(context.icon(R.drawable.ic_back, size = 21))
            addView(name, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = 4.dp })
        }, LayoutParams(600.dp, MATCH))
        springy()
    }

    fun label(text: String, animate: Boolean) {
        if (name.text == text) return
        from = lerp(from, to, stretch.value)
        name.text = text
        contentDescription = context.getString(R.string.back_to, text)
        to = 53f.dp + name.paint.measureText(text)
        if (animate && from > 0) {
            stretch.snapTo(0f)
            stretch.animateTo(1f)
        } else {
            stretch.snapTo(1f)
        }
    }

    fun show(shown: Boolean, animate: Boolean) {
        val target = if (shown) 1f else 0f
        if (animate) appear.animateTo(target) else appear.snapTo(target)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        setMeasuredDimension(lerp(from, to, stretch.value).toInt(), measuredHeight)
    }
}

/** Icon buttons side by side in one piece of glass. The first one can fold away. */
class Capsule(context: Context, source: Backdrop) : GlassView(context, source, 24f) {
    private val row = context.line { setPadding(5.dp, 0, 5.dp, 0) }
    private val icons = ArrayList<android.widget.ImageView>()
    private val line = Ui.stroke(Ui.colors.label.alpha(.18f), .8f)

    /** The button that goes away where it has no use. */
    private var folding: View? = null
    private val fold = Spring(1f, epsilon = .003f, response = .34f, damping = .85f) {
        val cell = folding ?: return@Spring
        cell.layoutParams.width = (CELL.dp * it.coerceAtLeast(0f)).toInt()
        cell.alpha = ramp(it, .3f, 1f)
        cell.visibility = if (it <= 0f) INVISIBLE else VISIBLE
        cell.requestLayout()
        invalidate()
    }

    init {
        addView(row, LayoutParams(WRAP, MATCH))
    }

    fun add(icon: Int, label: Int, folds: Boolean = false, action: () -> Unit): View {
        val image = context.icon(icon, size = 22)
        icons += image
        val cell = FrameLayout(context).apply {
            addView(image, LayoutParams(22.dp, 22.dp, Gravity.CENTER))
            contentDescription = context.getString(label)
            springy()
            onTap(action)
        }
        row.addView(cell, LinearLayout.LayoutParams(CELL.dp, MATCH))
        if (folds) folding = cell
        return cell
    }

    fun icon(index: Int, icon: Int) = icons[index].setImageResource(icon)

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        super.dispatchDraw(canvas)
        for (i in 1 until row.childCount) {
            val cell = row.getChildAt(i)
            val x = row.left + cell.left.toFloat()
            if (cell.width > CELL.dp / 2) canvas.drawLine(x, height * .28f, x, height * .72f, line)
        }
    }

    fun unfold(shown: Boolean, animate: Boolean) {
        val target = if (shown) 1f else 0f
        if (animate) fold.animateTo(target) else fold.snapTo(target)
    }

    private companion object {
        const val CELL = 50
    }
}
