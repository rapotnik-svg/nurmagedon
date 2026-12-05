package com.soundwave.player

import android.animation.ValueAnimator
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.roundToInt

/** Чёрная кнопка ♪ и окно панели. */
abstract class OverlayUiBase : OverlayBase(), PanelHost {

    protected var bubble: BubbleView? = null
    protected lateinit var bubbleLp: WindowManager.LayoutParams
    protected var bubbleX = 0.06f
    protected var bubbleY = 0.30f

    protected var panel: PanelView? = null
    protected var panelLp: WindowManager.LayoutParams? = null
    protected var panelOpen = false
    protected var panelAttached = false
    protected var panelXFrac = 0.5f
    protected var panelTop = 0.06f

    protected abstract fun onBubbleTap()
    protected abstract fun scheduleSave()

    // ---------- чёрная кнопка ♪ ----------

    protected fun createBubble() {
        val b = BubbleView(this)
        val sz = dp(52)
        val lp = baseParams(sz, sz)
        lp.alpha = 0.92f
        bubbleLp = lp
        bubble = b
        placeBubble()
        b.onTap = { onBubbleTap() }
        b.onDrag = { dx, dy -> moveBubble(dx, dy) }
        b.onDragEnd = { snapBubble() }
        try {
            wm.addView(b, lp)
        } catch (_: Exception) {
        }
    }

    protected fun placeBubble() {
        val sz = bubbleLp.width
        bubbleLp.x = (bubbleX * scrW - sz / 2f).toInt().coerceIn(0, maxOf(0, scrW - sz))
        bubbleLp.y = (bubbleY * scrH - sz / 2f).toInt().coerceIn(0, maxOf(0, scrH - sz))
    }

    protected fun applyBubble() {
        placeBubble()
        val b = bubble ?: return
        safeUpdate(b, bubbleLp)
    }

    private fun moveBubble(dx: Float, dy: Float) {
        val b = bubble ?: return
        val sz = bubbleLp.width
        bubbleLp.x = (bubbleLp.x + dx.roundToInt()).coerceIn(0, maxOf(0, scrW - sz))
        bubbleLp.y = (bubbleLp.y + dy.roundToInt()).coerceIn(0, maxOf(0, scrH - sz))
        bubbleX = (bubbleLp.x + sz / 2f) / scrW
        bubbleY = (bubbleLp.y + sz / 2f) / scrH
        safeUpdate(b, bubbleLp)
    }

    private fun snapBubble() {
        val sz = bubbleLp.width
        val margin = dp(4)
        val target = if (bubbleLp.x + sz / 2 < scrW / 2) margin else scrW - sz - margin
        bubbleX = (target + sz / 2f) / scrW
        scheduleSave()
        ValueAnimator.ofInt(bubbleLp.x, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                bubbleLp.x = it.animatedValue as Int
                val b = bubble
                if (b != null) safeUpdate(b, bubbleLp)
            }
            start()
        }
    }

    protected fun bringOverlaysToFront() {
        val b = bubble
        if (b != null) {
            try {
                wm.removeView(b)
            } catch (_: Exception) {
            }
            try {
                wm.addView(b, bubbleLp)
            } catch (_: Exception) {
            }
        }
        val p = panel
        val plp = panelLp
        if (panelAttached && p != null && plp != null) {
            try {
                wm.removeView(p)
            } catch (_: Exception) {
            }
            try {
                wm.addView(p, plp)
            } catch (_: Exception) {
            }
        }
    }

    // ---------- панель ----------

    protected fun openPanel() {
        if (panelOpen) return
        panelOpen = true
        Sfx.play(Sfx.S.OPEN)
        Ui.buzz(this, 15)
        val lp = panelLp ?: baseParams(dp(330), WindowManager.LayoutParams.WRAP_CONTENT).also { panelLp = it }
        val p = panel ?: PanelView(this, this).also { panel = it }
        p.rebuild()
        fitPanel()
        if (!panelAttached) {
            try {
                wm.addView(p, lp)
                panelAttached = true
            } catch (_: Exception) {
            }
        }
        p.alpha = 0f
        p.scaleX = 0.92f
        p.scaleY = 0.92f
        p.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
        bubble?.panelOpen = true
    }

    protected fun detachPanel() {
        val p = panel ?: return
        if (panelAttached) {
            try {
                wm.removeView(p)
            } catch (_: Exception) {
            }
            panelAttached = false
        }
    }

    protected fun fitPanel() {
        val p = panel ?: return
        val lp = panelLp ?: return
        if (scrW == 0 || scrH == 0) return
        val w = minOf(dp(330), (scrW * 0.94f).toInt())
        val maxH = (scrH * 0.92f).toInt()
        p.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val h = minOf(p.measuredHeight, maxH)
        lp.width = w
        lp.height = h
        lp.x = (panelXFrac * scrW - w / 2f).toInt().coerceIn(0, maxOf(0, scrW - w))
        lp.y = (panelTop * scrH).toInt().coerceIn(0, maxOf(0, scrH - h))
        if (panelAttached) safeUpdate(p, lp)
    }

    override fun closePanel() {
        if (!panelOpen) return
        panelOpen = false
        Sfx.play(Sfx.S.CLOSE)
        Ui.buzz(this, 10)
        bubble?.panelOpen = false
        val p = panel ?: return
        p.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(160)
            .withEndAction { if (!panelOpen) detachPanel() }.start()
    }

    override fun dragPanel(dx: Float, dy: Float) {
        val lp = panelLp ?: return
        val p = panel ?: return
        lp.x = (lp.x + dx.roundToInt()).coerceIn(0, maxOf(0, scrW - lp.width))
        lp.y = (lp.y + dy.roundToInt()).coerceIn(0, maxOf(0, scrH - lp.height))
        panelXFrac = (lp.x + lp.width / 2f) / scrW
        panelTop = lp.y.toFloat() / scrH
        safeUpdate(p, lp)
    }

    override fun dragPanelEnd() {}

    override fun panelContentChanged() {
        fitPanel()
    }
}
