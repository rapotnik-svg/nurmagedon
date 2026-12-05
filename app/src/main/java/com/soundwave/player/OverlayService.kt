package com.soundwave.player

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.provider.Settings
import android.view.Display
import android.view.View
import android.view.WindowManager
import kotlin.math.roundToInt

class OverlayService : OverlayUiBase(), TriggerView.Listener {

    companion object {
        @Volatile
        var running = false

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }
    }

    private val cfgs = mutableListOf<TriggerCfg>()
    private val views = HashMap<Int, TriggerView>()
    private var selectedId = 0
    private var editMode = false
    private var currentLand = false
    private var created = false

    private val relayoutRunnable = Runnable { relayoutAll() }
    private val saveRunnable = Runnable {
        Prefs.saveTriggers(this, cfgs)
        persistPositions(currentLand)
        Prefs.setBubble(this, bubbleX, bubbleY)
    }

    private val rotPoll = object : Runnable {
        override fun run() {
            if (!created) return
            try {
                val d = (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
                if (d != null && d.rotation != lastRotation) relayoutAll()
            } catch (_: Exception) {
            }
            ui.postDelayed(this, 600L)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            scheduleRelayout()
        }
    }

    // сюда Shizuku сообщает, что палец отпущен
    private val tapCallback = object : ITapCallback.Stub() {
        override fun onStopped(id: Int) {
            ui.post { onHoldReleased(id) }
        }
    }
    private val shListener: () -> Unit = { registerCallback() }

    // ---------- жизненный цикл ----------

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == OverlayBase.ACTION_STOP) {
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
        ShizukuBridge.addListener(shListener)
        ShizukuBridge.tryBind()
        registerCallback()
        ui.postDelayed(rotPoll, 600L)
        openPanel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        scheduleRelayout()
    }

    override fun onDestroy() {
        running = false
        ui.removeCallbacksAndMessages(null)
        ShizukuBridge.removeListener(shListener)
        ShizukuBridge.stopAll()
        try {
            ShizukuBridge.service?.setCallback(null)
        } catch (_: Throwable) {
        }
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

    private fun registerCallback() {
        try {
            ShizukuBridge.service?.setCallback(tapCallback)
        } catch (_: Throwable) {
        }
    }

    // ---------- поворот экрана ----------

    private fun scheduleRelayout() {
        ui.removeCallbacks(relayoutRunnable)
        ui.postDelayed(relayoutRunnable, 150L)
        ui.postDelayed(relayoutRunnable, 700L)
    }

    override fun scheduleSave() {
        ui.removeCallbacks(saveRunnable)
        ui.postDelayed(saveRunnable, 400L)
    }

    private fun persistPositions(land: Boolean) {
        for (c in cfgs) PosStore.set(this, c.id, land, c.xFrac, c.yFrac)
        PosStore.set(this, 0, land, bubbleX, bubbleY)
    }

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

    /** Shizuku сказал: палец отпущен, тапы уже остановлены. */
    private fun onHoldReleased(id: Int) {
        val v = views[id] ?: return
        if (!v.active) return
        v.activate(false)
        setTouchable(v, true)
        updateBubble()
    }

    private fun startHold(v: TriggerView): Boolean {
        val s = ShizukuBridge.service ?: return false
        val intervalNs = (v.cfg.intervalMs() * 1_000_000f).toLong()
        val holdNs = (intervalNs / 3).coerceIn(1_000_000L, 8_000_000L)
        return try {
            s.startHold(v.cfg.id, v.tapX, v.tapY, intervalNs, holdNs, 60_000_000L)
        } catch (_: Throwable) {
            false
        }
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
        // сначала просим Shizuku запомнить палец, потом делаем окно сквозным
        var viaHold = false
        if (!v.cfg.toggleMode) viaHold = startHold(v)
        if (!viaHold) ShizukuBridge.startTap(v.cfg.id, v.tapX, v.tapY, v.cfg.intervalMs(), 60L)
        v.activate(true)
        setTouchable(v, false)
        Ui.buzz(this, 12)
        updateBubble()
    }

    override fun onPressEnd(v: TriggerView, cancelled: Boolean) {
        if (editMode || !v.active) return
        if (v.cfg.toggleMode) return
        // отмену касания система присылает сама, когда окно становится сквозным:
        // это не отпускание пальца, отпускание приходит от Shizuku
        if (cancelled) return
        stopTrigger(v)
    }

    override fun onBubbleTap() {
        if (anyActive()) {
            stopAllTaps()
            Sfx.play(Sfx.S.OFF)
            Ui.buzz(this, 25)
            return
        }
        if (panelOpen) closePanel() else openPanel()
    }

    // ---------- PanelHost ----------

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
}
