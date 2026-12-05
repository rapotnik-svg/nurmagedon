package com.soundwave.player

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.lang.reflect.Method
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.system.exitProcess

class InputService : IInputService.Stub() {

    private class Target(
        var x: Float,
        var y: Float,
        var intervalNs: Long,
        var holdNs: Long,
        var next: Long
    )

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private val targets = HashMap<Int, Target>()

    @Volatile
    private var alive = true

    private var inputMgr: Any? = null
    private var inject2: Method? = null
    private var inject3: Method? = null
    private var setDisplayId: Method? = null

    init {
        try {
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java).invoke(null, "input") as IBinder
            val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
            val mgr = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            inputMgr = mgr
            if (mgr != null) {
                for (m in mgr.javaClass.methods) {
                    val n = m.parameterTypes.size
                    if (m.name == "injectInputEvent" && n == 2) inject2 = m
                    if ((m.name == "injectInputEvent" || m.name == "injectInputEventToTarget") && n == 3) inject3 = m
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "input init failed", t)
        }
        try {
            setDisplayId = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        } catch (_: Throwable) {
        }
        val th = Thread({ loop() }, "sw-tapper")
        th.isDaemon = true
        th.priority = Thread.MAX_PRIORITY
        th.start()
    }

    override fun destroy() {
        alive = false
        lock.withLock { cond.signalAll() }
        exitProcess(0)
    }

    override fun startTarget(id: Int, x: Float, y: Float, intervalNs: Long, holdNs: Long, delayNs: Long) {
        lock.withLock {
            val now = System.nanoTime()
            val t = targets[id]
            if (t == null) {
                targets[id] = Target(x, y, intervalNs, holdNs, now + delayNs)
            } else {
                t.x = x
                t.y = y
                t.intervalNs = intervalNs
                t.holdNs = holdNs
                if (t.next > now + intervalNs) t.next = now + intervalNs
            }
            cond.signalAll()
        }
    }

    override fun stopTarget(id: Int) {
        lock.withLock {
            targets.remove(id)
            cond.signalAll()
        }
    }

    override fun stopAll() {
        lock.withLock {
            targets.clear()
            cond.signalAll()
        }
    }

    private fun loop() {
        while (alive) {
            var fire = false
            var fx = 0f
            var fy = 0f
            var hold = 0L
            lock.lock()
            try {
                if (targets.isEmpty()) {
                    cond.await()
                    continue
                }
                val now = System.nanoTime()
                var best: Target? = null
                for (t in targets.values) {
                    if (best == null || t.next < best.next) best = t
                }
                val b = best ?: continue
                val wait = b.next - now
                if (wait > 0) {
                    cond.awaitNanos(wait)
                    continue
                }
                fx = b.x
                fy = b.y
                hold = b.holdNs
                val n = b.next + b.intervalNs
                b.next = if (n < now) now + b.intervalNs else n
                fire = true
            } catch (_: InterruptedException) {
                return
            } finally {
                lock.unlock()
            }
            if (fire) tap(fx, fy, hold)
        }
    }

    private fun tap(x: Float, y: Float, holdNs: Long) {
        val t0 = SystemClock.uptimeMillis()
        send(t0, t0, MotionEvent.ACTION_DOWN, x, y, 1f)
        LockSupport.parkNanos(holdNs)
        val t1 = SystemClock.uptimeMillis()
        send(t0, if (t1 > t0) t1 else t0, MotionEvent.ACTION_UP, x, y, 0f)
    }

    private fun send(downTime: Long, time: Long, action: Int, x: Float, y: Float, pressure: Float) {
        val ev = MotionEvent.obtain(downTime, time, action, x, y, pressure, 1f, 0, 1f, 1f, 0, 0)
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN)
        try {
            setDisplayId?.invoke(ev, 0)
        } catch (_: Throwable) {
        }
        inject(ev)
        ev.recycle()
    }

    private fun inject(ev: InputEvent) {
        try {
            val m2 = inject2
            val m3 = inject3
            if (m2 != null) m2.invoke(inputMgr, ev, 0)
            else if (m3 != null) m3.invoke(inputMgr, ev, 0, -1)
        } catch (t: Throwable) {
            Log.e(TAG, "inject failed", t)
        }
    }

    companion object {
        private const val TAG = "SwInputService"
    }
}
