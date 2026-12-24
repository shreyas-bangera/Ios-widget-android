package com.ioswidgets.calendar.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/** Holds the screens and lets [GlassView]s above it show a blurred copy of what is behind them. */
class Backdrop(context: Context) : FrameLayout(context) {
    private val node = if (Build.VERSION.SDK_INT >= 31) RenderNode("backdrop") else null
    private val fill = Ui.colors.background

    /** Recorded once: later changes inside the children reach every user of the node by themselves. */
    val content: RenderNode? get() = if (Build.VERSION.SDK_INT >= 31) node?.takeIf { it.hasDisplayList() } else null

    /** True while one screen is turning into another and neither should take touches. */
    var busy: () -> Boolean = { false }

    override fun onInterceptTouchEvent(event: MotionEvent) = busy()

    override fun dispatchDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT < 31 || node == null || !canvas.isHardwareAccelerated) {
            canvas.drawColor(fill)
            super.dispatchDraw(canvas)
            return
        }
        node.setPosition(0, 0, width, height)
        val recording = node.beginRecording()
        recording.drawColor(fill)
        super.dispatchDraw(recording)
        node.endRecording()
        canvas.drawRenderNode(node)
    }
}

/**
 * A pane of glass: blurred backdrop, light bent at the rim, tint and a bright edge. Phones older
 * than Android 12, or a null [source], get a plain translucent fill.
 */
open class GlassView(context: Context, private val source: Backdrop?, private val radius: Float = 22f) :
    FrameLayout(context) {
    private val node = if (Build.VERSION.SDK_INT >= 31 && source != null) RenderNode("glass") else null
    private val tint = Ui.fill(Ui.colors.glass)
    private val solid = Ui.fill(Ui.colors.glassSolid)
    private val edge = Ui.stroke(Ui.colors.glassEdge, .8f)
    private val mine = IntArray(2)
    private val theirs = IntArray(2)

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, corner())
        }
        if (!Ui.colors.dark && source != null) { // Inside a sheet the edge alone is enough.
            elevation = 10f.dp
            if (Build.VERSION.SDK_INT >= 28) {
                outlineSpotShadowColor = 0x50000000
                outlineAmbientShadowColor = 0x30000000
            }
        }
    }

    private fun corner() = minOf(radius.dp, height / 2f, width / 2f)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
        if (Build.VERSION.SDK_INT >= 31 && node != null && w > 0 && h > 0) node.setRenderEffect(glass(w, h))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val backdrop = source?.content
        if (Build.VERSION.SDK_INT >= 31 && node != null && backdrop != null && canvas.isHardwareAccelerated) {
            getLocationInWindow(mine)
            source!!.getLocationInWindow(theirs)
            node.setPosition(0, 0, width, height)
            val recording = node.beginRecording()
            recording.translate((theirs[0] - mine[0]).toFloat(), (theirs[1] - mine[1]).toFloat())
            recording.drawRenderNode(backdrop)
            node.endRecording()
            canvas.drawRenderNode(node)
            canvas.drawRect(0f, 0f, w, h, tint)
        } else {
            canvas.drawRoundRect(0f, 0f, w, h, corner(), corner(), solid)
        }
        val inset = edge.strokeWidth / 2
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, corner(), corner(), edge)
    }

    private fun glass(w: Int, h: Int): RenderEffect? {
        if (Build.VERSION.SDK_INT < 31) return null
        val blur = RenderEffect.createBlurEffect(9f.dp, 9f.dp, Shader.TileMode.CLAMP)
        if (Build.VERSION.SDK_INT < 33) return blur
        return try {
            val lens = RuntimeShader(LENS)
            lens.setFloatUniform("size", w.toFloat(), h.toFloat())
            lens.setFloatUniform("radius", corner())
            lens.setFloatUniform("rim", 14f.dp)
            RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(lens, "content"), blur)
        } catch (_: RuntimeException) {
            blur // A driver that rejects the shader still gets frosted glass.
        }
    }

    private companion object {
        /** Bends the backdrop inwards near the rim, as a rounded edge of real glass would. */
        const val LENS = """
            uniform shader content;
            uniform float2 size;
            uniform float radius;
            uniform float rim;

            float edge(float2 p) {
                float2 q = abs(p - size * 0.5) - size * 0.5 + radius;
                return radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
            }

            half4 main(float2 p) {
                float depth = clamp(edge(p) / rim, 0.0, 1.0);
                float bend = (1.0 - depth) * (1.0 - depth);
                float2 toCentre = (size * 0.5 - p) / max(size.x, size.y);
                half4 color = content.eval(p + toCentre * bend * rim * 2.5);
                return half4(color.rgb * (1.0 + 0.18 * half(bend)), color.a);
            }
        """
    }
}
