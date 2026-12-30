package com.ioswidgets.calendar.app

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Palette
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.text(value: CharSequence, size: Float, face: Face = Face.REGULAR, color: Int = Ui.colors.label) = TextView(this).apply {
    text = value
    setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.sp(size))
    typeface = Ui.face(face)
    setTextColor(color)
    includeFontPadding = false
}

fun Context.icon(id: Int, color: Int = Ui.colors.label, size: Int = 22) = ImageView(this).apply {
    setImageResource(id)
    imageTintList = ColorStateList.valueOf(color)
    layoutParams = LinearLayout.LayoutParams(size.dp, size.dp)
}

fun Context.column(build: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.apply(build)

fun Context.line(build: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.apply(build)

fun weighted(width: Int = 0, weight: Float = 1f, start: Int = 0, end: Int = 0) =
    LinearLayout.LayoutParams(width, WRAP, weight).apply { marginStart = start.dp; marginEnd = end.dp }

fun spaced(top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0) = LinearLayout.LayoutParams(MATCH, WRAP).apply {
    setMargins(0, top.dp, 0, bottom.dp)
    marginStart = start.dp
    marginEnd = end.dp
}

fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius.dp
}

/** A tappable fill that darkens under the finger. */
fun pressable(color: Int, radius: Float) =
    RippleDrawable(ColorStateList.valueOf(Ui.colors.pressed), rounded(color, radius), rounded(0xFFFFFFFF.toInt(), radius))

/** Gives way under the finger and springs back, like the buttons on iOS. */
fun View.springy(): View = apply {
    fun scale(to: Float, time: Long, back: Boolean) = AnimatorSet().apply {
        playTogether(ObjectAnimator.ofFloat(this@springy, View.SCALE_X, to), ObjectAnimator.ofFloat(this@springy, View.SCALE_Y, to))
        duration = time
        interpolator = if (back) OvershootInterpolator(2.2f) else DecelerateInterpolator()
    }
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), scale(.92f, 110, false))
        addState(intArrayOf(), scale(1f, 320, true))
    }
}

fun View.onTap(action: () -> Unit) = setOnClickListener {
    tick()
    action()
}

/** A round glass button with one icon. */
fun Context.roundButton(source: Backdrop?, icon: Int, label: Int, action: () -> Unit): FrameLayout =
    GlassView(this, source, 24f).also { it.asButton(icon, label, Ui.colors.label, action) }

/** The same in one solid colour, for the action that finishes a sheet. */
fun Context.solidButton(fill: Int, icon: Int, label: Int, action: () -> Unit): FrameLayout = FrameLayout(this).also {
    it.background = pressable(fill, 24f)
    it.asButton(icon, label, Palette.on(fill), action)
}

private fun FrameLayout.asButton(icon: Int, label: Int, color: Int, action: () -> Unit) {
    addView(context.icon(icon, color, 21), FrameLayout.LayoutParams(21.dp, 21.dp, Gravity.CENTER))
    contentDescription = context.getString(label)
    springy()
    onTap(action)
}

/** The iOS 26 switch: a wide thumb in a short track. */
class Toggle(context: Context) : View(context) {
    var onToggle: (Boolean) -> Unit = {}
    var checked = false
        private set
    private val slide = Spring(epsilon = .002f, response = .3f, damping = .82f) { invalidate() }
    private val paint = Ui.fill(0)

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            set(!checked, true)
            tick()
            onToggle(checked)
        }
    }

    fun set(on: Boolean, animate: Boolean) {
        checked = on
        if (animate) slide.animateTo(if (on) 1f else 0f) else slide.snapTo(if (on) 1f else 0f)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(62.dp, 28.dp)

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        paint.color = Palette.blend(Ui.colors.field, Ui.colors.green, slide.value.coerceIn(0f, 1f))
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
        val thumb = 38f.dp
        val x = lerp(2f.dp, width - thumb - 2f.dp, slide.value)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(x, 2f.dp, x + thumb, h - 2f.dp, h, h, paint)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        @Suppress("DEPRECATION")
        info.isChecked = checked
    }
}

/** Two or three choices in a capsule, with a thumb that slides between them. */
@SuppressLint("ViewConstructor")
class Segments(context: Context, names: List<Int>, start: Int, private val onPick: (Int) -> Unit) : FrameLayout(context) {
    private val thumb = View(context).apply { background = rounded(Ui.colors.thumb, 20f) }
    private val labels = context.line()
    private var picked = start
    private val slide = Spring(start.toFloat(), epsilon = .002f, response = .32f, damping = .84f) { place() }

    init {
        background = rounded(Ui.colors.field, 22f)
        setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        addView(thumb, LayoutParams(0, MATCH))
        addView(labels, LayoutParams(MATCH, MATCH))
        names.forEachIndexed { i, name ->
            labels.addView(
                context.text(context.getString(name), 15f, Face.SEMIBOLD).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    isSelected = i == start
                    onTap { pick(i) }
                },
                LinearLayout.LayoutParams(0, MATCH, 1f),
            )
        }
    }

    private fun pick(i: Int) {
        if (i == picked) return
        picked = i
        for (c in 0 until labels.childCount) labels.getChildAt(c).isSelected = c == i
        slide.animateTo(i.toFloat())
        onPick(i)
    }

    private fun place() {
        thumb.translationX = slide.value * thumb.width
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val each = labels.width / maxOf(1, labels.childCount)
        thumb.layout(paddingLeft, paddingTop, paddingLeft + each, height - paddingBottom)
        place()
    }
}

/** One drum of a time picker. Items wrap around when [loops]. */
@SuppressLint("ViewConstructor")
class Wheel(context: Context, private val items: List<String>, start: Int, private val loops: Boolean, private val onPick: (Int) -> Unit) :
    View(context), Drag.Listener {
    private val paint = Ui.text(Face.REGULAR, 21f, align = Paint.Align.CENTER)
    private val row = 34f.dp
    private var last = start
    private val spin = Spring(start.toFloat(), epsilon = .003f, response = .34f) {
        val at = it.roundToInt()
        if (at != last) {
            last = at
            tick()
        }
        invalidate()
    }
    private val drag = Drag(context, this)

    init {
        isFocusable = true
        describe(start)
    }

    private fun index(at: Int) = if (loops) Math.floorMod(at, items.size) else at.coerceIn(0, items.size - 1)

    private fun describe(at: Int) {
        contentDescription = items[index(at)]
    }

    override fun onDraw(canvas: Canvas) {
        val middle = height / 2f
        val centre = spin.value.roundToInt()
        for (i in centre - 3..centre + 3) {
            if (!loops && i !in items.indices) continue
            val away = i - spin.value
            // Rows sit on a drum, so they flatten and fade towards the top and bottom.
            val angle = away * .42f
            if (abs(angle) > 1.45f) continue
            val y = middle + kotlin.math.sin(angle) * row / .42f
            canvas.save()
            canvas.translate(width / 2f, y)
            canvas.scale(1f, cos(angle))
            paint.color = Ui.colors.label.alpha(if (abs(away) < .5f) 1f else .42f * cos(angle))
            canvas.drawText(items[index(i)], 0f, paint.centered(0f), paint)
            canvas.restore()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        return drag.onTouch(event)
    }

    override fun onTouch(): Boolean = spin.running.also { spin.stop() }
    override fun canDrag(horizontal: Boolean) = !horizontal
    override fun onDrag(dx: Float, dy: Float, horizontal: Boolean) = spin.snapTo(spin.value - dy / row)
    override fun onRelease(vx: Float, vy: Float, horizontal: Boolean) = settle(spin.value - project(vy, .99f) / row, -vy / row)
    override fun onTap(x: Float, y: Float) = settle(spin.value + (y - height / 2f) / row, 0f)

    private fun settle(at: Float, velocity: Float) {
        val target = if (loops) at.roundToInt() else at.roundToInt().coerceIn(0, items.size - 1)
        describe(target)
        spin.animateTo(target.toFloat(), velocity)
        onPick(index(target))
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        val step = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return super.performAccessibilityAction(action, arguments)
        }
        settle(spin.target + step, 0f)
        return true
    }
}

/** Shows or hides [content] by growing its height. */
@SuppressLint("ViewConstructor")
class Expander(context: Context, content: View) : FrameLayout(context) {
    private val child = content
    var open = false
        private set
    var onOpen: (Boolean) -> Unit = {}
    private val grow = Spring(epsilon = .003f, response = .36f, damping = .9f) {
        child.alpha = it.coerceIn(0f, 1f)
        visibility = if (it <= 0f) GONE else VISIBLE
        requestLayout()
    }

    init {
        addView(content, LayoutParams(MATCH, WRAP))
        visibility = GONE
        clipChildren = true
    }

    fun toggle() = set(!open)

    fun set(value: Boolean, animate: Boolean = true) {
        if (value == open) return
        open = value
        onOpen(value)
        if (value) visibility = VISIBLE
        val to = if (value) 1f else 0f
        if (animate) grow.animateTo(to) else grow.snapTo(to)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(measuredWidth, (child.measuredHeight * grow.value.coerceAtLeast(0f)).toInt())
    }
}

/** Rounded groups of rows, as in iOS settings and forms. */
class Group(private val context: Context) {
    val view = context.column { background = rounded(Ui.colors.group, 24f).apply { setStroke(maxOf(1, .8f.dp.toInt()), Ui.colors.groupEdge) }; clipToOutline = true }
    private var indent = 16

    fun divider(inset: Int = indent) {
        if (view.childCount == 0) return
        view.addView(View(context).apply { setBackgroundColor(Ui.colors.line) }, LinearLayout.LayoutParams(MATCH, maxOf(1, .6f.dp.toInt())).apply { marginStart = inset.dp; marginEnd = 16.dp })
    }

    fun add(child: View, inset: Int = indent, divided: Boolean = true) {
        if (divided) divider(inset)
        view.addView(child, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** A labelled row with an optional icon and something at its end. */
    fun row(label: CharSequence, icon: Int = 0, end: View? = null, color: Int = Ui.colors.label, tap: ((View) -> Unit)? = null): LinearLayout {
        val row = context.line {
            minimumHeight = 52.dp
            setPadding(16.dp, 6.dp, 14.dp, 6.dp)
            if (icon != 0) addView(context.icon(icon, color).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 14.dp })
            // Beside a value the label keeps the width it needs, and a long value is cut instead.
            addView(context.text(label, 17f, Face.MEDIUM, color), if (end == null) weighted(end = 10) else LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = 12.dp })
            end?.let {
                addView(FrameLayout(context).apply {
                    addView(it, FrameLayout.LayoutParams(it.layoutParams?.width ?: WRAP, it.layoutParams?.height ?: WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
                }, weighted())
            }
            if (tap != null) {
                background = pressable(0, 0f)
                setOnClickListener { tick(); tap(this) }
            }
        }
        add(row, if (icon != 0) 52 else 16)
        return row
    }

    /** A row that opens [content] below itself. */
    fun opener(label: Int, icon: Int, value: View, content: Expander, tap: () -> Unit) {
        val arrow = context.icon(com.ioswidgets.calendar.R.drawable.ic_forward, Ui.colors.tertiary, 18).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 6.dp }
        content.onOpen = { arrow.animate().rotation(if (it) 90f else 0f).setDuration(240).start() }
        row(context.getString(label), icon, context.line {
            addView(value, LinearLayout.LayoutParams(WRAP, WRAP))
            addView(arrow)
        }) { tap() }
        add(content, divided = false)
    }
}

/** The grey value and arrows that open a menu. */
fun Context.choice(value: String): TextView = text(value, 17f, Face.REGULAR, Ui.colors.secondary).apply {
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    gravity = Gravity.CENTER_VERTICAL
    compoundDrawablePadding = 4.dp
    val arrows = context.getDrawable(com.ioswidgets.calendar.R.drawable.ic_up_down)!!.mutate()
    arrows.setTint(Ui.colors.secondary)
    arrows.setBounds(0, 0, 16.dp, 16.dp)
    setCompoundDrawablesRelative(null, null, arrows, null)
}

fun Context.heading(label: Int) = text(getString(label), 17f, Face.SEMIBOLD).apply {
    layoutParams = spaced(top = 24, bottom = 10, start = 6)
    if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
}
