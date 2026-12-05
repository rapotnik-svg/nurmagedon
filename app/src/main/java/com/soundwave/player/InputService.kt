package com.soundwave.player

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.io.File
import java.io.FileInputStream
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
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
        var next: Long,
        val hold: Boolean
    ) {
        var slotKey: String? = null
        var pendingSince = 0L
        var allUp = false
    }

    private class Contact(val key: String, val downNs: Long) {
        var claimed = false
    }

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private val targets = HashMap<Int, Target>()
    private val contacts = HashMap<String, Contact>()
    private val readers = AtomicInteger(0)

    @Volatile
    private var alive = true

    @Volatile
    private var callback: ITapCallback? = null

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
        val scan = Thread({ openDevices() }, "sw-scan")
        scan.isDaemon = true
        scan.start()
    }

    // ---------- AIDL ----------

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
                targets[id] = Target(x, y, intervalNs, holdNs, now + delayNs, false)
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

    override fun startHold(id: Int, x: Float, y: Float, intervalNs: Long, holdNs: Long, delayNs: Long): Boolean {
        if (readers.get() <= 0) return false
        lock.lock()
        try {
            val now = System.nanoTime()
            val old = targets[id]
            if (old != null) {
                old.x = x
                old.y = y
                old.intervalNs = intervalNs
                old.holdNs = holdNs
                return true
            }
            val t = Target(x, y, intervalNs, holdNs, now + delayNs, true)
            targets[id] = t
            // привязываем цель к самому свежему касанию: это палец, который нажал на кнопку
            var best: Contact? = null
            for (c in contacts.values) {
                if (!c.claimed && now - c.downNs <= RECENT_NS) {
                    if (best == null || c.downNs > best.downNs) best = c
                }
            }
            if (best != null) {
                best.claimed = true
                t.slotKey = best.key
            } else {
                t.pendingSince = now
            }
            cond.signalAll()
            return true
        } finally {
            lock.unlock()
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

    override fun setCallback(cb: ITapCallback?) {
        callback = cb
    }

    override fun holdSupported(): Boolean = readers.get() > 0

    // ---------- чтение касаний экрана ----------

    private fun openDevices() {
        val files = File("/dev/input").listFiles() ?: return
        for (f in files) {
            if (!f.name.startsWith("event")) continue
            try {
                val ins = FileInputStream(f)
                readers.incrementAndGet()
                val th = Thread({ readDevice(f.path, ins) }, "sw-ev-" + f.name)
                th.isDaemon = true
                th.start()
            } catch (_: Throwable) {
            }
        }
    }

    private fun readDevice(path: String, ins: FileInputStream) {
        val sz = if (android.os.Process.is64Bit()) 24 else 16
        val buf = ByteArray(sz * 64)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        var slot = 0
        var sawTracking = false
        try {
            while (alive) {
                val n = ins.read(buf)
                if (n <= 0) break
                var off = 0
                while (off + sz <= n) {
                    val type = bb.getShort(off + sz - 8).toInt() and 0xFFFF
                    val code = bb.getShort(off + sz - 6).toInt() and 0xFFFF
                    val value = bb.getInt(off + sz - 4)
                    off += sz
                    if (type == EV_ABS) {
                        if (code == ABS_MT_SLOT) {
                            slot = value
                        } else if (code == ABS_MT_TRACKING_ID) {
                            sawTracking = true
                            val key = "$path#$slot"
                            if (value == -1) contactUp(key) else contactDown(key)
                        }
                    } else if (type == EV_KEY && code == BTN_TOUCH) {
                        if (value == 0) {
                            deviceUp(path)
                        } else if (!sawTracking) {
                            contactDown("$path#btn")
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                ins.close()
            } catch (_: Throwable) {
            }
            if (readers.decrementAndGet() <= 0) {
                val stopped = ArrayList<Int>()
                lock.withLock {
                    contacts.clear()
                    collectStopped(stopped)
                }
                notifyStopped(stopped)
            }
        }
    }

    private fun contactDown(key: String) {
        lock.withLock {
            if (contacts.containsKey(key)) return
            val now = System.nanoTime()
            val c = Contact(key, now)
            contacts[key] = c
            for (t in targets.values) {
                if (!c.claimed && t.hold && t.slotKey == null && !t.allUp &&
                    t.pendingSince != 0L && now - t.pendingSince < PENDING_NS
                ) {
                    t.slotKey = key
                    t.pendingSince = 0L
                    c.claimed = true
                }
            }
        }
    }

    private fun contactUp(key: String) {
        val stopped = ArrayList<Int>()
        lock.withLock {
            contacts.remove(key)
            collectStopped(stopped)
        }
        notifyStopped(stopped)
    }

    private fun deviceUp(path: String) {
        val stopped = ArrayList<Int>()
        val prefix = "$path#"
        lock.withLock {
            val iter = contacts.keys.iterator()
            while (iter.hasNext()) {
                if (iter.next().startsWith(prefix)) iter.remove()
            }
            collectStopped(stopped)
        }
        notifyStopped(stopped)
    }

    /** Должен вызываться под lock. Убирает цели "по удержанию", у которых палец уже отпущен. */
    private fun collectStopped(out: MutableList<Int>) {
        val iter = targets.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            val t = e.value
            if (!t.hold) continue
            val key = t.slotKey
            val gone = if (key != null) !contacts.containsKey(key) else if (t.allUp) contacts.isEmpty() else false
            if (gone) {
                iter.remove()
                out.add(e.key)
            }
        }
    }

    private fun notifyStopped(ids: List<Int>) {
        if (ids.isEmpty()) return
        val c = callback ?: return
        for (id in ids) {
            try {
                c.onStopped(id)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------- тапы ----------

    private fun loop() {
        while (alive) {
            var fire = false
            var fx = 0f
            var fy = 0f
            var hold = 0L
            val stopped = ArrayList<Int>()
            lock.lock()
            try {
                if (targets.isEmpty()) {
                    cond.await()
                } else {
                    val now = System.nanoTime()
                    for (t in targets.values) {
                        if (t.hold && t.slotKey == null && !t.allUp && t.pendingSince != 0L &&
                            now - t.pendingSince >= PENDING_NS
                        ) {
                            t.allUp = true
                            t.pendingSince = 0L
                        }
                    }
                    collectStopped(stopped)
                    var best: Target? = null
                    for (t in targets.values) {
                        if (best == null || t.next < best.next) best = t
                    }
                    if (best != null) {
                        val wait = best.next - now
                        if (wait > 0) {
                            if (stopped.isEmpty()) cond.awaitNanos(wait)
                        } else {
                            fx = best.x
                            fy = best.y
                            hold = best.holdNs
                            val n = best.next + best.intervalNs
                            best.next = if (n < now) now + best.intervalNs else n
                            fire = true
                        }
                    }
                }
            } catch (_: InterruptedException) {
                return
            } finally {
                lock.unlock()
            }
            notifyStopped(stopped)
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
        private const val EV_KEY = 1
        private const val EV_ABS = 3
        private const val ABS_MT_SLOT = 0x2f
        private const val ABS_MT_TRACKING_ID = 0x39
        private const val BTN_TOUCH = 0x14a
        private const val RECENT_NS = 300_000_000L
        private const val PENDING_NS = 500_000_000L
    }
}
