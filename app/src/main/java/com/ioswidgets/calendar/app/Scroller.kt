package com.ioswidgets.calendar.app

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import kotlin.math.abs

/** Tells drags from taps and long presses, locks to one axis, and measures the release speed. */
class Drag(context: Context, private val listener: Listener) {
    interface Listener {
        /** Stops any motion under way. Returns true if there was some, so that the touch is not a tap. */
        fun onTouch(): Boolean = false
        fun canDrag(horizontal: Boolean): Boolean = true
        fun onDrag(dx: Float, dy: Float, horizontal: Boolean)
        fun onRelease(vx: Float, vy: Float, horizontal: Boolean)
        fun onTap(x: Float, y: Float) {}
        /** Returns true to receive [onCarry] and [onDrop] instead of drags until the finger lifts. */
        fun onHold(x: Float, y: Float): Boolean = false
        fun onCarry(x: Float, y: Float) {}
        fun onDrop(cancelled: Boolean) {}
        fun onPress(x: Float, y: Float, down: Boolean) {}
    }

    private val config = ViewConfiguration.get(context)
    private val slop = config.scaledTouchSlop
    private val fastest = config.scaledMaximumFlingVelocity.toFloat()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var tracker: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var caught = false
    private var carrying = false
    private var abandoned = false
    var dragging = false
        private set
    var horizontal = false
        private set

    private val hold = Runnable {
        if (!dragging && !abandoned && listener.onHold(startX, startY)) carrying = true
    }

    /** Gives the rest of this touch up, for instance to a pinch. */
    fun abandon() {
        handler.removeCallbacks(hold)
        if (!abandoned) listener.onPress(lastX, lastY, false)
        abandoned = true
        dragging = false
    }

    fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracker = VelocityTracker.obtain()
                startX = event.x
                startY = event.y
                lastX = event.x
                lastY = event.y
                dragging = false
                carrying = false
                abandoned = false
                caught = listener.onTouch()
                if (!caught) {
                    listener.onPress(event.x, event.y, true)
                    handler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> up(event)
        }
        tracker?.addMovement(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            tracker?.recycle()
            tracker = null
        }
        return true
    }

    private fun move(event: MotionEvent) {
        if (abandoned) return
        if (carrying) {
            listener.onCarry(event.x, event.y)
        } else if (!dragging) {
            val dx = event.x - startX
            val dy = event.y - startY
            if (maxOf(abs(dx), abs(dy)) < slop) return
            handler.removeCallbacks(hold)
            listener.onPress(event.x, event.y, false)
            horizontal = abs(dx) > abs(dy)
            if (!listener.canDrag(horizontal)) {
                abandoned = true
                return
            }
            dragging = true
            // On a busy phone the first step can be a long one; only the slop itself is left out.
            fun past(d: Float) = if (abs(d) > slop) d - slop * Math.signum(d) else 0f
            listener.onDrag(if (horizontal) past(dx) else 0f, if (horizontal) 0f else past(dy), horizontal)
        } else {
            listener.onDrag(event.x - lastX, event.y - lastY, horizontal)
        }
        lastX = event.x
        lastY = event.y
    }

    private fun up(event: MotionEvent) {
        handler.removeCallbacks(hold)
        val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
        if (!cancelled) move(event) // The finger may have travelled since the last step, or without any.
        listener.onPress(event.x, event.y, false)
        if (abandoned) return
        if (carrying) {
            listener.onDrop(cancelled)
        } else if (dragging || caught) {
            tracker?.computeCurrentVelocity(1000, fastest)
            listener.onRelease(tracker?.xVelocity ?: 0f, tracker?.yVelocity ?: 0f, horizontal)
        } else if (!cancelled) {
            listener.onTap(event.x, event.y)
        }
        dragging = false
    }
}

/** Faster than this, a swipe always turns the page, however short it was. */
val FLICK get() = 300f.dp

/** Where a fling at [velocity] px/s would coast to, using the deceleration iOS uses for paging. */
fun project(velocity: Float, rate: Float = .994f): Float = velocity / 1000 * rate / (1 - rate)
