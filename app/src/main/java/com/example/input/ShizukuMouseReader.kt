package com.example.input

import android.util.Log
import android.view.MotionEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads physical mouse input directly inside the privileged Shizuku UserService (UID 2000 shell)
 * via `getevent -l` on a dedicated daemon thread and dispatches clean accumulated `(dx, dy)` deltas
 * on `EV_SYN SYN_REPORT` along with `BTN_LEFT` / `BTN_RIGHT` / `BTN_MIDDLE` transitions.
 */
class ShizukuMouseReader(
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onButton: (button: Int, isDown: Boolean) -> Unit,
    private val onStatus: (message: String) -> Unit
) {
    private val lock = Any()
    private val running = AtomicBoolean(false)

    @Volatile
    private var readerThread: Thread? = null

    @Volatile
    private var activeProcess: Process? = null

    fun isRunning(): Boolean = running.get()

    fun start() {
        synchronized(lock) {
            if (running.get()) return
            running.set(true)
            val thread = Thread({
                runReaderLoop()
            }, "pc-shizuku-mouse-reader").apply {
                isDaemon = true
                start()
            }
            readerThread = thread
        }
    }

    fun stop() {
        val proc: Process?
        val thread: Thread?
        synchronized(lock) {
            if (!running.getAndSet(false) && activeProcess == null && readerThread == null) {
                return
            }
            proc = activeProcess
            activeProcess = null
            thread = readerThread
            readerThread = null
        }
        runCatching { proc?.destroy() }
        runCatching { proc?.destroyForcibly() }
        runCatching { thread?.interrupt() }
    }

    private fun runReaderLoop() {
        var process: Process? = null
        var reader: BufferedReader? = null
        try {
            process = ProcessBuilder("getevent", "-l")
                .redirectErrorStream(true)
                .start()
            synchronized(lock) {
                if (!running.get()) {
                    runCatching { process.destroyForcibly() }
                    return
                }
                activeProcess = process
            }
            emitStatus("MouseReader: Started getevent -l")

            val parser = GeteventLineParser()
            reader = BufferedReader(InputStreamReader(process.inputStream))
            while (running.get()) {
                val line = reader.readLine() ?: break
                parser.feedLine(
                    line = line,
                    onFirstEvent = {
                        emitStatus("MouseReader: First event received")
                    },
                    onMove = onMove,
                    onButton = onButton
                )
            }

            if (running.get()) {
                val exitCode = runCatching { process.waitFor() }.getOrNull()
                emitStatus("MouseReader: getevent -l ended (exit=${exitCode ?: "unknown"})")
            }
        } catch (t: Throwable) {
            if (running.get()) {
                Log.e(TAG, "getevent -l reader error", t)
                emitStatus("MouseReader: Exception ${t.javaClass.simpleName}: ${t.message ?: "(no message)"}")
            }
        } finally {
            runCatching { reader?.close() }
            synchronized(lock) {
                if (activeProcess === process) {
                    activeProcess = null
                }
                if (readerThread === Thread.currentThread()) {
                    readerThread = null
                }
                running.set(false)
            }
            runCatching { process?.destroy() }
            runCatching { process?.destroyForcibly() }
        }
    }

    private fun emitStatus(message: String) {
        runCatching { onStatus(message) }
    }

    internal class GeteventLineParser {
        private var pendingDx = 0
        private var pendingDy = 0
        private var firstEventReported = false

        fun feedLine(
            line: String,
            onFirstEvent: (() -> Unit)? = null,
            onMove: (dx: Int, dy: Int) -> Unit,
            onButton: (button: Int, isDown: Boolean) -> Unit
        ) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return

            val tokens = trimmed.split(WHITESPACE_REGEX)
            var typeIdx = -1
            for (i in tokens.indices) {
                val tok = tokens[i]
                if (tok == "EV_REL" || tok == "EV_KEY" || tok == "EV_SYN") {
                    typeIdx = i
                    break
                }
            }
            if (typeIdx < 0 || typeIdx + 1 >= tokens.size) return

            val eventType = tokens[typeIdx]
            val eventCode = tokens[typeIdx + 1]
            val eventValue = if (typeIdx + 2 < tokens.size) tokens[typeIdx + 2] else ""

            if (!firstEventReported && (eventType == "EV_REL" || eventType == "EV_KEY")) {
                firstEventReported = true
                onFirstEvent?.invoke()
            }

            when (eventType) {
                "EV_REL" -> {
                    when (eventCode) {
                        "REL_X" -> pendingDx += parseSignedHexInt32(eventValue)
                        "REL_Y" -> pendingDy += parseSignedHexInt32(eventValue)
                    }
                }
                "EV_SYN" -> {
                    if (eventCode == "SYN_REPORT" && (pendingDx != 0 || pendingDy != 0)) {
                        val dx = pendingDx
                        val dy = pendingDy
                        pendingDx = 0
                        pendingDy = 0
                        onMove(dx, dy)
                    }
                }
                "EV_KEY" -> {
                    val buttonMask = when (eventCode) {
                        "BTN_LEFT" -> MotionEvent.BUTTON_PRIMARY
                        "BTN_RIGHT" -> MotionEvent.BUTTON_SECONDARY
                        "BTN_MIDDLE" -> MotionEvent.BUTTON_TERTIARY
                        else -> 0
                    }
                    if (buttonMask != 0) {
                        val isDown = parseKeyDownValue(eventValue) ?: return
                        onButton(buttonMask, isDown)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "ShizukuMouseReader"
        private val WHITESPACE_REGEX = Regex("\\s+")

        /**
         * Parses 32-bit unsigned hex strings produced by `getevent -l` (e.g. `ffffffff` -> -1)
         * into signed 32-bit Kotlin [Int] values without overflowing `String.toInt(16)`.
         */
        fun parseSignedHexInt32(rawHex: String): Int {
            val cleaned = rawHex.trim().removePrefix("0x").removePrefix("0X")
            if (cleaned.isEmpty()) return 0
            return runCatching { cleaned.toLong(16).toInt() }.getOrDefault(0)
        }

        fun parseKeyDownValue(rawValue: String): Boolean? {
            return when (rawValue.trim().uppercase()) {
                "DOWN", "1", "00000001", "0001" -> true
                "UP", "0", "00000000", "0000" -> false
                else -> null
            }
        }
    }
}
