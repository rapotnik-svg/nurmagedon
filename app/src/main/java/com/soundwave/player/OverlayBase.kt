package com.soundwave.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager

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

abstract class OverlayBase : Service() {

    companion object {
        const val CH = "sw_overlay"
        const val NID = 77
        const val ACTION_STOP = "com.soundwave.player.STOP"
    }

    protected lateinit var wm: WindowManager
    protected val ui = Handler(Looper.getMainLooper())
    protected var scrW = 0
    protected var scrH = 0
    protected var landscape = false
    protected var lastRotation = -1

    protected fun dp(v: Int): Int = Ui.dp(this, v)

    /** Размер экрана берём у дисплея напрямую: он всегда актуален после поворота. */
    @Suppress("DEPRECATION")
    protected fun updateScreen() {
        val dm = DisplayMetrics()
        val d = (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        if (d != null) {
            d.getRealMetrics(dm)
            lastRotation = d.rotation
        } else {
            wm.defaultDisplay.getRealMetrics(dm)
        }
        scrW = dm.widthPixels
        scrH = dm.heightPixels
        landscape = scrW > scrH
    }

    protected fun baseParams(w: Int, h: Int): WindowManager.LayoutParams {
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

    protected fun safeUpdate(v: View, lp: WindowManager.LayoutParams) {
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Exception) {
        }
    }

    protected fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "Панель SoundWave", NotificationManager.IMPORTANCE_LOW))
        val stopIntent = Intent(this, javaClass)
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
}
