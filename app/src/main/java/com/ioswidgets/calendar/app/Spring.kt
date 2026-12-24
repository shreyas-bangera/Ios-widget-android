package com.ioswidgets.calendar.app

import android.animation.ValueAnimator
import android.os.Build
import android.view.Choreographer
import kotlin.math.PI
import kotlin.math.abs

/**
 * A value on a spring. Unlike a timed animation it can be retargeted or grabbed mid-flight and
 * keeps its velocity, which is what makes gestures feel continuous.
 *
 * [response] is roughly the seconds it takes to arrive; [damping] below 1 overshoots.
 */
class Spring(
    start: Float = 0f,
    private val epsilon: Float = .001f,
    var response: Float = .38f,
    var damping: Float = 1f,
    private val onChange: (Float) -> Unit,
) {
    var value = start
        private set
    var target = start
        private set
    var velocity = 0f
        private set
    var running = false
        private set
    private var last = 0L
    private var onEnd: (() -> Unit)? = null

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!running) return
            val elapsed = if (last == 0L) 1f / 120 else ((now - last) / 1e9f).coerceIn(0f, .064f)
            last = now
            step(elapsed / pace())
            if (abs(value - target) < epsilon && abs(velocity) < epsilon * 20) {
                value = target
                velocity = 0f
                running = false
                onChange(value)
                finish()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
                onChange(value)
            }
        }
    }

    /** The system's animation speed setting, which only the framework's own animators apply by themselves. */
    private fun pace() = if (Build.VERSION.SDK_INT >= 33) ValueAnimator.getDurationScale().coerceAtLeast(.1f) else 1f

    private fun step(elapsed: Float) {
        val omega = (2 * PI / response).toFloat()
        var left = elapsed
        while (left > 0) {
            val dt = minOf(left, .002f)
            velocity += (omega * omega * (target - value) - 2 * damping * omega * velocity) * dt
            value += velocity * dt
            left -= dt
        }
    }

    fun animateTo(target: Float, velocity: Float = this.velocity, onEnd: (() -> Unit)? = null) {
        this.target = target
        this.velocity = velocity
        this.onEnd = onEnd
        if (!ValueAnimator.areAnimatorsEnabled()) { // "Remove animations" is on.
            snapTo(target)
            finish()
            return
        }
        if (!running) {
            running = true
            last = 0L
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    fun snapTo(value: Float) {
        stop()
        this.value = value
        target = value
        onChange(value)
    }

    fun stop() {
        running = false
        velocity = 0f
        Choreographer.getInstance().removeFrameCallback(frame)
    }

    private fun finish() {
        val done = onEnd
        onEnd = null
        done?.invoke()
    }
}
