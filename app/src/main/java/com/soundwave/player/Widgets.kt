package com.soundwave.player

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar

fun styleSeek(s: SeekBar) {
    s.progressTintList = ColorStateList.valueOf(Ui.ACCENT)
    s.progressBackgroundTintList = ColorStateList.valueOf(0xFF2A2A44.toInt())
    s.thumbTintList = ColorStateList.valueOf(Color.WHITE)
}

/** Красивый переключатель с плавной анимацией. */
class PillSwitch(ctx: Context) : View(ctx) {
    var on = false
        private set
    var onChange: ((Boolean) -> Unit)? = null

    private var progress = 0f
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val rect = RectF()
    private val argb = ArgbEvaluator()
    private var anim: ValueAnimator? = null

    init {
        isClickable = true
        setOnClickListener {
            val v = !on
            setState(v, true)
            Sfx.play(if (v) Sfx.S.ON else Sfx.S.OFF)
            Ui.buzz(context, 10)
            onChange?.invoke(v)
        }
    }

    fun setState(value: Boolean, animate: Boolean) {
        on = value
        anim?.cancel()
        val target = if (value) 1f else 0f
        if (!animate) {
            progress = target
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(progress, target).apply {
            duration = 200
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(Ui.dp(context, 52), Ui.dp(context, 30))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        trackPaint.color = argb.evaluate(progress, 0xFF2A2A44.toInt(), Ui.ACCENT) as Int
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, h / 2, h / 2, trackPaint)
        val r = h / 2 - h * 0.14f
        val cx = h / 2 + (w - h) * progress
        canvas.drawCircle(cx, h / 2, r, knobPaint)
    }
}

/** Строка "название — значение" и ползунок под ней. */
class LabeledSlider(
    ctx: Context,
    label: String,
    private var minV: Int,
    maxV: Int,
    value: Int,
    private val fmt: (Int) -> String,
    private val onChange: (Int) -> Unit
) : LinearLayout(ctx) {

    private val valueTv = Ui.text(ctx, fmt(value), 13f, Ui.TEXT, true)
    private val seek = SeekBar(ctx)
    private var silent = false
    private var lastTick = 0L

    init {
        orientation = LinearLayout.VERTICAL
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(
            Ui.text(ctx, label, 13f, Ui.MUTED),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(valueTv)
        addView(row)

        styleSeek(seek)
        seek.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 6), Ui.dp(ctx, 8), Ui.dp(ctx, 6))
        seek.max = maxV - minV
        seek.progress = value - minV
        addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + minV
                valueTv.text = fmt(v)
                if (silent || !fromUser) return
                val now = SystemClock.uptimeMillis()
                if (now - lastTick > 45) {
                    lastTick = now
                    Sfx.play(Sfx.S.TICK)
                }
                onChange(v)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    /** Поменять диапазон и значение без вызова onChange. */
    fun set(newMin: Int, newMax: Int, value: Int) {
        silent = true
        minV = newMin
        seek.max = newMax - newMin
        seek.progress = (value - newMin).coerceIn(0, newMax - newMin)
        valueTv.text = fmt(value)
        silent = false
    }
}
