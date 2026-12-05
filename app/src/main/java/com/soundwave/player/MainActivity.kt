package com.soundwave.player

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {

    private class Track(val title: String, val artist: String, val sec: Int)

    private val tracks = listOf(
        Track("Midnight Drive", "Neon Waves", 204),
        Track("Glass Ocean", "Lunar Echo", 187),
        Track("Afterglow", "Violet Hours", 231),
        Track("Paper Planes", "Soft Static", 176),
        Track("City Lights Fade", "Neon Waves", 219)
    )

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private val ui = Handler(Looper.getMainLooper())

    private var playing = false
    private var track = 0
    private var pos = 0
    private var liked = false

    private lateinit var titleTv: TextView
    private lateinit var artistTv: TextView
    private lateinit var seek: SeekBar
    private lateinit var curTv: TextView
    private lateinit var totTv: TextView
    private lateinit var playBtn: TextView
    private lateinit var heart: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var vinyl: FrameLayout
    private var spin: ObjectAnimator? = null

    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            pos++
            if (pos >= tracks[track].sec) {
                selectTrack((track + 1) % tracks.size)
            } else {
                refreshProgress()
            }
            ui.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sfx.init(this)
        ShizukuBridge.init(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        if (savedInstanceState != null) {
            track = savedInstanceState.getInt("t", 0).coerceIn(0, tracks.size - 1)
            pos = savedInstanceState.getInt("p", 0)
            playing = savedInstanceState.getBoolean("pl", false)
            liked = savedInstanceState.getBoolean("lk", false)
        }

        setContentView(buildUi())
        heart.text = if (liked) "♥" else "♡"
        heart.setTextColor(if (liked) Ui.BAD else Ui.TEXT)
        refreshAll()
        spin?.start()
        setPlaying(playing)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("t", track)
        outState.putInt("p", pos)
        outState.putBoolean("pl", playing)
        outState.putBoolean("lk", liked)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    override fun onResume() {
        super.onResume()
        if (playing) {
            ui.removeCallbacks(tick)
            ui.postDelayed(tick, 1000L)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        spin?.cancel()
        ui.removeCallbacksAndMessages(null)
    }

    private fun lp(w: Int, h: Int, topDp: Int = 0, leftDp: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h)
        p.topMargin = Ui.dp(this, topDp)
        p.leftMargin = Ui.dp(this, leftDp)
        return p
    }

    private fun fmt(s: Int): String = "%d:%02d".format(s / 60, s % 60)

    private fun buildUi(): View {
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.background = Ui.grad(this, Ui.BG, 0xFF1A1030.toInt(), 0f, GradientDrawable.Orientation.TOP_BOTTOM)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        val pad = Ui.dp(this, 20)
        col.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 28))
        scroll.addView(col)

        // верхняя строка + сердечко (секретная кнопка)
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(Ui.text(this, "СЕЙЧАС ИГРАЕТ", 12f, Ui.MUTED, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        heart = Ui.text(this, "♡", 28f, Ui.TEXT)
        heart.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4))
        heart.setOnClickListener {
            liked = !liked
            heart.text = if (liked) "♥" else "♡"
            heart.setTextColor(if (liked) Ui.BAD else Ui.TEXT)
            Sfx.play(Sfx.S.CLICK)
            heart.animate().scaleX(1.35f).scaleY(1.35f).setDuration(110).withEndAction {
                heart.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }.start()
        }
        heart.setOnLongClickListener {
            showPin()
            true
        }
        bar.addView(heart)
        col.addView(bar, lp(MATCH, WRAP))

        // пластинка
        val size = Ui.dp(this, 232)
        vinyl = FrameLayout(this)
        val disc = View(this)
        val g = GradientDrawable()
        g.setShape(GradientDrawable.OVAL)
        g.setGradientType(GradientDrawable.SWEEP_GRADIENT)
        g.setColors(intArrayOf(Ui.ACCENT, Ui.ACCENT2, 0xFF1B1B30.toInt(), Ui.ACCENT, Ui.ACCENT2, 0xFF1B1B30.toInt(), Ui.ACCENT))
        disc.background = g
        vinyl.addView(disc, FrameLayout.LayoutParams(MATCH, MATCH))
        val holeSize = Ui.dp(this, 78)
        val hole = View(this)
        val hg = GradientDrawable()
        hg.setShape(GradientDrawable.OVAL)
        hg.setColor(Ui.BG)
        hole.background = hg
        vinyl.addView(hole, FrameLayout.LayoutParams(holeSize, holeSize, Gravity.CENTER))
        val note = Ui.text(this, "♪", 30f, Ui.TEXT, true)
        note.gravity = Gravity.CENTER
        vinyl.addView(note, FrameLayout.LayoutParams(holeSize, holeSize, Gravity.CENTER))
        col.addView(vinyl, lp(size, size, 22).also { it.bottomMargin = Ui.dp(this, 22) })

        spin = ObjectAnimator.ofFloat(vinyl, View.ROTATION, 0f, 360f).apply {
            duration = 14000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }

        // название
        titleTv = Ui.text(this, "", 22f, Ui.TEXT, true)
        titleTv.gravity = Gravity.CENTER
        artistTv = Ui.text(this, "", 14f, Ui.MUTED)
        artistTv.gravity = Gravity.CENTER
        col.addView(titleTv, lp(MATCH, WRAP))
        col.addView(artistTv, lp(MATCH, WRAP, 4))

        // прогресс
        seek = SeekBar(this)
        styleSeek(seek)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) {
                    pos = p
                    curTv.text = fmt(p)
                }
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        col.addView(seek, lp(MATCH, WRAP, 18))
        val times = LinearLayout(this)
        times.orientation = LinearLayout.HORIZONTAL
        curTv = Ui.text(this, "0:00", 12f, Ui.MUTED)
        totTv = Ui.text(this, "0:00", 12f, Ui.MUTED)
        times.addView(curTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        times.addView(totTv)
        times.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0)
        col.addView(times, lp(MATCH, WRAP))

        // кнопки управления
        val ctr = LinearLayout(this)
        ctr.orientation = LinearLayout.HORIZONTAL
        ctr.gravity = Gravity.CENTER
        val prev = Ui.text(this, "◄◄", 20f, Ui.TEXT, true)
        val next = Ui.text(this, "►►", 20f, Ui.TEXT, true)
        for (b in listOf(prev, next)) {
            b.gravity = Gravity.CENTER
            b.background = Ui.rect(this, Ui.CARD2, 30f, Ui.STROKE, 1f)
            Ui.pressFx(b)
        }
        prev.setOnClickListener {
            Sfx.play(Sfx.S.CLICK)
            Ui.buzz(this, 8)
            selectTrack((track - 1 + tracks.size) % tracks.size)
        }
        next.setOnClickListener {
            Sfx.play(Sfx.S.CLICK)
            Ui.buzz(this, 8)
            selectTrack((track + 1) % tracks.size)
        }
        playBtn = Ui.text(this, "►", 28f, Color.WHITE, true)
        playBtn.gravity = Gravity.CENTER
        val pg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.ACCENT, Ui.ACCENT2))
        pg.setShape(GradientDrawable.OVAL)
        playBtn.background = pg
        Ui.pressFx(playBtn)
        playBtn.setOnClickListener {
            Sfx.play(if (playing) Sfx.S.OFF else Sfx.S.ON)
            Ui.buzz(this, 12)
            setPlaying(!playing)
        }
        ctr.addView(prev, lp(Ui.dp(this, 60), Ui.dp(this, 60)))
        ctr.addView(playBtn, lp(Ui.dp(this, 76), Ui.dp(this, 76), 0, 18))
        ctr.addView(next, lp(Ui.dp(this, 60), Ui.dp(this, 60), 0, 18))
        col.addView(ctr, lp(MATCH, WRAP, 16))

        // плейлист
        val listCard = Ui.card(this)
        listCard.addView(Ui.text(this, "ПЛЕЙЛИСТ", 12f, Ui.MUTED, true))
        listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL
        listCard.addView(listBox, lp(MATCH, WRAP, 8))
        col.addView(listCard, lp(MATCH, WRAP, 24))

        return scroll
    }

    private fun refreshAll() {
        val t = tracks[track]
        titleTv.text = t.title
        artistTv.text = t.artist
        totTv.text = fmt(t.sec)
        seek.max = t.sec
        pos = pos.coerceIn(0, t.sec)
        refreshProgress()
        rebuildList()
    }

    private fun refreshProgress() {
        seek.progress = pos
        curTv.text = fmt(pos)
    }

    private fun selectTrack(i: Int) {
        track = i
        pos = 0
        refreshAll()
    }

    private fun setPlaying(v: Boolean) {
        playing = v
        playBtn.text = if (v) "❚❚" else "►"
        ui.removeCallbacks(tick)
        if (v) ui.postDelayed(tick, 1000L)
        val sp = spin
        if (sp != null) {
            if (v) sp.resume() else sp.pause()
        }
    }

    private fun rebuildList() {
        listBox.removeAllViews()
        for (i in tracks.indices) {
            val t = tracks[i]
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val p = Ui.dp(this, 12)
            row.setPadding(p, p, p, p)
            if (i == track) row.background = Ui.rect(this, 0x337C5CFF, 14f)
            row.addView(Ui.text(this, (i + 1).toString(), 14f, if (i == track) Ui.ACCENT2 else Ui.MUTED, true), LinearLayout.LayoutParams(Ui.dp(this, 28), WRAP))
            val info = LinearLayout(this)
            info.orientation = LinearLayout.VERTICAL
            info.addView(Ui.text(this, t.title, 15f, Ui.TEXT, true))
            info.addView(Ui.text(this, t.artist, 12f, Ui.MUTED))
            row.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(Ui.text(this, fmt(t.sec), 12f, Ui.MUTED))
            row.setOnClickListener {
                Sfx.play(Sfx.S.CLICK)
                selectTrack(i)
                setPlaying(true)
            }
            Ui.pressFx(row)
            listBox.addView(row, lp(MATCH, WRAP, 2))
        }
    }

    // ---------- ввод кода-ключа ----------

    private fun showPin() {
        val code = Prefs.secretCode(this)
        Sfx.play(Sfx.S.OPEN)
        Ui.buzz(this, 25)

        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val entered = StringBuilder()

        val card = Ui.card(this)
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.background = Ui.rect(this, Ui.CARD, 26f, Ui.STROKE, 1f)
        val title = Ui.text(this, "Введите код", 18f, Ui.TEXT, true)
        title.gravity = Gravity.CENTER
        card.addView(title, lp(MATCH, WRAP))
        val dots = Ui.text(this, "", 28f, Ui.TEXT)
        dots.gravity = Gravity.CENTER
        card.addView(dots, lp(MATCH, WRAP, 12).also { it.bottomMargin = Ui.dp(this, 14) })

        fun updateDots() {
            dots.text = (0 until code.length).joinToString("  ") { if (it < entered.length) "●" else "○" }
            dots.setTextColor(Ui.TEXT)
        }

        fun check() {
            if (entered.toString() == code) {
                Sfx.play(Sfx.S.SUCCESS)
                Ui.buzz(this, 30)
                dlg.dismiss()
                startActivity(Intent(this, ControlActivity::class.java))
            } else {
                Sfx.play(Sfx.S.ERROR)
                Ui.buzz(this, 60)
                dots.setTextColor(Ui.BAD)
                ObjectAnimator.ofFloat(dots, View.TRANSLATION_X, 0f, -22f, 22f, -16f, 16f, -8f, 8f, 0f)
                    .setDuration(360).start()
                ui.postDelayed({
                    entered.setLength(0)
                    updateDots()
                }, 380L)
            }
        }

        fun press(k: String) {
            if (k == "✕") {
                Sfx.play(Sfx.S.CLOSE)
                dlg.dismiss()
                return
            }
            if (k == "⌫") {
                if (entered.isNotEmpty()) entered.deleteCharAt(entered.length - 1)
            } else if (entered.length < code.length) {
                entered.append(k)
            }
            updateDots()
            if (entered.length == code.length) check()
        }

        updateDots()

        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("⌫", "0", "✕")
        )
        val keySize = Ui.dp(this, 66)
        val m = Ui.dp(this, 6)
        for (r in rows) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER
            for (k in r) {
                val key = Ui.text(this, k, 22f, Ui.TEXT, true)
                key.gravity = Gravity.CENTER
                key.background = Ui.rect(this, Ui.CARD2, 33f, Ui.STROKE, 1f)
                Ui.pressFx(key)
                key.setOnClickListener {
                    Sfx.play(Sfx.S.CLICK)
                    Ui.buzz(this, 8)
                    press(k)
                }
                val kp = LinearLayout.LayoutParams(keySize, keySize)
                kp.setMargins(m, m, m, m)
                row.addView(key, kp)
            }
            card.addView(row, lp(WRAP, WRAP))
        }

        dlg.setContentView(card)
        val w = dlg.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(Ui.dp(this, 320), WRAP)
            w.setDimAmount(0.7f)
        }
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        dlg.show()
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
    }
}
