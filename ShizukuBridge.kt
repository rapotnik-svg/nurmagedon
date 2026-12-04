package com.soundwave.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import java.util.concurrent.CopyOnWriteArrayList
import rikka.shizuku.Shizuku

/** Связь приложения с Shizuku и с сервисом, который шлёт тапы. */
object ShizukuBridge {
    const val REQ_CODE = 4242
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

    enum class State { NOT_INSTALLED, NOT_RUNNING, NEED_PERMISSION, CONNECTING, READY }

    @Volatile
    var service: IInputService? = null
        private set

    private var appCtx: Context? = null

    @Volatile
    private var binding = false
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val onBinder = Shizuku.OnBinderReceivedListener {
        notifyChanged()
        tryBind()
    }
    private val onDead = Shizuku.OnBinderDeadListener {
        service = null
        binding = false
        notifyChanged()
    }
    private val onPerm = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PackageManager.PERMISSION_GRANTED) tryBind()
        notifyChanged()
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            service = if (binder != null && binder.pingBinder()) IInputService.Stub.asInterface(binder) else null
            notifyChanged()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            binding = false
            notifyChanged()
        }
    }

    private val args: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(appCtx!!.packageName, InputService::class.java.name))
            .daemon(false)
            .processNameSuffix("input")
            .debuggable(false)
            .version(1)
    }

    fun init(context: Context) {
        if (appCtx != null) return
        appCtx = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDead)
        Shizuku.addRequestPermissionResultListener(onPerm)
    }

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun notifyChanged() {
        for (l in listeners) {
            try {
                l()
            } catch (_: Throwable) {
            }
        }
    }

    fun hasPermission(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(REQ_CODE)
        } catch (_: Throwable) {
        }
    }

    fun state(): State {
        val c = appCtx ?: return State.NOT_RUNNING
        if (!Shizuku.pingBinder()) {
            return if (isInstalled(c)) State.NOT_RUNNING else State.NOT_INSTALLED
        }
        if (!hasPermission()) return State.NEED_PERMISSION
        return if (service != null) State.READY else State.CONNECTING
    }

    private fun isInstalled(c: Context): Boolean = try {
        c.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: Exception) {
        false
    }

    fun openShizukuApp(c: Context): Boolean {
        val i = c.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
        return true
    }

    fun tryBind() {
        if (service != null || binding) return
        if (!hasPermission()) return
        binding = true
        try {
            Shizuku.bindUserService(args, conn)
        } catch (_: Throwable) {
            binding = false
        }
    }

    fun shutdown() {
        try {
            service?.stopAll()
        } catch (_: Throwable) {
        }
        try {
            if (service != null || binding) Shizuku.unbindUserService(args, conn, true)
        } catch (_: Throwable) {
        }
        service = null
        binding = false
    }

    // ---- тапы ----

    fun startTap(id: Int, x: Float, y: Float, intervalMs: Float, delayMs: Long = 40L) {
        val s = service ?: return
        val intervalNs = (intervalMs * 1_000_000f).toLong()
        val holdNs = (intervalNs / 3).coerceIn(1_000_000L, 8_000_000L)
        try {
            s.startTarget(id, x, y, intervalNs, holdNs, delayMs * 1_000_000L)
        } catch (_: Throwable) {
        }
    }

    fun stopTap(id: Int) {
        try {
            service?.stopTarget(id)
        } catch (_: Throwable) {
        }
    }

    fun stopAll() {
        try {
            service?.stopAll()
        } catch (_: Throwable) {
        }
    }
}
