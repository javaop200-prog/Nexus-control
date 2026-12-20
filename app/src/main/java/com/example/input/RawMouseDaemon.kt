package com.example.input

import android.view.MotionEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Clean-room hardware mouse daemon running inside the privileged Shizuku UserService (UID 2000).
 *
 * Reads kernel input events via `getevent -l`:
 *  - Completely ignores `EV_ABS` touchscreen events so finger touches never feedback into mouse input.
 *  - Parses signed 32-bit hex `REL_X` / `REL_Y` deltas, accumulates until `SYN_REPORT`, and dispatches `(dx, dy)`.
 *  - Parses `BTN_LEFT` / `BTN_MOUSE` -> `LMB (1)` and `BTN_RIGHT` -> `RMB (2)`.
 *  - Emits `"V2_DAEMON_STARTED"` on startup and the first 3 real mouse lines as `"V2_RAW_MOUSE: $line"`.
 */
class RawMouseDaemon(
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onButton: (button: Int, isDown: Boolean) -> Unit,
    private val onStatus: (message: String) -> Unit
) {

    private val running = AtomicBoolean(false)
    @Volatile
    private var workerThread: Thread? = null
    @Volatile
    private var process: Process? = null

    fun isRunning(): Boolean = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val thread = Thread({
            runDaemonLoop()
        }, "v2-raw-mouse-daemon").apply {
            isDaemon = true
            start()
        }
        workerThread = thread
    }

    fun stop() {
        running.set(false)
        val proc = process
        process = null
        runCatching { proc?.destroyForcibly() }
            .onFailure { runCatching { proc?.destroy() } }
        val thread = workerThread
        workerThread = null
        runCatching { thread?.interrupt() }
    }

    private fun runDaemonLoop() {
        val parser = LineParser()
        try {
            val pb = ProcessBuilder("getevent", "-l")
            pb.redirectErrorStream(true)
            val proc = pb.start()
            process = proc
            onStatus("V2_DAEMON_STARTED")

            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    parser.feedLine(
                        line = line,
                        onRawSample = onStatus,
                        onMove = onMove,
                        onButton = onButton
                    )
                }
            }
        } catch (t: Throwable) {
            if (running.get()) {
                onStatus("V2_MOUSE_ERR: ${t.javaClass.simpleName}: ${t.message}")
            }
        } finally {
            running.set(false)
            val proc = process
            process = null
            runCatching { proc?.destroyForcibly() }
                .onFailure { runCatching { proc?.destroy() } }
        }
    }

    class LineParser {
        private var pendingDx = 0
        private var pendingDy = 0
        private var rawLinesLogged = 0

        fun feedLine(
            line: String,
            onRawSample: (String) -> Unit,
            onMove: (dx: Int, dy: Int) -> Unit,
            onButton: (button: Int, isDown: Boolean) -> Unit
        ) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return

            // Completely ignore all touchscreen EV_ABS traffic.
            if (trimmed.contains("EV_ABS")) return

            val tokens = trimmed.split(WHITESPACE_REGEX)
            if (tokens.isEmpty()) return

            if (tokens.any { it == "REL_X" }) {
                val dx = parseSignedHexInt32(tokens.last()) ?: return
                logRawSampleIfNeeded(trimmed, onRawSample)
                pendingDx += dx
                return
            }

            if (tokens.any { it == "REL_Y" }) {
                val dy = parseSignedHexInt32(tokens.last()) ?: return
                logRawSampleIfNeeded(trimmed, onRawSample)
                pendingDy += dy
                return
            }

            if (tokens.any { it == "SYN_REPORT" }) {
                if (pendingDx != 0 || pendingDy != 0) {
                    val dx = pendingDx
                    val dy = pendingDy
                    pendingDx = 0
                    pendingDy = 0
                    onMove(dx, dy)
                }
                return
            }

            val button = when {
                tokens.any { it == "BTN_LEFT" || it == "BTN_MOUSE" } -> MotionEvent.BUTTON_PRIMARY
                tokens.any { it == "BTN_RIGHT" } -> MotionEvent.BUTTON_SECONDARY
                else -> 0
            }
            if (button != 0) {
                val valueToken = tokens.last().uppercase()
                val isDown = when (valueToken) {
                    "DOWN", "1", "00000001" -> true
                    "UP", "0", "00000000" -> false
                    else -> {
                        val parsed = parseSignedHexInt32(valueToken) ?: return
                        parsed != 0
                    }
                }
                logRawSampleIfNeeded(trimmed, onRawSample)
                onButton(button, isDown)
            }
        }

        private fun logRawSampleIfNeeded(line: String, onRawSample: (String) -> Unit) {
            if (rawLinesLogged < MAX_RAW_LOG_LINES) {
                rawLinesLogged++
                onRawSample("V2_RAW_MOUSE: $line")
            }
        }
    }

    companion object {
        private const val MAX_RAW_LOG_LINES = 3
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun parseSignedHexInt32(token: String?): Int? {
            val raw = token?.trim().orEmpty()
            if (raw.isEmpty()) return null
            if (raw.startsWith("-")) {
                return raw.toIntOrNull()
            }
            val cleaned = if (raw.startsWith("0x", ignoreCase = true)) {
                raw.substring(2)
            } else {
                raw
            }
            if (cleaned.isEmpty()) return null
            return runCatching { cleaned.toLong(16).toInt() }.getOrNull()
        }
    }
}
