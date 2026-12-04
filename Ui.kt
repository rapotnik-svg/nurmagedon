package com.soundwave.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Палитра и мелкие помощники для интерфейса, который строится кодом. */
object Ui {
    val BG = 0xFF0B0B12.toInt()
    val CARD = 0xFF161625.toInt()
    val CARD2 = 0xFF1F1F36.toInt()
    val ACCENT = 0xFF7C5CFF.toInt()
    val ACCENT2 = 0xFF22D3EE.toInt()
    val TEXT = 0xFFF2F2FA.toInt()
    val MUTED = 0xFF8C8CA8.toInt()
    val OK = 0xFF34D399.toInt()
    val BAD = 0xFFFB7185.toInt()
    val STROKE = 0x33FFFFFF

    fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    fun dp(c: Context, v: Int): Int = dp(c, v.toFloat())

    fun rect(c: Context, color: Int, radiusDp: Float, strokeColor: Int = 0, strokeDp: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, radiusDp).toFloat()
            setColor(color)
            if (strokeDp > 0f) setStroke(dp(c, strokeDp), strokeColor)
        }

    fun grad(
        c: Context,
        c1: Int,
        c2: Int,
        radiusDp: Float,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.LEFT_RIGHT
    ): GradientDrawable =
        GradientDrawable(orientation, intArrayOf(c1, c2)).apply {
            cornerRadius = dp(c, radiusDp).toFloat()
        }

    fun text(c: Context, s: String, size: Float = 14f, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun card(c: Context): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = rect(c, CARD, 20f, STROKE, 1f)
            val p = dp(c, 16)
            setPadding(p, p, p, p)
        }

    /** Лёгкое "утапливание" при нажатии. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressFx(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
    }

    fun buzz(c: Context, ms: Long = 10) {
        if (!Prefs.vibro(c)) return
        try {
            val v = c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) {
        }
    }

    fun button(c: Context, label: String, primary: Boolean = true, onClick: () -> Unit): TextView {
        val b = text(c, label, 15f, if (primary) Color.WHITE else TEXT, true)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(c, 18), dp(c, 12), dp(c, 18), dp(c, 12))
        b.background = if (primary) grad(c, ACCENT, 0xFF5B8CFF.toInt(), 14f)
        else rect(c, CARD2, 14f, STROKE, 1f)
        pressFx(b)
        b.setOnClickListener {
            Sfx.play(Sfx.S.CLICK)
            buzz(c, 8)
            onClick()
        }
        return b
    }
}
