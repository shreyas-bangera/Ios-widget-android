package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Outline
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.R
import java.time.LocalDate
import kotlin.math.abs

/** What sheets and menus need from the activity they appear in. */
interface Shell {
    val context: Context
    val store: EventStore
    val backdrop: Backdrop
    val insetTop: Int
    val insetBottom: Int

    /** Height of the keyboard, or 0. */
    val keyboard: Int

    /** True while a sheet is over the screens. */
    val covered: Boolean
    fun show(overlay: Overlay)
    fun gone(overlay: Overlay)

    /** Pushes the screens back as a sheet comes up over them. */
    fun recede(amount: Float)
    fun notice(message: Int)
    fun failed(error: Throwable)

    /** True when events can be changed; otherwise asks the user for it. */
    fun mayWrite(): Boolean

    /** Asks to post notifications, where Android wants that, once there is something to notify about. */
    fun mayNotify()

    fun goTo(day: LocalDate)
    fun open(event: Event)
    fun launch(intent: Intent)
    fun requestAccess()
    fun restyled()

    /** Lets the user pick a picture. Nothing happens when they change their mind. */
    fun pickPhoto(then: (android.net.Uri) -> Unit)
}

/** Something on top of the screens that the back gesture closes. */
@SuppressLint("ViewConstructor")
abstract class Overlay(val shell: Shell) : FrameLayout(shell.context) {
    abstract fun back()
    open fun backProgress(amount: Float) {}
    open fun insetsChanged() {}
}

/** A card that comes up from the bottom and can be thrown back down. */
@SuppressLint("ViewConstructor")
class Sheet(
    shell: Shell,
    centre: View,
    private val body: View,
    confirm: View? = null,
    /** Lets the owner hold on to unsaved work: return false to keep the sheet open. */
    private val mayClose: () -> Boolean = { true },
) : Overlay(shell) {
    private val scrim = View(context).apply { setBackgroundColor(0xFF000000.toInt()) }
    val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
    }
    private val panel = context.column { background = rounded(Ui.colors.sheet, 36f) }
    val closeButton: View
    private val header = FrameLayout(context)
    private var closing = false
    private var pull = 0f

    private val rise = Spring(epsilon = .0008f, response = .42f, damping = .92f) { place() }

    init {
        scrim.alpha = 0f
        scrim.setOnClickListener { close() }
        addView(scrim, LayoutParams(MATCH, MATCH))
        addView(panel, LayoutParams(MATCH, MATCH))
        panel.isClickable = true

        closeButton = context.roundButton(null, R.drawable.ic_close, R.string.close) { close() }
        header.setPadding(16.dp, 0, 16.dp, 10.dp)
        panel.addView(View(context).apply { background = rounded(Ui.colors.tertiary, 2.5f) }, LinearLayout.LayoutParams(36.dp, 5.dp).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = 8.dp; bottomMargin = 7.dp })
        header.addView(closeButton, LayoutParams(44.dp, 44.dp, Gravity.START))
        header.addView(centre, LayoutParams(centre.layoutParams?.width ?: WRAP, 44.dp, Gravity.CENTER))
        confirm?.let { header.addView(it, LayoutParams(it.layoutParams?.width ?: 44.dp, 44.dp, Gravity.END)) }
        panel.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        body.setPadding(16.dp, 6.dp, 16.dp, 24.dp)
        scroll.addView(body, LayoutParams(MATCH, WRAP))
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        insetsChanged()
    }

    override fun insetsChanged() {
        (panel.layoutParams as LayoutParams).topMargin = shell.insetTop + 10.dp
        // The keyboard shrinks the content, which scrolls the field being typed in back into view.
        (scroll.layoutParams as LinearLayout.LayoutParams).bottomMargin = shell.keyboard
        scroll.setPadding(0, 0, 0, if (shell.keyboard > 0) 0 else shell.insetBottom)
        panel.requestLayout()
    }

    fun open() = apply {
        shell.show(this)
        panel.translationY = resources.displayMetrics.heightPixels.toFloat()
        rise.animateTo(1f)
    }

    private fun place() {
        val travel = if (panel.height > 0) panel.height else resources.displayMetrics.heightPixels
        panel.translationY = maxOf(0f, (1 - rise.value) * travel)
        val shown = rise.value.coerceIn(0f, 1f)
        scrim.alpha = shown * if (Ui.colors.dark) .5f else .28f
        shell.recede(shown)
    }

    fun close() {
        if (closing) return
        if (!mayClose()) {
            rise.animateTo(1f)
            return
        }
        dismiss()
    }

    /** Closes without asking. */
    fun dismiss(velocity: Float = 0f) {
        closing = true
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        rise.animateTo(0f, velocity) { shell.gone(this) }
    }

    override fun back() = close()

    override fun backProgress(amount: Float) {
        if (!closing) rise.snapTo(1 - amount * .12f)
    }

    // Dragging down from the header, or from the content once it is scrolled to the top.

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var tracker: VelocityTracker? = null
    private var pulling = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - downY
                val fromHeader = downY < panel.top + header.bottom
                if (dy > slop && dy > abs(event.x - downX) && (fromHeader || scroll.scrollY == 0)) {
                    pulling = true
                    pull = event.y
                    tracker = VelocityTracker.obtain()
                    return true
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!pulling) return true
        val raw = MotionEvent.obtain(event)
        tracker?.addMovement(raw)
        raw.recycle()
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                rise.snapTo((rise.value - (event.y - pull) / panel.height).coerceAtMost(1f))
                pull = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pulling = false
                tracker?.computeCurrentVelocity(1000)
                val speed = tracker?.yVelocity ?: 0f
                tracker?.recycle()
                tracker = null
                val gone = (1 - rise.value) * panel.height + project(speed, .99f) > panel.height * .4f
                when {
                    !gone || closing -> rise.animateTo(1f, -speed / panel.height)
                    mayClose() -> dismiss(-speed / panel.height)
                    else -> rise.animateTo(1f)
                }
            }
        }
        return true
    }
}

class MenuItem(
    val label: String,
    val icon: Int = 0,
    val checked: Boolean = false,
    val destructive: Boolean = false,
    val color: Int? = null,
    val pick: () -> Unit,
)

/** A glass menu that grows out of the control that opened it. */
@SuppressLint("ViewConstructor")
class Popover(shell: Shell, private val anchor: View, title: String?, items: List<MenuItem>) : Overlay(shell) {
    // Only the screens are recorded for blurring; over a sheet the menu gets its solid fill.
    private val glass = GlassView(context, shell.backdrop.takeIf { !shell.covered }, 26f)
    private var closing = false
    private val grow = Spring(epsilon = .002f, response = .34f, damping = .74f) {
        val size = lerp(.35f, 1f, it)
        glass.scaleX = size
        glass.scaleY = size
        glass.alpha = ramp(it, 0f, .5f)
    }

    constructor(shell: Shell, anchor: View, items: List<MenuItem>) : this(shell, anchor, null, items)

    init {
        setOnClickListener { back() }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val marks = items.any { it.checked }
        val list = context.column { setPadding(0, 7.dp, 0, 7.dp) }
        title?.let {
            list.addView(
                context.text(it, 13f, Face.REGULAR, Ui.colors.secondary).apply { setPadding(16.dp, 10.dp, 20.dp, 8.dp) },
                LinearLayout.LayoutParams(MATCH, WRAP),
            )
        }
        for (item in items) list.addView(row(item, marks), LinearLayout.LayoutParams(MATCH, WRAP))
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        glass.addView(scroll, LayoutParams(MATCH, WRAP))
        addView(glass, LayoutParams(WRAP, WRAP))
        glass.alpha = 0f
        glass.elevation = 16f.dp
    }

    private fun row(item: MenuItem, marks: Boolean) = context.line {
        minimumHeight = 46.dp
        setPadding(16.dp, 4.dp, 20.dp, 4.dp)
        val color = if (item.destructive) Ui.colors.red else Ui.colors.label
        if (marks) addView(context.icon(R.drawable.ic_check, color, 16).apply {
            visibility = if (item.checked) VISIBLE else INVISIBLE
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 10.dp
        })
        item.color?.let {
            addView(View(context).apply { background = rounded(it or 0xFF000000.toInt(), 6f) }, LinearLayout.LayoutParams(12.dp, 12.dp).apply { marginEnd = 12.dp })
        }
        if (item.icon != 0) addView(context.icon(item.icon, color).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 14.dp })
        addView(context.text(item.label, 17f, Face.REGULAR, color))
        background = pressable(0, 0f)
        isSelected = item.checked
        setOnClickListener {
            tick()
            close()
            item.pick()
        }
    }

    fun open() = apply {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(anchor.windowToken, 0)
        shell.show(this)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val at = IntArray(2).also(anchor::getLocationInWindow)
        val mine = IntArray(2).also(::getLocationInWindow)
        val x = at[0] - mine[0]
        val y = at[1] - mine[1]
        val edge = 12.dp
        val centred = anchor.height > height / 2 // Opened from a whole screen rather than a button.
        val toRight = x + anchor.width / 2 > width / 2
        val from = (if (toRight) x + anchor.width - glass.width else x).coerceIn(edge, maxOf(edge, width - glass.width - edge))
        val below = y + anchor.height + 6.dp
        val fits = below + glass.height < height - shell.insetBottom - edge
        val start = (if (fits) below else y - glass.height - 6.dp).coerceIn(shell.insetTop + edge, maxOf(shell.insetTop + edge, height - glass.height - edge))
        if (centred) {
            val middle = (width - glass.width) / 2
            val upper = (height - glass.height) / 2
            glass.layout(middle, upper, middle + glass.width, upper + glass.height)
            glass.pivotX = glass.width / 2f
            glass.pivotY = glass.height / 2f
            if (grow.target == 0f && !closing) grow.animateTo(1f)
            return
        }
        glass.layout(from, start, from + glass.width, start + glass.height)
        glass.pivotX = (x + anchor.width / 2 - from).toFloat().coerceIn(0f, glass.width.toFloat())
        glass.pivotY = if (fits) 0f else glass.height.toFloat()
        if (grow.target == 0f && !closing) grow.animateTo(1f)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val most = MeasureSpec.getSize(heightSpec) - shell.insetTop - shell.insetBottom - 24.dp
        super.onMeasure(widthSpec, heightSpec)
        glass.measure(
            MeasureSpec.makeMeasureSpec(glass.measuredWidth.coerceIn(210.dp, 330.dp), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST),
        )
    }

    private fun close() {
        if (closing) return
        closing = true
        grow.damping = 1f
        grow.response = .2f
        grow.animateTo(0f) { shell.gone(this) }
    }

    override fun back() = close()
}

/** Rounds the corners of a view that has been pushed back. */
class Corners : ViewOutlineProvider() {
    var radius = 0f
    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
}
