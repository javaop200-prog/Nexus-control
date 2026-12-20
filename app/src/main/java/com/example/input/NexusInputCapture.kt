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
 * Layer 1: Unified Hardware Mouse Capture running inside Shizuku `UserService` (UID 2000 / 0).
 *
 * Strictly single-active-tier (NEVER runs two readers simultaneously):
 *  - Tier A (Primary): Discovers physical mouse event nodes via `/proc/bus/input/devices`
 *    (filtering stanzas with both `mouseN` and `eventX`; falls back to `/dev/input/event*`
 *    if `/proc/bus/input/devices` is unreadable) and reads unbuffered raw Linux
 *    `struct input_event` packets (24 bytes on 64-bit, 16 bytes on 32-bit, little-endian).
 *    Note: No NDK/CMake is configured in this repository, so Tier A uses pure Kotlin
 *    unbuffered `FileInputStream` (ignoring `EV_ABS` touchscreen traffic).
 *  - Tier B (Android 14–16 UID 2000 Fallback): `IInputManager.monitorGestureInput` +
 *    `MonitorInputEventReceiver` on a dedicated `HandlerThread("NexusInputMonitor")`,
 *    calling `pilferPointers()` on genuine physical `SOURCE_MOUSE` button/down gestures
 *    to cancel raw Android mouse-as-touch fallthrough.
 *  - Tier C signal: Emits `CORE_INIT: tier=C_NEEDED ...` when both Tier A and Tier B fail,
 *    signaling the overlay service to activate the early-Neon (`e8bb1e8`) non-focusable
 *    overlay capture surface (`NexusTierCFallbackSurface`).
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class NexusInputCapture(
    private val onMouseDelta: (dx: Int, dy: Int) -> Unit,
    private val onMouseButton: (button: Int, isDown: Boolean) -> Unit,
    private val onStatus: (message: String) -> Unit
) {
    private val lifecycleLock = Any()
    private val running = AtomicBoolean(false)
    private val rawSamplesLogged = AtomicInteger(0)

    private val openStreams = CopyOnWriteArrayList<FileInputStream>()
    private val readerThreads = CopyOnWriteArrayList<Thread>()

    @Volatile
    private var monitorThread: HandlerThread? = null

    @Volatile
    private var monitorReceiver: MonitorInputEventReceiver? = null

    @Volatile
    private var monitorObject: Any? = null

    @Volatile
    private var pilferMethod: java.lang.reflect.Method? = null

    private var monitorToken: IBinder? = null

    fun isRunning(): Boolean = running.get()

    fun start() {
        synchronized(lifecycleLock) {
            if (!running.compareAndSet(false, true)) return
            rawSamplesLogged.set(0)
            val starter = Thread({
                startAutoSelectedTier()
            }, "nexus-input-capture-init").apply {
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
            pilferMethod = null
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

    private fun startAutoSelectedTier() {
        if (!running.get()) return
        val uid = runCatching { Process.myUid() }.getOrDefault(-1)

        // --- Tier A: /proc/bus/input/devices -> unbuffered binary /dev/input/eventX ---
        val tierAResult = tryStartTierADevInput()
        if (!running.get()) return
        if (tierAResult.openedCount > 0) {
            onStatus(
                "CORE_INIT: tier=A uid=$uid earlyMethod=evdev " +
                    "mice=${tierAResult.miceSummary} err=none"
            )
            return
        }

        // --- Tier B: Shizuku IInputManager.monitorGestureInput + pilferPointers() ---
        val tierBErr = tryStartTierBInputMonitor()
        if (!running.get()) return
        if (tierBErr == null) {
            onStatus(
                "CORE_INIT: tier=B uid=$uid earlyMethod=monitorGestureInput+pilfer " +
                    "mice=${tierAResult.miceSummary} err=${tierAResult.errorSummary}"
            )
            return
        }

        // --- Tier C signal: fall back to early Neon e8bb1e8 overlay capture surface ---
        onStatus(
            "CORE_INIT: tier=C_NEEDED uid=$uid earlyMethod=overlay_surface " +
                "mice=${tierAResult.miceSummary} err=${tierAResult.errorSummary}|$tierBErr"
        )
    }

    private data class TierAResult(
        val openedCount: Int,
        val miceSummary: String,
        val errorSummary: String
    )

    private fun tryStartTierADevInput(): TierAResult {
        val procText = runCatching { File("/proc/bus/input/devices").readText() }.getOrNull()
        val mouseNodesFromProc = if (!procText.isNullOrBlank()) {
            parseMouseEventNodes(procText)
        } else {
            emptyList()
        }

        val candidates: List<File>
        val miceSummary: String
        if (mouseNodesFromProc.isNotEmpty()) {
            candidates = mouseNodesFromProc.map { File("/dev/input/$it") }
            miceSummary = mouseNodesFromProc.joinToString(",")
        } else {
            val listed = runCatching { File("/dev/input").listFiles() }.getOrNull()
            if (listed != null) {
                val fallbackNodes = listed
                    .filter { EVENT_NODE_REGEX.matches(it.name) }
                    .sortedBy { it.name.removePrefix("event").toIntOrNull() ?: Int.MAX_VALUE }
                candidates = fallbackNodes
                miceSummary = if (fallbackNodes.isEmpty()) "none" else "scan(${fallbackNodes.size})"
            } else {
                candidates = (0..31).map { File("/dev/input/event$it") }
                miceSummary = "proc_denied"
            }
        }

        var openedCount = 0
        var firstErr = "none"
        val is64Bit = runCatching { Process.is64Bit() }.getOrDefault(true)
        val packetSize = if (is64Bit) PACKET_SIZE_64 else PACKET_SIZE_32

        for (node in candidates) {
            if (!running.get()) break
            if (!runCatching { node.exists() }.getOrDefault(false)) continue
            val fis = try {
                FileInputStream(node)
            } catch (t: Throwable) {
                if (firstErr == "none") {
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
                    }, "nexus-evdev-$nodeName").apply {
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

        val errOut = if (openedCount > 0) "none" else firstErr.ifEmpty { "no_readable_event_nodes" }
        return TierAResult(openedCount, miceSummary, errOut)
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
                            onStatus("CORE_RAW: $nodeName t=$type c=$code v=$value")
                        }
                    },
                    onMove = onMouseDelta,
                    onButton = onMouseButton
                )
            }
        } catch (_: Throwable) {
            // Stream closed on stop() or device unplugged.
        } finally {
            openStreams.remove(fis)
            runCatching { fis.close() }
        }
    }

    private fun tryStartTierBInputMonitor(): String? {
        var localMonitor: Any? = null
        var localThread: HandlerThread? = null
        var localReceiver: MonitorInputEventReceiver? = null
        return try {
            val iInputManager = resolveIInputManager()
                ?: error("IInputManager unavailable")

            val token = Binder()
            val monitor = invokeMonitorGestureInput(iInputManager, token)
                ?: error("monitorGestureInput returned null")
            localMonitor = monitor

            val channel = extractInputChannel(monitor)
                ?: error("InputMonitor InputChannel unavailable")

            val localPilfer = runCatching {
                monitor.javaClass.getMethod("pilferPointers").apply { isAccessible = true }
            }.getOrNull()

            val thread = HandlerThread("NexusInputMonitor", Process.THREAD_PRIORITY_URGENT_DISPLAY)
            thread.start()
            localThread = thread

            val receiver = MonitorInputEventReceiver(
                inputChannel = channel,
                looper = thread.looper,
                onMove = onMouseDelta,
                onButton = onMouseButton,
                onStatus = { msg ->
                    if (rawSamplesLogged.getAndIncrement() < MAX_RAW_LOG_LINES) {
                        onStatus(msg)
                    }
                },
                onPilferMouseGesture = {
                    val m = monitorObject ?: return@MonitorInputEventReceiver
                    val pm = pilferMethod ?: return@MonitorInputEventReceiver
                    runCatching { pm.invoke(m) }
                }
            )
            localReceiver = receiver

            val committed = synchronized(lifecycleLock) {
                if (!running.get()) {
                    false
                } else {
                    monitorToken = token
                    monitorObject = monitor
                    pilferMethod = localPilfer
                    monitorThread = thread
                    monitorReceiver = receiver
                    true
                }
            }
            if (!committed) {
                runCatching { receiver.dispose() }
                runCatching { monitor.javaClass.getMethod("dispose").invoke(monitor) }
                runCatching { thread.quitSafely() }
                return "stopped"
            }
            null
        } catch (t: Throwable) {
            val root = t.cause ?: t
            runCatching { localReceiver?.dispose() }
            if (localMonitor != null) {
                runCatching { localMonitor.javaClass.getMethod("dispose").invoke(localMonitor) }
            }
            runCatching { localThread?.quitSafely() }
            synchronized(lifecycleLock) {
                if (monitorReceiver === localReceiver) monitorReceiver = null
                if (monitorObject === localMonitor) monitorObject = null
                if (monitorThread === localThread) monitorThread = null
                pilferMethod = null
                monitorToken = null
            }
            "${root.javaClass.simpleName}:${root.message}"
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

            // Completely ignore EV_ABS touchscreen events.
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
                        BTN_LEFT, BTN_MOUSE -> MotionEvent.BUTTON_PRIMARY
                        BTN_RIGHT -> MotionEvent.BUTTON_SECONDARY
                        BTN_MIDDLE -> MotionEvent.BUTTON_TERTIARY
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
        const val BTN_MOUSE = 272
        const val BTN_LEFT = 272
        const val BTN_RIGHT = 273
        const val BTN_MIDDLE = 274

        private const val MAX_RAW_LOG_LINES = 3
        private const val MONITOR_NAME = "nexus_mouse"
        private val EVENT_NODE_REGEX = Regex("^event\\d+$")
        private val MOUSE_HANDLER_REGEX = Regex("^mouse\\d+$")
        private val WHITESPACE_REGEX = Regex("\\s+")

        /**
         * Pure, JVM-testable `/proc/bus/input/devices` parser that returns ONLY `eventX`
         * device node names associated with physical mice (`mouseN` handler present),
         * strictly excluding touchscreens and keyboards.
         */
        fun parseMouseEventNodes(procDevicesText: String): List<String> {
            val out = LinkedHashSet<String>()
            val blocks = procDevicesText.split(Regex("\\r?\\n\\r?\\n+"))
            for (block in blocks) {
                var handlersLine: String? = null
                for (rawLine in block.lineSequence()) {
                    val trimmed = rawLine.trim()
                    if (trimmed.startsWith("H: Handlers=")) {
                        handlersLine = trimmed.removePrefix("H: Handlers=").trim()
                        break
                    }
                }
                if (handlersLine.isNullOrEmpty()) continue
                val tokens = handlersLine.split(WHITESPACE_REGEX)
                val hasMouseHandler = tokens.any { MOUSE_HANDLER_REGEX.matches(it) }
                if (!hasMouseHandler) continue
                for (tok in tokens) {
                    if (EVENT_NODE_REGEX.matches(tok)) {
                        out.add(tok)
                    }
                }
            }
            return out.toList()
        }
    }
}
