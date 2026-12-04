package com.soundwave.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView

const val K_SIZE = 0
const val K_ALPHA = 1
const val K_SPEED = 2
const val K_MODE = 3

interface PanelHost {
    fun all(): List<TriggerCfg>
    fun selected(): TriggerCfg
    fun inEditMode(): Boolean
    fun switchMode(edit: Boolean)
    fun select(id: Int)
    fun addTrigger()
    fun deleteSelected()
    fun changed(kind: Int)
    fun stopEverything()
    fun closePanel()
    fun dragPanel(dx: Float, dy: Float)
    fun dragPanelEnd()
    fun panelContentChanged()
}

class PanelView(ctx: Context, private val host: PanelHost) : LinearLayout(ctx) {

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private var scroll: ScrollView? = null
    private var dragX = 0f
    private var dragY = 0f

    init {
        orientation = LinearLayout.VERTICAL
        background = Ui.rect(ctx, 0xF2121222.toInt(), 24f, Ui.STROKE, 1f)
    }

    private fun dp(v: Int): Int = Ui.dp(context, v)

    private fun lp(top: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(MATCH, WRAP)
        p.topMargin = dp(top)
        return p
    }

    private fun label(s: String): View {
        val t = Ui.text(context, s, 11f, Ui.MUTED, true)
        t.letterSpacing = 0.08f
        return t
    }

    fun rebuild() {
        val oldScroll = scroll?.scrollY ?: 0
        removeAllViews()
        addView(buildHeader(), LinearLayout.LayoutParams(MATCH, WRAP))
        val sv = ScrollView(context)
        sv.isVerticalScrollBarEnabled = false
        sv.overScrollMode = View.OVER_SCROLL_NEVER
        sv.addView(buildBody(), ViewGroup.LayoutParams(MATCH, WRAP))
        addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        scroll = sv
        sv.post { sv.scrollTo(0, oldScroll) }
        host.panelContentChanged()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildHeader(): View {
        val c = context
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(12), dp(10), dp(8))
        row.addView(Ui.text(c, "♪  Панель", 17f, Ui.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(Ui.text(c, "тяни за заголовок", 11f, Ui.MUTED), LinearLayout.LayoutParams(WRAP, WRAP).also {
            it.rightMargin = dp(10)
        })
        val close = Ui.text(c, "✕", 16f, Ui.TEXT, true)
        close.gravity = Gravity.CENTER
        close.background = Ui.rect(c, Ui.CARD2, 18f)
        Ui.pressFx(close)
        close.setOnClickListener { host.closePanel() }
        row.addView(close, LinearLayout.LayoutParams(dp(36), dp(36)))

        row.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragX = e.rawX
                    dragY = e.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    host.dragPanel(e.rawX - dragX, e.rawY - dragY)
                    dragX = e.rawX
                    dragY = e.rawY
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    host.dragPanelEnd()
                    true
                }
                else -> false
            }
        }
        return row
    }

    private fun buildBody(): View {
        val c = context
        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(4), dp(16), dp(16))

        val edit = host.inEditMode()
        col.addView(segmented(listOf("ИГРА", "РАССТАНОВКА"), if (edit) 1 else 0) { host.switchMode(it == 1) }, lp(0))
        col.addView(
            Ui.text(
                c,
                if (edit) "Двигай кнопки пальцем. Нажми на кнопку, чтобы настроить её."
                else "Зажми кнопку: она тапает там, где стоит.",
                12f, Ui.MUTED
            ), lp(8)
        )

        col.addView(label("КНОПКИ"), lp(16))
        col.addView(chips(), lp(8))

        val cfg = host.selected()

        col.addView(
            LabeledSlider(c, "Размер", Prefs.MIN_SIZE, Prefs.MAX_SIZE, cfg.sizeDp, { "$it dp" }) {
                cfg.sizeDp = it
                host.changed(K_SIZE)
            }, lp(14)
        )

        col.addView(
            LabeledSlider(
                c, "Прозрачность", 100 - Prefs.MAX_ALPHA, 100 - Prefs.MIN_ALPHA, 100 - cfg.alphaPct, { "$it%" }
            ) {
                cfg.alphaPct = 100 - it
                host.changed(K_ALPHA)
            }, lp(10)
        )

        col.addView(label("СКОРОСТЬ"), lp(14))
        col.addView(segmented(listOf("КПС", "МС"), if (cfg.useMs) 1 else 0) {
            cfg.useMs = it == 1
            host.changed(K_SPEED)
            rebuild()
        }, lp(8))
        if (cfg.useMs) {
            col.addView(
                LabeledSlider(
                    c, "Интервал", Prefs.MIN_MS, Prefs.MAX_MS, cfg.ms,
                    { v -> "$v мс  ≈ " + "%.1f".format(1000f / v) + " кпс" }
                ) {
                    cfg.ms = it
                    host.changed(K_SPEED)
                }, lp(8)
            )
        } else {
            col.addView(
                LabeledSlider(c, "Скорость", 1, Prefs.MAX_CPS, cfg.cps, { "$it кпс" }) {
                    cfg.cps = it
                    host.changed(K_SPEED)
                }, lp(8)
            )
        }

        col.addView(label("РЕЖИМ КНОПКИ"), lp(14))
        col.addView(segmented(listOf("Удержание", "Переключатель"), if (cfg.toggleMode) 1 else 0) {
            cfg.toggleMode = it == 1
            host.changed(K_MODE)
            rebuild()
        }, lp(8))
        col.addView(
            Ui.text(
                c,
                if (cfg.toggleMode) "Нажал: тапает. Остановить: красная кнопка ■."
                else "Держишь палец: тапает. Отпустил: стоп.",
                12f, Ui.MUTED
            ), lp(6)
        )

        if (host.all().size > 1) {
            val n = host.all().indexOfFirst { it.id == cfg.id } + 1
            val del = Ui.button(c, "Удалить кнопку $n", false) { host.deleteSelected() }
            del.setTextColor(Ui.BAD)
            col.addView(del, lp(16))
        }

        val stop = Ui.text(c, "■  СТОП ВСЁ", 15f, Color.WHITE, true)
        stop.gravity = Gravity.CENTER
        stop.setPadding(dp(18), dp(13), dp(18), dp(13))
        stop.background = Ui.grad(c, Ui.BAD, 0xFFF97316.toInt(), 14f)
        Ui.pressFx(stop)
        stop.setOnClickListener { host.stopEverything() }
        col.addView(stop, lp(12))

        return col
    }

    private fun chips(): View {
        val c = context
        val hs = HorizontalScrollView(c)
        hs.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        val list = host.all()
        val selId = host.selected().id
        for (i in list.indices) {
            val cfg = list[i]
            val sel = cfg.id == selId
            val chip = Ui.text(c, (i + 1).toString(), 15f, if (sel) Color.WHITE else Ui.TEXT, true)
            chip.gravity = Gravity.CENTER
            chip.background = if (sel) Ui.grad(c, Ui.ACCENT, Ui.ACCENT2, 20f, GradientDrawable.Orientation.TL_BR)
            else Ui.rect(c, Ui.CARD2, 20f, Ui.STROKE, 1f)
            Ui.pressFx(chip)
            chip.setOnClickListener {
                Sfx.play(Sfx.S.CLICK)
                host.select(cfg.id)
            }
            val p = LinearLayout.LayoutParams(dp(40), dp(40))
            p.rightMargin = dp(8)
            row.addView(chip, p)
        }
        val plus = Ui.text(c, "+", 20f, Ui.ACCENT2, true)
        plus.gravity = Gravity.CENTER
        plus.background = Ui.rect(c, Ui.CARD2, 20f, Ui.ACCENT2, 1f)
        Ui.pressFx(plus)
        plus.setOnClickListener {
            Sfx.play(Sfx.S.CLICK)
            host.addTrigger()
        }
        row.addView(plus, LinearLayout.LayoutParams(dp(40), dp(40)))
        hs.addView(row)
        return hs
    }

    private fun segmented(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val c = context
        val box = LinearLayout(c)
        box.orientation = LinearLayout.HORIZONTAL
        box.background = Ui.rect(c, Ui.CARD2, 14f, Ui.STROKE, 1f)
        box.setPadding(dp(3), dp(3), dp(3), dp(3))
        for (i in labels.indices) {
            val t = Ui.text(c, labels[i], 13f, if (i == selected) Color.WHITE else Ui.MUTED, true)
            t.gravity = Gravity.CENTER
            t.setPadding(dp(8), dp(10), dp(8), dp(10))
            if (i == selected) t.background = Ui.grad(c, Ui.ACCENT, 0xFF5B8CFF.toInt(), 11f)
            t.setOnClickListener {
                if (i != selected) {
                    Sfx.play(Sfx.S.CLICK)
                    Ui.buzz(c, 8)
                    onPick(i)
                }
            }
            box.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        return box
    }
}
