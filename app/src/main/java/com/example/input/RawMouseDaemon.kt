package com.example.input

import android.annotation.SuppressLint
import android.os.Binder
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.view.Display
import android.view.InputChannel
import android.view.MotionEvent
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dual-engine hardware mouse daemon running inside the privileged Shizuku UserService (UID 2000).
 *
 * Engine 1 (Primary): Unbuffered binary `/dev/input/event*` reader parsing raw Linux
 * `struct input_event` packets (24 bytes on 64-bit, 16 bytes on 32-bit, little-endian).
 * Ignores `/dev/input/mice`, `/dev/input/mouse*`, and all `EV_ABS` touchscreen traffic.
 *
 * Engine 2 (Automatic Fallback when `openedCount == 0`): Privileged
 * `IInputManager.monitorGestureInput` spy channel (Android 14–16 `(IBinder, String, int)` with
 * fallback to `(String, int)`) running on a dedicated `HandlerThread("ShizukuInputMonitor")`.
 *
 * Zero `getevent -l` subprocesses are spawned.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class RawMouseDaemon(
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onButton: (button: Int, isDown: Boolean) -> Unit,
    private val onStatus: (message: String) -> Unit
) {

    private val running = AtomicBoolean(false)
    private val lifecycleLock = Any()
    private val rawSamplesLogged = AtomicInteger(0)

    private val openStreams = CopyOnWriteArrayList<FileInputStream>()
    private val readerThreads = CopyOnWriteArrayList<Thread>()

    @Volatile
    private var monitorThread: HandlerThread? = null

    @Volatile
    private var monitorReceiver: MonitorInputEventReceiver? = null

    @Volatile
    private var monitorObject: Any? = null

    private var monitorToken: IBinder? = null

    fun isRunning(): Boolean = running.get()

    fun start() {
        synchronized(lifecycleLock) {
            if (!running.compareAndSet(false, true)) return
            rawSamplesLogged.set(0)
            onStatus("V2_DAEMON_STARTED")

            val starter = Thread({
                startEngines()
            }, "v2-mouse-daemon-init").apply {
                isDaemon = true
                start()
            }
            readerThreads.add(starter)
        }
    }

    fun stop() {
        val receiver: MonitorInputEventReceiver?
        val monitor: Any?
        val thread: HandlerThread?
        synchronized(lifecycleLock) {
            running.set(false)

            for (stream in openStreams) {
                runCatching { stream.close() }
            }
            openStreams.clear()

            for (t in readerThreads) {
                runCatching { t.interrupt() }
            }
            readerThreads.clear()

            receiver = monitorReceiver
            monitorReceiver = null
            monitor = monitorObject
            monitorObject = null
            thread = monitorThread
            monitorThread = null
            monitorToken = null
        }

        runCatching { receiver?.dispose() }
        if (monitor != null) {
            runCatching { monitor.javaClass.getMethod("dispose").invoke(monitor) }
        }
        runCatching { thread?.quitSafely() }
    }

    private fun startEngines() {
        if (!running.get()) return
        val openedCount = startDevInputEngine()
        if (!running.get()) return
        if (openedCount == 0) {
            startInputMonitorFallback()
        }
    }

    // ==================== ENGINE 1: UNBUFFERED BINARY /dev/input/event* ====================

    private fun startDevInputEngine(): Int {
        val devDir = File("/dev/input")
        val listed = runCatching { devDir.listFiles() }.getOrNull()
        val candidates: List<File> = if (listed != null) {
            listed.filter { EVENT_NODE_REGEX.matches(it.name) }
                .sortedBy { it.name.removePrefix("event").toIntOrNull() ?: Int.MAX_VALUE }
        } else {
            // If readdir on /dev/input is denied, probe standard event indices directly.
            (0..31).map { File("/dev/input/event$it") }
        }

        val total = if (listed != null) candidates.size else 0
        var openedCount = 0
        var firstErr: String = if (listed == null) "listFiles_null" else "none"
        val is64Bit = runCatching { Process.is64Bit() }.getOrDefault(true)
        val packetSize = if (is64Bit) PACKET_SIZE_64 else PACKET_SIZE_32

        for (node in candidates) {
            if (!running.get()) break
            if (listed == null && !runCatching { node.exists() }.getOrDefault(false)) continue
            val fis = try {
                FileInputStream(node)
            } catch (t: Throwable) {
                if (firstErr == "none" || firstErr == "listFiles_null") {
                    firstErr = "${node.name}:${t.javaClass.simpleName}:${t.message}"
                }
                continue
            }
            val nodeName = node.name
            val registered = synchronized(lifecycleLock) {
                if (!running.get()) {
                    false
                } else {
                    openStreams.add(fis)
                    val t = Thread({
                        readEventNodeLoop(nodeName, fis, is64Bit, packetSize)
                    }, "v2-evdev-$nodeName").apply {
                        isDaemon = true
                        start()
                    }
                    readerThreads.add(t)
                    true
                }
            }
            if (!registered) {
                runCatching { fis.close() }
                break
            }
            openedCount++
        }

        onStatus("V2_DEVINPUT: total=$total opened=$openedCount firstErr=$firstErr")
        return openedCount
    }

    private fun readEventNodeLoop(
        nodeName: String,
        fis: FileInputStream,
        is64Bit: Boolean,
        packetSize: Int
    ) {
        val buf = ByteArray(packetSize)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val parser = BinaryInputEventParser(is64Bit)
        try {
            while (running.get()) {
                var offset = 0
                while (offset < packetSize && running.get()) {
                    val read = fis.read(buf, offset, packetSize - offset)
                    if (read <= 0) return
                    offset += read
                }
                if (offset < packetSize) return
                parser.feedPacket(
                    buffer = bb,
                    onRawMouse = { type, code, value ->
                        if (rawSamplesLogged.getAndIncrement() < MAX_RAW_LOG_LINES) {
                            onStatus("V2_RAW_MOUSE: $nodeName t=$type c=$code v=$value")
                        }
                    },
                    onMove = onMove,
                    onButton = onButton
                )
            }
        } catch (_: Throwable) {
            // Stream closed on stop() or device unplugged / denied mid-read.
        } finally {
            openStreams.remove(fis)
            runCatching { fis.close() }
        }
    }

    // ==================== ENGINE 2: SHIZUKU IInputManager.monitorGestureInput ====================

    private fun startInputMonitorFallback() {
        var localMonitor: Any? = null
        var localThread: HandlerThread? = null
        var localReceiver: MonitorInputEventReceiver? = null
        try {
            val iInputManager = resolveIInputManager()
                ?: error("IInputManager unavailable")

            val token = Binder()
            val monitor = invokeMonitorGestureInput(iInputManager, token)
                ?: error("monitorGestureInput returned null")
            localMonitor = monitor

            val channel = extractInputChannel(monitor)
                ?: error("InputMonitor InputChannel unavailable")

            val thread = HandlerThread("ShizukuInputMonitor", Process.THREAD_PRIORITY_URGENT_DISPLAY)
            thread.start()
            localThread = thread

            val receiver = MonitorInputEventReceiver(
                inputChannel = channel,
                looper = thread.looper,
                onMove = onMove,
                onButton = onButton,
                onStatus = { msg ->
                    if (rawSamplesLogged.getAndIncrement() < MAX_RAW_LOG_LINES) {
                        onStatus(msg)
                    }
                }
            )
            localReceiver = receiver

            val committed = synchronized(lifecycleLock) {
                if (!running.get()) {
                    false
                } else {
                    monitorToken = token
                    monitorObject = monitor
                    monitorThread = thread
                    monitorReceiver = receiver
                    true
                }
            }
            if (!committed) {
                runCatching { receiver.dispose() }
                runCatching { monitor.javaClass.getMethod("dispose").invoke(monitor) }
                runCatching { thread.quitSafely() }
                return
            }
            onStatus("V2_MONITOR_STARTED")
        } catch (t: Throwable) {
            val root = t.cause ?: t
            onStatus("V2_MONITOR_FAIL: ${root.javaClass.simpleName}: ${root.message}")
            runCatching { localReceiver?.dispose() }
            if (localMonitor != null) {
                runCatching { localMonitor.javaClass.getMethod("dispose").invoke(localMonitor) }
            }
            runCatching { localThread?.quitSafely() }
            synchronized(lifecycleLock) {
                if (monitorReceiver === localReceiver) monitorReceiver = null
                if (monitorObject === localMonitor) monitorObject = null
                if (monitorThread === localThread) monitorThread = null
                monitorToken = null
            }
        }
    }

    private fun resolveIInputManager(): Any? {
        runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getDeclaredMethod("getService", String::class.java).apply {
                isAccessible = true
            }
            val binder = getService.invoke(null, "input") as? IBinder ?: return@runCatching null
            val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
            val asInterface = stubClass.getDeclaredMethod("asInterface", IBinder::class.java).apply {
                isAccessible = true
            }
            val im = asInterface.invoke(null, binder)
            if (im != null) return im
        }
        return runCatching {
            val imgClass = Class.forName("android.hardware.input.InputManagerGlobal")
            val instance = imgClass.getDeclaredMethod("getInstance").apply {
                isAccessible = true
            }.invoke(null) ?: return@runCatching null
            val mImField = imgClass.getDeclaredField("mIm").apply { isAccessible = true }
            mImField.get(instance)
        }.getOrNull()
    }

    private fun invokeMonitorGestureInput(iInputManager: Any, token: IBinder): Any? {
        val methods = (iInputManager.javaClass.methods.toList() + iInputManager.javaClass.declaredMethods.toList())
            .filter { it.name == "monitorGestureInput" }
            .distinctBy { it.parameterTypes.joinToString(",") { p -> p.name } }

        // Android 14–16 signature: monitorGestureInput(IBinder token, String name, int displayId)
        val threeArgTokenFirst = methods.firstOrNull { m ->
            val p = m.parameterTypes
            p.size == 3 &&
                IBinder::class.java.isAssignableFrom(p[0]) &&
                p[1] == String::class.java &&
                p[2] == Int::class.javaPrimitiveType
        }
        if (threeArgTokenFirst != null) {
            threeArgTokenFirst.isAccessible = true
            return threeArgTokenFirst.invoke(iInputManager, token, MONITOR_NAME, Display.DEFAULT_DISPLAY)
        }

        // Legacy Android 10–13 signature: monitorGestureInput(String name, int displayId)
        val twoArg = methods.firstOrNull { m ->
            val p = m.parameterTypes
            p.size == 2 &&
                p[0] == String::class.java &&
                p[1] == Int::class.javaPrimitiveType
        }
        if (twoArg != null) {
            twoArg.isAccessible = true
            return twoArg.invoke(iInputManager, MONITOR_NAME, Display.DEFAULT_DISPLAY)
        }

        // Defensive variant: monitorGestureInput(String name, int displayId, IBinder token)
        val threeArgTokenLast = methods.firstOrNull { m ->
            val p = m.parameterTypes
            p.size == 3 &&
                p[0] == String::class.java &&
                p[1] == Int::class.javaPrimitiveType &&
                IBinder::class.java.isAssignableFrom(p[2])
        }
        if (threeArgTokenLast != null) {
            threeArgTokenLast.isAccessible = true
            return threeArgTokenLast.invoke(iInputManager, MONITOR_NAME, Display.DEFAULT_DISPLAY, token)
        }

        error("No matching monitorGestureInput method (found=${methods.size})")
    }

    private fun extractInputChannel(monitor: Any): InputChannel? {
        runCatching {
            val getter = monitor.javaClass.getMethod("getInputChannel")
            val res = getter.invoke(monitor)
            if (res is InputChannel) return res
        }
        runCatching {
            val field = monitor.javaClass.getDeclaredField("mInputChannel").apply {
                isAccessible = true
            }
            val res = field.get(monitor)
            if (res is InputChannel) return res
        }
        return null
    }

    /**
     * Pure, JVM-testable binary Linux `struct input_event` parser (little-endian).
     *  - 64-bit (`24` bytes): `type` @ 16 (u16), `code` @ 18 (u16), `value` @ 20 (i32)
     *  - 32-bit (`16` bytes): `type` @ 8  (u16), `code` @ 10 (u16), `value` @ 12 (i32)
     */
    class BinaryInputEventParser(private val is64Bit: Boolean) {
        private val typeOffset = if (is64Bit) 16 else 8
        private val codeOffset = if (is64Bit) 18 else 10
        private val valueOffset = if (is64Bit) 20 else 12
        val packetSize: Int = if (is64Bit) PACKET_SIZE_64 else PACKET_SIZE_32

        private var pendingDx = 0
        private var pendingDy = 0

        fun feedPacket(
            buffer: ByteBuffer,
            onRawMouse: (type: Int, code: Int, value: Int) -> Unit,
            onMove: (dx: Int, dy: Int) -> Unit,
            onButton: (button: Int, isDown: Boolean) -> Unit
        ) {
            if (buffer.limit() < packetSize) return
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            val type = buffer.getShort(typeOffset).toInt() and 0xFFFF
            val code = buffer.getShort(codeOffset).toInt() and 0xFFFF
            val value = buffer.getInt(valueOffset)

            // Completely ignore EV_ABS touchscreen traffic.
            if (type == EV_ABS) return

            when (type) {
                EV_REL -> {
                    when (code) {
                        REL_X -> {
                            onRawMouse(type, code, value)
                            pendingDx += value
                        }
                        REL_Y -> {
                            onRawMouse(type, code, value)
                            pendingDy += value
                        }
                    }
                }
                EV_SYN -> {
                    if (code == SYN_REPORT && (pendingDx != 0 || pendingDy != 0)) {
                        val dx = pendingDx
                        val dy = pendingDy
                        pendingDx = 0
                        pendingDy = 0
                        onMove(dx, dy)
                    }
                }
                EV_KEY -> {
                    val button = when (code) {
                        BTN_LEFT -> MotionEvent.BUTTON_PRIMARY
                        BTN_RIGHT -> MotionEvent.BUTTON_SECONDARY
                        else -> 0
                    }
                    if (button != 0 && (value == 1 || value == 0)) {
                        onRawMouse(type, code, value)
                        onButton(button, value == 1)
                    }
                }
            }
        }
    }

    companion object {
        const val PACKET_SIZE_64 = 24
        const val PACKET_SIZE_32 = 16

        const val EV_SYN = 0
        const val EV_KEY = 1
        const val EV_REL = 2
        const val EV_ABS = 3

        const val SYN_REPORT = 0
        const val REL_X = 0
        const val REL_Y = 1
        const val BTN_LEFT = 272
        const val BTN_RIGHT = 273

        private const val MAX_RAW_LOG_LINES = 3
        private const val MONITOR_NAME = "nexus_mouse"
        private val EVENT_NODE_REGEX = Regex("^event\\d+$")
    }
}
