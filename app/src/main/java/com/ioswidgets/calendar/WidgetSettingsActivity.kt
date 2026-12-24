package com.ioswidgets.calendar

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.RemoteViews
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * Connects the calendar, previews the widgets and holds their settings. Opened from a widget's own
 * settings it edits that widget; opened from the launcher it edits the default for all of them.
 */
class WidgetSettingsActivity : Activity() {
    private val prefs by lazy { Prefs(this) }
    private val repository by lazy { CalendarRepository(this, prefs) }
    private val worker = Executors.newSingleThreadExecutor()
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var permissionBlocked = false

    private val theme get() = if (configuring) prefs.widgetTheme(widgetId) else prefs.defaultTheme
    private val configuring get() = widgetId != AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        if (configuring) setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))

        findViewById<View>(R.id.scroll).setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        setUpButtons()
        setUpTheme()
        setUpTaps()
    }

    override fun onResume() {
        super.onResume()
        reload()
        Widgets.refresh(this) {}
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun setUpButtons() {
        findViewById<View>(R.id.done).apply {
            visibility = if (configuring) View.VISIBLE else View.GONE
            setOnClickListener { finish() }
        }
        for ((button, widget) in listOf(
            R.id.agenda_add to AgendaWidget::class.java,
            R.id.upnext_add to UpNextWidget::class.java,
        )) {
            findViewById<View>(button).setOnClickListener {
                val manager = AppWidgetManager.getInstance(this)
                val pinned = manager.isRequestPinAppWidgetSupported &&
                    manager.requestPinAppWidget(ComponentName(this, widget), null, null)
                if (!pinned) Toast.makeText(this, R.string.pin_unsupported, Toast.LENGTH_LONG).show()
            }
        }
        if (!configuring) return
        // Settings for one placed widget: show only that one.
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className
        val other = if (provider == UpNextWidget::class.java.name) R.id.agenda_block else R.id.upnext_block
        for (id in listOf(R.id.agenda_add, R.id.upnext_add, other)) findViewById<View>(id).visibility = View.GONE
    }

    private fun setUpTheme() {
        findViewById<TextView>(R.id.theme_footer).setText(
            if (configuring) R.string.appearance_widget_footer else R.string.appearance_default_footer,
        )
        val buttons = mapOf(
            Theme.SYSTEM to R.id.theme_system, Theme.LIGHT to R.id.theme_light, Theme.DARK to R.id.theme_dark,
        )
        findViewById<RadioGroup>(R.id.theme).apply {
            check(buttons.getValue(this@WidgetSettingsActivity.theme))
            setOnCheckedChangeListener { _, checked ->
                val picked = buttons.entries.first { it.value == checked }.key
                if (configuring) prefs.setWidgetTheme(widgetId, picked) else prefs.defaultTheme = picked
                settingsChanged()
            }
        }
    }

    private fun setUpTaps() {
        val views = mapOf(WidgetView.MONTH to R.id.tap_month, WidgetView.DAY to R.id.tap_day, WidgetView.YEAR to R.id.tap_year)
        findViewById<RadioGroup>(R.id.tap_widget).apply {
            check(views.getValue(prefs.widgetView))
            setOnCheckedChangeListener { _, checked -> prefs.widgetView = views.entries.first { it.value == checked }.key }
        }
        findViewById<RadioGroup>(R.id.tap_event).apply {
            check(if (prefs.widgetOpensEvents) R.id.tap_event_details else R.id.tap_event_same)
            setOnCheckedChangeListener { _, checked -> prefs.widgetOpensEvents = checked == R.id.tap_event_details }
        }
    }

    private fun settingsChanged() {
        reload()
        Widgets.refresh(this) {}
    }

    private fun reload() {
        val today = LocalDate.now()
        worker.execute {
            val calendars = repository.calendars()
            val state = runCatching { repository.load(today, today, ZoneId.systemDefault()) }
                .getOrDefault(CalendarState.NeedsAccount)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                showConnection(state)
                showPreviews(state, today)
                showCalendars(calendars)
            }
        }
    }

    private fun showConnection(state: CalendarState) {
        val card = findViewById<View>(R.id.connect)
        card.visibility = if (state is CalendarState.Ready) View.GONE else View.VISIBLE
        val needsPermission = state == CalendarState.NeedsPermission
        findViewById<TextView>(R.id.connect_body).setText(
            if (needsPermission) R.string.connect_permission_body else R.string.connect_account_body,
        )
        findViewById<Button>(R.id.connect_button).apply {
            setText(if (needsPermission) R.string.allow_access else R.string.add_account)
            setOnClickListener { if (needsPermission) requestCalendar() else addGoogleAccount() }
        }
    }

    private fun requestCalendar() {
        if (permissionBlocked) {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 0)
        }
    }

    // onResume follows and reloads; this only notes that Android will not show the prompt again.
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        permissionBlocked = permissions.isNotEmpty() && !repository.hasPermission() &&
            !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)
    }

    private fun addGoogleAccount() = open(
        Intent(Settings.ACTION_ADD_ACCOUNT)
            .putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf(CalendarRepository.GOOGLE_ACCOUNT)),
    )

    private fun open(intent: Intent) = try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    private fun showPreviews(state: CalendarState, today: LocalDate) {
        val zone = ZoneId.systemDefault()
        // Sample events are shown as they look at 10:22, whatever the time is now.
        val sample = state !is CalendarState.Ready
        val now = if (sample) SampleData.millis(today, "10:22", zone) else Instant.now().toEpochMilli()
        val renderer = WidgetRenderer(this, theme, now, zone)
        val agenda = if (sample) CalendarState.Ready(SampleData.agenda(today, zone)) else state
        val upNext = if (sample) CalendarState.Ready(SampleData.upNext(today, zone)) else state
        preview(R.id.agenda_preview) { renderer.agenda(agenda, today, it, widgetId) }
        preview(R.id.upnext_preview) { renderer.upNext(upNext, it) }
    }

    private fun preview(id: Int, render: (SizeF) -> RemoteViews) {
        val frame = findViewById<FrameLayout>(id)
        frame.post {
            if (frame.width == 0 || isDestroyed) return@post
            val density = resources.displayMetrics.density
            val views = render(SizeF(frame.width / density, frame.height / density))
            frame.removeAllViews()
            frame.addView(views.apply(this, frame))
            // Swallows taps: a preview should not open events or change days.
            frame.addView(View(this).apply { isClickable = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        }
    }

    private fun showCalendars(calendars: List<CalendarInfo>) {
        val list = findViewById<LinearLayout>(R.id.calendars)
        list.removeAllViews()
        if (calendars.isEmpty()) return
        list.addView(TextView(this, null, 0, R.style.SectionTitle).apply { setText(R.string.calendars) }, block(top = 28, bottom = 2))
        for ((account, group) in calendars.groupBy { it.account }) {
            list.addView(label(account, 13f, R.color.label_secondary), block(top = 8, bottom = 6))
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.app_group)
            }
            group.forEachIndexed { index, calendar ->
                if (index > 0) {
                    card.addView(
                        View(this).apply { setBackgroundColor(getColor(R.color.separator)) },
                        LinearLayout.LayoutParams(MATCH, 1).apply { marginStart = dp(42) },
                    )
                }
                card.addView(calendarRow(calendar))
            }
            list.addView(card)
        }
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun calendarRow(calendar: CalendarInfo): View {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), dp(8), dp(12), dp(8))
        }
        val dot = View(this).apply {
            setBackgroundResource(R.drawable.widget_bg)
            backgroundTintList = ColorStateList.valueOf(calendar.color or 0xFF000000.toInt())
        }
        row.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)))

        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(calendar.name, 16f, R.color.label))
        if (!calendar.synced) names.addView(label(getString(R.string.not_synced), 13f, R.color.label_secondary))
        row.addView(names, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(14); marginEnd = dp(8) })

        val switch = Switch(this).apply {
            contentDescription = calendar.name
            isChecked = calendar.enabled
            setOnCheckedChangeListener { _, on ->
                prefs.setCalendarEnabled(calendar.id, on)
                Widgets.refresh(this@WidgetSettingsActivity) {}
            }
        }
        row.addView(switch)
        row.setOnClickListener { switch.toggle() }
        return row
    }

    private fun label(text: String, size: Float, color: Int) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(getColor(color))
        typeface = Painter.typeface(context, Face.REGULAR)
    }

    private fun block(top: Int, bottom: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply {
        setMargins(dp(4), dp(top), dp(4), dp(bottom))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
