package com.soundwave.player

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.min

/** Кнопка-тапалка. Тапает в своём центре. */
class TriggerView(ctx: Context, var cfg: TriggerCfg, var index: Int) : View(ctx) {

    interface Listener {
        fun onSelect(v: TriggerView)
        fun onDrag(v: TriggerView, dx: Float, dy: Float)
        fun onDragEnd(v: TriggerView)
        fun onPressStart(v: TriggerView)
        fun onPressEnd(v: TriggerView, cancelled: Boolean)
    }

    var listener: Listener? = null
    var wlp: WindowManager.LayoutParams? = null

    var editMode = false
        set(value) {
            field = value
            invalidate()
        }

    var picked = false
        set(value) {
            field = value
            invalidate()
        }

    var active = false
        private set

    var tapX = 0f
    var tapY = 0f
    var pressStartMs = 0L

    private val density = ctx.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val dash = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)

    private var shaderIdle: RadialGradient? = null
    private var shaderActive: RadialGradient? = null
    private var pulseT = 0f
    private var pulseAnim: ValueAnimator? = null

    private var pressDevice = Int.MIN_VALUE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    fun activate(a: Boolean) {
        if (active == a) return
        active = a
        pulseAnim?.cancel()
        pulseAnim = null
        if (a) {
            pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 700
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    pulseT = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pulseAnim?.cancel()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val rb = min(w, h) / 2f * 0.72f
        if (rb <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        shaderIdle = RadialGradient(cx, cy, rb, 0xFFA48CFF.toInt(), 0xFF5B3FE0.toInt(), Shader.TileMode.CLAMP)
        shaderActive = RadialGradient(cx, cy, rb, 0xFF67E8F9.toInt(), 0xFF0891B2.toInt(), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val half = min(w, h) / 2f
        val rb = half * 0.72f

        if (active) {
            val pr = rb + (half - rb) * pulseT
            pulsePaint.color = Ui.ACCENT2
            pulsePaint.alpha = ((1f - pulseT) * 200f).toInt()
            pulsePaint.strokeWidth = 3f * density
            canvas.drawCircle(cx, cy, pr, pulsePaint)
        }

        fill.shader = if (active) shaderActive else shaderIdle
        canvas.drawCircle(cx, cy, rb, fill)

        val hot = picked && editMode
        ring.pathEffect = null
        ring.strokeWidth = (if (hot) 3.5f else 2.5f) * density
        ring.color = if (hot) Color.WHITE else 0xCCFFFFFF.toInt()
        canvas.drawCircle(cx, cy, rb, ring)

        if (editMode) {
            ring.strokeWidth = 1.5f * density
            ring.color = Ui.ACCENT2
            ring.pathEffect = dash
            canvas.drawCircle(cx, cy, half * 0.94f, ring)
            ring.pathEffect = null
        }

        txt.textSize = rb * 0.62f
        val ty = (cy - rb * 0.36f) - (txt.descent() + txt.ascent()) / 2f
        canvas.drawText((index + 1).toString(), cx, ty, txt)

        // точка в центре: сюда прилетают тапы
        canvas.drawCircle(cx, cy, maxOf(2.5f * density, rb * 0.09f), dot)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN) {
            // пока макрос идёт, чужие (наши же) нажатия игнорируем
            if (active && !editMode) return true
            pressDevice = e.deviceId
            downX = e.rawX
            downY = e.rawY
            lastX = e.rawX
            lastY = e.rawY
            moved = false
            pressStartMs = SystemClock.uptimeMillis()
            if (editMode) listener?.onSelect(this) else listener?.onPressStart(this)
            return true
        }
        if (e.deviceId != pressDevice) return true
        when (a) {
            MotionEvent.ACTION_MOVE -> {
                if (editMode) {
                    if (!moved && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) {
                        moved = true
                        listener?.onDrag(this, e.rawX - downX, e.rawY - downY)
                    } else if (moved) {
                        listener?.onDrag(this, e.rawX - lastX, e.rawY - lastY)
                    }
                    lastX = e.rawX
                    lastY = e.rawY
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (editMode) {
                    if (moved) listener?.onDragEnd(this)
                } else {
                    listener?.onPressEnd(this, a == MotionEvent.ACTION_CANCEL)
                }
            }
        }
        return true
    }
}

/** Чёрная кнопка ♪: открывает и закрывает панель. Красная ■ останавливает все тапы. */
class BubbleView(ctx: Context) : View(ctx) {

    var stopMode = false
        set(value) {
            field = value
            invalidate()
        }

    var panelOpen = false
        set(value) {
            field = value
            invalidate()
        }

    var onTap: (() -> Unit)? = null
    var onDrag: ((Float, Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    private val density = ctx.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val rectF = RectF()

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f - 3f * density
        canvas.drawCircle(cx, cy, r, fill)
        ring.strokeWidth = 2.5f * density
        ring.color = when {
            stopMode -> Ui.BAD
            panelOpen -> Ui.ACCENT2
            else -> Ui.ACCENT
        }
        canvas.drawCircle(cx, cy, r, ring)
        if (stopMode) {
            val s = r * 0.42f
            rectF.set(cx - s, cy - s, cx + s, cy + s)
            canvas.drawRoundRect(rectF, s * 0.25f, s * 0.25f, white)
        } else {
            txt.textSize = r * 1.15f
            canvas.drawText("♪", cx, cy - (txt.descent() + txt.ascent()) / 2f, txt)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                lastX = e.rawX
                lastY = e.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) {
                    dragging = true
                    onDrag?.invoke(e.rawX - downX, e.rawY - downY)
                } else if (dragging) {
                    onDrag?.invoke(e.rawX - lastX, e.rawY - lastY)
                }
                lastX = e.rawX
                lastY = e.rawY
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) onDragEnd?.invoke() else onTap?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) onDragEnd?.invoke()
            }
        }
        return true
    }
}
