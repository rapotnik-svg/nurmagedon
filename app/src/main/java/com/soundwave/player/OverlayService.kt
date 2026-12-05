package com.soundwave.player

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.roundToInt

/** Позиции отдельно для вертикального и горизонтального экрана. id = 0 это чёрная кнопка. */
object PosStore {
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("sw_pos", Context.MODE_PRIVATE)
    private fun key(id: Int, land: Boolean) = "p" + id + (if (land) "L" else "P")

    fun get(c: Context, id: Int, land: Boolean): Pair<Float, Float>? {
        val s = sp(c).getString(key(id, land), null) ?: return null
        val parts = s.split(",")
        if (parts.size != 2) return null
        val x = parts[0].toFloatOrNull() ?: return null
        val y = parts[1].toFloatOrNull() ?: return null
        return Pair(x, y)
    }

    fun set(c: Context, id: Int, land: Boolean, x: Float, y: Float) {
        sp(c).edit().putString(key(id, land), "$x,$y").apply()
    }

    fun remove(c: Context, id: Int) {
        sp(c).edit().remove(key(id, true)).remove(key(id, false)).apply()
    }
}

class OverlayService : Service(), TriggerView.Listener, PanelHost {

    companion object {
        @Volatile
        var running = false

        private const val CH = "sw_overlay"
        private const val NID = 77
        private const val ACTION_STOP = "com.soundwave.player.STOP"

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }
    }

    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())

    private val cfgs = mutableListOf<TriggerCfg>()
    private val views = HashMap<Int, TriggerView>()
    private var selectedId = 0
    private var editMode = false

    private var bubble: BubbleView? = null
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var bubbleX = 0.06f
    private var bubbleY = 0.30f

    private var panel: PanelView? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var panelOpen = false
    private var panelAttached = false
    private var panelXFrac = 0.5f
    private var panelTop = 0.06f

    private var scrW = 0
    private var scrH = 0
    private var landscape = false
    private var currentLand = false
    private var created = false

    private val relayoutRunnable = Runnable { relayoutAll() }
    private val saveRunnable = Runnable {
        Prefs.saveTriggers(this, cfgs)
        persistPositions(currentLand)
        Prefs.setBubble(this, bubbleX, bubbleY)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            scheduleRelayout()
        }
    }

    // ---------- жизненный цикл ----------

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        Sfx.init(this)
        ShizukuBridge.init(this)
        startFg()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        updateScreen()
        currentLand = landscape

        cfgs.addAll(Prefs.loadTriggers(this))
        for (c in cfgs) {
            val p = PosStore.get(this, c.id, currentLand)
            if (p != null) {
                c.xFrac = p.first
                c.yFrac = p.second
            }
        }
        selectedId = cfgs[0].id
        bubbleX = Prefs.bubbleX(this)
        bubbleY = Prefs.bubbleY(this)
        val bp = PosStore.get(this, 0, currentLand)
        if (bp != null) {
            bubbleX = bp.first
            bubbleY = bp.second
        }

        for (c in cfgs) addTriggerView(c)
        createBubble()

        try {
            (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, ui)
        } catch (_: Exception) {
        }
        created = true
        ShizukuBridge.tryBind()
        openPanel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        scheduleRelayout()
    }

    override fun onDestroy() {
        running = false
        ui.removeCallbacksAndMessages(null)
        ShizukuBridge.stopAll()
        if (created) {
            saveRunnable.run()
            try {
                (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener)
            } catch (_: Exception) {
            }
            for (v in views.values) {
                try {
                    wm.removeView(v)
                } catch (_: Exception) {
                }
            }
            views.clear()
            val b = bubble
            if (b != null) {
                try {
                    wm.removeView(b)
                } catch (_: Exception) {
                }
            }
            detachPanel()
        }
        super.onDestroy()
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "Панель SoundWave", NotificationManager.IMPORTANCE_LOW))
        val stopIntent = Intent(this, OverlayService::class.java)
        stopIntent.action = ACTION_STOP
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = Intent(this, ControlActivity::class.java)
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val openPi = PendingIntent.getActivity(
            this, 2, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("SoundWave")
            .setContentText("Панель активна")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_launcher_foreground), "Остановить", stopPi
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NID, n)
        }
    }

    // ---------- экран и окна ----------

    private fun dp(v: Int): Int = Ui.dp(this, v)

    @Suppress("DEPRECATION")
    private fun updateScreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            scrW = b.width()
            scrH = b.height()
        } else {
            val dm = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(dm)
            scrW = dm.widthPixels
            scrH = dm.heightPixels
        }
        landscape = scrW > scrH
    }

    private fun baseParams(w: Int, h: Int): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return lp
    }

    private fun safeUpdate(v: View, lp: WindowManager.LayoutParams) {
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Exception) {
        }
    }

    private fun scheduleRelayout() {
        ui.removeCallbacks(relayoutRunnable)
        ui.postDelayed(relayoutRunnable, 150L)
    }

    private fun scheduleSave() {
        ui.removeCallbacks(saveRunnable)
        ui.postDelayed(saveRunnable, 400L)
    }

    private fun persistPositions(land: Boolean) {
        for (c in cfgs) PosStore.set(this, c.id, land, c.xFrac, c.yFrac)
        PosStore.set(this, 0, land, bubbleX, bubbleY)
    }

    /** Поворот экрана: пересчитываем все окна. */
    private fun relayoutAll() {
        if (!created) return
        updateScreen()
        if (landscape != currentLand) {
            persistPositions(currentLand)
            currentLand = landscape
            for (c in cfgs) {
                val p = PosStore.get(this, c.id, currentLand)
                if (p != null) {
                    c.xFrac = p.first
                    c.yFrac = p.second
                }
            }
            val bp = PosStore.get(this, 0, currentLand)
            if (bp != null) {
                bubbleX = bp.first
                bubbleY = bp.second
            }
        }
        for (v in views.values) applyTrigger(v)
        applyBubble()
        fitPanel()
    }

    // ---------- кнопки-тапалки ----------

    private fun addTriggerView(cfg: TriggerCfg) {
        val v = TriggerView(this, cfg, cfgs.indexOf(cfg))
        v.listener = this
        v.editMode = editMode
        v.picked = cfg.id == selectedId
        val sz = dp(cfg.sizeDp)
        val lp = baseParams(sz, sz)
        v.wlp = lp
        placeTrigger(v)
        views[cfg.id] = v
        try {
            wm.addView(v, lp)
        } catch (_: Exception) {
        }
    }

    private fun placeTrigger(v: TriggerView) {
        val lp = v.wlp ?: return
        val c = v.cfg
        val sz = dp(c.sizeDp)
        lp.width = sz
        lp.height = sz
        lp.x = (c.xFrac * scrW - sz / 2f).toInt().coerceIn(0, maxOf(0, scrW - sz))
        lp.y = (c.yFrac * scrH - sz / 2f).toInt().coerceIn(0, maxOf(0, scrH - sz))
        // Android режет тапы сквозь оверлей плотнее 80%
        lp.alpha = c.alphaPct.coerceIn(Prefs.MIN_ALPHA, Prefs.MAX_ALPHA) / 100f
    }

    private fun applyTrigger(v: TriggerView) {
        placeTrigger(v)
        val lp = v.wlp ?: return
        safeUpdate(v, lp)
    }

    private fun setTouchable(v: TriggerView, touchable: Boolean) {
        val lp = v.wlp ?: return
        lp.flags = if (touchable) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        safeUpdate(v, lp)
    }

    private fun tapPoint(v: View): Pair<Float, Float> {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return Pair(loc[0] + v.width / 2f, loc[1] + v.height / 2f)
    }

    private fun selectedCfg(): TriggerCfg = cfgs.firstOrNull { it.id == selectedId } ?: cfgs[0]

    private fun refreshSelection() {
        for (v in views.values) v.picked = v.cfg.id == selectedId
    }

    private fun reindex() {
        for (v in views.values) {
            v.index = cfgs.indexOf(v.cfg)
            v.invalidate()
        }
    }

    private fun anyActive(): Boolean = views.values.any { it.active }

    private fun updateBubble() {
        bubble?.stopMode = anyActive()
    }

    private fun stopTrigger(v: TriggerView) {
        ShizukuBridge.stopTap(v.cfg.id)
        v.activate(false)
        setTouchable(v, true)
        updateBubble()
    }

    private fun stopAllTaps() {
        ShizukuBridge.stopAll()
        for (v in views.values) {
            if (v.active) {
                v.activate(false)
                setTouchable(v, true)
            }
        }
        updateBubble()
    }

    // TriggerView.Listener

    override fun onSelect(v: TriggerView) {
        if (selectedId != v.cfg.id) {
            Sfx.play(Sfx.S.TICK)
            select(v.cfg.id)
        }
    }

    override fun onDrag(v: TriggerView, dx: Float, dy: Float) {
        val lp = v.wlp ?: return
        val sz = lp.width
        lp.x = (lp.x + dx.roundToInt()).coerceIn(0, maxOf(0, scrW - sz))
        lp.y = (lp.y + dy.roundToInt()).coerceIn(0, maxOf(0, scrH - sz))
        v.cfg.xFrac = (lp.x + sz / 2f) / scrW
        v.cfg.yFrac = (lp.y + sz / 2f) / scrH
        safeUpdate(v, lp)
    }

    override fun onDragEnd(v: TriggerView) {
        Sfx.play(Sfx.S.TICK)
        scheduleSave()
    }

    override fun onPressStart(v: TriggerView) {
        if (editMode || v.active) return
        if (ShizukuBridge.service == null) {
            Sfx.play(Sfx.S.ERROR)
            Ui.buzz(this, 60)
            ShizukuBridge.tryBind()
            return
        }
        val p = tapPoint(v)
        v.tapX = p.first
        v.tapY = p.second
        v.activate(true)
        // окно становится "сквозным", чтобы тапы долетали до игры под кнопкой
        setTouchable(v, false)
        ShizukuBridge.startTap(v.cfg.id, v.tapX, v.tapY, v.cfg.intervalMs(), 45L)
        Ui.buzz(this, 12)
        updateBubble()
    }

    override fun onPressEnd(v: TriggerView, cancelled: Boolean) {
        if (editMode || !v.active) return
        if (v.cfg.toggleMode) return
        if (cancelled && SystemClock.uptimeMillis() - v.pressStartMs < 300L) {
            // система отменила касание, когда окно стало сквозным:
            // оставляем макрос идти, остановить можно красной кнопкой ■
            return
        }
        stopTrigger(v)
    }

    // ---------- чёрная кнопка ♪ ----------

    private fun createBubble() {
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

    private fun placeBubble() {
        val sz = bubbleLp.width
        bubbleLp.x = (bubbleX * scrW - sz / 2f).toInt().coerceIn(0, maxOf(0, scrW - sz))
        bubbleLp.y = (bubbleY * scrH - sz / 2f).toInt().coerceIn(0, maxOf(0, scrH - sz))
    }

    private fun applyBubble() {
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

    private fun onBubbleTap() {
        if (anyActive()) {
            stopAllTaps()
            Sfx.play(Sfx.S.OFF)
            Ui.buzz(this, 25)
            return
        }
        if (panelOpen) closePanel() else openPanel()
    }

    private fun bringOverlaysToFront() {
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

    private fun openPanel() {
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

    private fun detachPanel() {
        val p = panel ?: return
        if (panelAttached) {
            try {
                wm.removeView(p)
            } catch (_: Exception) {
            }
            panelAttached = false
        }
    }

    private fun fitPanel() {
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

    // PanelHost

    override fun all(): List<TriggerCfg> = cfgs

    override fun selected(): TriggerCfg = selectedCfg()

    override fun inEditMode(): Boolean = editMode

    override fun switchMode(edit: Boolean) {
        editMode = edit
        if (edit) stopAllTaps()
        for (v in views.values) v.editMode = edit
        panel?.rebuild()
    }

    override fun select(id: Int) {
        if (cfgs.none { it.id == id }) return
        selectedId = id
        refreshSelection()
        panel?.rebuild()
    }

    override fun addTrigger() {
        if (cfgs.size >= Prefs.MAX_BUTTONS) {
            Sfx.play(Sfx.S.ERROR)
            Ui.buzz(this, 50)
            return
        }
                val base = selectedCfg()
        val id = (cfgs.maxOfOrNull { it.id } ?: 0) + 1
        val cfg = TriggerCfg(id, 0.5f, 0.5f, base.sizeDp, base.alphaPct, base.cps, base.ms, base.useMs, base.toggleMode)
        cfgs.add(cfg)
        selectedId = id
        editMode = true
        stopAllTaps()
        for (v in views.values) v.editMode = true
        addTriggerView(cfg)
        bringOverlaysToFront()
        refreshSelection()
        panel?.rebuild()
        Sfx.play(Sfx.S.ON)
        scheduleSave()
    }

    override fun deleteSelected() {
        if (cfgs.size <= 1) return
        val cfg = selectedCfg()
        val v = views.remove(cfg.id)
        if (v != null) {
            ShizukuBridge.stopTap(cfg.id)
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        cfgs.remove(cfg)
        PosStore.remove(this, cfg.id)
        selectedId = cfgs[0].id
        reindex()
        refreshSelection()
        panel?.rebuild()
        updateBubble()
        Sfx.play(Sfx.S.OFF)
        scheduleSave()
    }

    override fun changed(kind: Int) {
        val cfg = selectedCfg()
        val v = views[cfg.id] ?: return
        when (kind) {
            K_SIZE, K_ALPHA -> applyTrigger(v)
            K_SPEED -> if (v.active) ShizukuBridge.startTap(cfg.id, v.tapX, v.tapY, cfg.intervalMs(), 0L)
            K_MODE -> if (v.active) stopTrigger(v)
        }
        v.invalidate()
        scheduleSave()
    }

    override fun stopEverything() {
        stopAllTaps()
        Sfx.play(Sfx.S.OFF)
        Ui.buzz(this, 25)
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
