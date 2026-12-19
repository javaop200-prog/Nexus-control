package com.example.input

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Virtual USB HID Keyboard driver backed by Linux `/dev/uinput` via Android's privileged
 * `/system/bin/uinput` command (running inside the Shizuku UID 2000 shell / UID 0 root service).
 *
 * Lifecycle guarantees:
 *  - Starts disabled (`enabled = false`) so merely binding Shizuku never attaches a virtual
 *    USB keyboard or suppresses Android's on-screen soft keyboard (IME).
 *  - Only creates the `/dev/uinput` device when explicitly enabled via [setEnabled] (`true`)
 *    while the floating overlay is active in Play Mode.
 *  - On [setEnabled] (`false`), [disconnect], or [destroy], releases all held keys, sends EOF
 *    to close `/dev/uinput` cleanly, and forcefully terminates + awaits `/system/bin/uinput`
 *    so Android immediately fires `DEVICE_REMOVED` and restores the system soft keyboard (IME).
 */
class UinputKeyboardDriver {

    private val lock = Any()

    @Volatile
    private var enabled: Boolean = false

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var registered: Boolean = false
    private var nextRetryAllowedAtMs: Long = 0L

    private val heldScanCodes = HashSet<Int>(16)

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var virtualDeviceId: Int = -1
        private set

    fun isEnabled(): Boolean = enabled

    fun isActive(): Boolean = synchronized(lock) {
        enabled && registered && isProcessAliveLocked()
    }

    /**
     * Enables or disables the virtual USB HID keyboard.
     * Passing `false` immediately releases all held keys, closes `/dev/uinput`, and terminates
     * the `/system/bin/uinput` process so Android restores the on-screen soft keyboard (IME).
     */
    fun setEnabled(enable: Boolean): Boolean = synchronized(lock) {
        enabled = enable
        if (!enable) {
            releaseAllKeysLocked()
            teardownLocked(errorReason = null, waitForProcessExit = true)
            nextRetryAllowedAtMs = 0L
            lastError = null
            KeyEventMetadata.invalidateDeviceIdCache()
            return true
        }
        if (registered && isProcessAliveLocked()) {
            return true
        }
        nextRetryAllowedAtMs = 0L
        return startLocked(SystemClock.uptimeMillis())
    }

    /**
     * Ensures the persistent `/system/bin/uinput` virtual USB keyboard is started and registered
     * when [enabled] is true. Safe to call repeatedly; throttles retries after failures.
     */
    fun ensureStarted(): Boolean = synchronized(lock) {
        if (!enabled) return false
        if (registered && isProcessAliveLocked()) {
            return true
        }
        val now = SystemClock.uptimeMillis()
        if (now < nextRetryAllowedAtMs) {
            return false
        }
        return startLocked(now)
    }

    /**
     * Injects a hardware Linux EVDEV keyboard press or release event through the virtual USB
     * keyboard. Returns `true` if delivered to the kernel `uinput` stream, or `false` if disabled
     * or unavailable so the caller immediately falls back to `InputManager.injectInputEvent()`.
     */
    fun injectKey(scanCode: Int, pressed: Boolean): Boolean {
        if (!enabled) return false
        if (scanCode !in MIN_KEYBOARD_SCANCODE..MAX_KEYBOARD_SCANCODE) return false
        return synchronized(lock) {
            if (!enabled) return false
            if (!registered || !isProcessAliveLocked()) {
                val now = SystemClock.uptimeMillis()
                if (now < nextRetryAllowedAtMs || !startLocked(now)) {
                    return false
                }
            }

            if (pressed) {
                // Physical keys remain down in kernel state until value=0 is sent;
                // never spam duplicate EV_KEY value=1 events for an already-held key.
                if (!heldScanCodes.add(scanCode)) {
                    return true
                }
            } else {
                heldScanCodes.remove(scanCode)
            }

            val value = if (pressed) 1 else 0
            val ok = writeCommandLocked(
                "{\"id\":$DEVICE_ID,\"command\":\"inject\",\"events\":[$EV_KEY,$scanCode,$value,$EV_SYN,$SYN_REPORT,0]}"
            )
            if (!ok) {
                if (pressed) {
                    heldScanCodes.remove(scanCode)
                }
                teardownLocked(errorReason = "uinput pipe write failed", waitForProcessExit = true)
                return false
            }
            true
        }
    }

    /**
     * Releases every currently held Linux scan code on the virtual USB keyboard.
     */
    fun releaseAllKeys() {
        synchronized(lock) {
            releaseAllKeysLocked()
        }
    }

    /**
     * Immediately disconnects and destroys the virtual USB HID keyboard device without waiting
     * for process exit of the parent service, restoring Android's on-screen IME right away.
     */
    fun disconnect() {
        setEnabled(false)
    }

    /**
     * Releases all held keys, closes `/dev/uinput`, and forcefully awaits child termination.
     */
    fun destroy() {
        setEnabled(false)
    }

    private fun startLocked(nowMs: Long): Boolean {
        teardownLocked(errorReason = null, waitForProcessExit = true)

        val binaryPath = findUinputBinary()
        if (binaryPath == null) {
            lastError = "/system/bin/uinput binary not found"
            nextRetryAllowedAtMs = nowMs + UNAVAILABLE_BACKOFF_MS
            return false
        }

        val scanCodes = KeyEventMetadata.allKeyboardScanCodes()
        if (scanCodes.isEmpty()) {
            lastError = "No keyboard scan codes configured"
            nextRetryAllowedAtMs = nowMs + UNAVAILABLE_BACKOFF_MS
            return false
        }

        return try {
            val proc = ProcessBuilder(binaryPath, "-")
                .redirectErrorStream(false)
                .start()
            val stdin = BufferedWriter(
                OutputStreamWriter(proc.outputStream, StandardCharsets.UTF_8)
            )
            process = proc
            writer = stdin

            val stderrLines = StringBuilder()
            startStreamDrainer(proc.inputStream, "pc-uinput-out", null)
            startStreamDrainer(proc.errorStream, "pc-uinput-err", stderrLines)

            // UI_SET_EVBIT (100) MUST appear first in configuration before UI_SET_KEYBIT (101)
            // because AOSP cmds/uinput applies ioctls sequentially in array order.
            val registerJson = buildRegisterJson(scanCodes)
            stdin.write(registerJson)
            stdin.newLine()
            stdin.flush()

            // Wait briefly for kernel uinput device creation and EventHub enumeration while
            // verifying the process stays alive and emits no SELinux/permission failure.
            var detectedId = -1
            val deadline = SystemClock.uptimeMillis() + STARTUP_VERIFY_WINDOW_MS
            while (SystemClock.uptimeMillis() < deadline) {
                if (!enabled) {
                    teardownLocked(errorReason = null, waitForProcessExit = true)
                    return false
                }
                if (!isProcessAlive(proc)) {
                    val errText = synchronized(stderrLines) { stderrLines.toString().trim() }
                    teardownLocked(
                        errorReason = errText.ifEmpty { "uinput exited during device registration" },
                        waitForProcessExit = false
                    )
                    nextRetryAllowedAtMs = SystemClock.uptimeMillis() + RETRY_BACKOFF_MS
                    return false
                }
                val errSnapshot = synchronized(stderrLines) { stderrLines.toString() }
                if (isFatalUinputError(errSnapshot)) {
                    teardownLocked(errorReason = errSnapshot.trim().take(160), waitForProcessExit = true)
                    nextRetryAllowedAtMs = SystemClock.uptimeMillis() + RETRY_BACKOFF_MS
                    return false
                }
                detectedId = findRegisteredInputDeviceId()
                if (detectedId > 0) {
                    break
                }
                SystemClock.sleep(STARTUP_POLL_INTERVAL_MS)
            }

            if (!enabled || !isProcessAlive(proc)) {
                val errText = synchronized(stderrLines) { stderrLines.toString().trim() }
                teardownLocked(
                    errorReason = if (enabled) errText.ifEmpty { "uinput process terminated unexpectedly" } else null,
                    waitForProcessExit = true
                )
                if (enabled) {
                    nextRetryAllowedAtMs = SystemClock.uptimeMillis() + RETRY_BACKOFF_MS
                }
                return false
            }

            val finalErr = synchronized(stderrLines) { stderrLines.toString() }
            if (isFatalUinputError(finalErr)) {
                teardownLocked(errorReason = finalErr.trim().take(160), waitForProcessExit = true)
                nextRetryAllowedAtMs = SystemClock.uptimeMillis() + RETRY_BACKOFF_MS
                return false
            }

            registered = true
            virtualDeviceId = detectedId
            lastError = null
            KeyEventMetadata.invalidateDeviceIdCache()
            true
        } catch (t: Throwable) {
            teardownLocked(
                errorReason = "uinput startup failed: ${t.javaClass.simpleName}: ${t.message}",
                waitForProcessExit = true
            )
            nextRetryAllowedAtMs = SystemClock.uptimeMillis() + RETRY_BACKOFF_MS
            false
        }
    }

    private fun buildRegisterJson(scanCodes: List<Int>): String {
        val keysCsv = scanCodes.joinToString(",")
        return buildString(keysCsv.length + 220) {
            append("{\"id\":")
            append(DEVICE_ID)
            append(",\"type\":\"uinput\",\"command\":\"register\",\"name\":\"")
            append(DEVICE_NAME)
            append("\",\"vid\":")
            append(USB_VENDOR_ID)
            append(",\"pid\":")
            append(USB_PRODUCT_ID)
            append(",\"bus\":\"usb\",\"configuration\":[{\"type\":")
            append(UI_SET_EVBIT)
            append(",\"data\":[")
            append(EV_SYN)
            append(',')
            append(EV_KEY)
            append("]},{\"type\":")
            append(UI_SET_KEYBIT)
            append(",\"data\":[")
            append(keysCsv)
            append("]}]}")
        }
    }

    private fun writeCommandLocked(line: String): Boolean {
        val out = writer ?: return false
        if (!isProcessAliveLocked()) return false
        return try {
            out.write(line)
            out.newLine()
            out.flush()
            true
        } catch (t: Throwable) {
            lastError = "uinput write error: ${t.javaClass.simpleName}: ${t.message}"
            false
        }
    }

    private fun releaseAllKeysLocked() {
        if (!registered || !isProcessAliveLocked() || heldScanCodes.isEmpty()) {
            heldScanCodes.clear()
            return
        }
        val snapshot = heldScanCodes.toList()
        heldScanCodes.clear()
        for (scanCode in snapshot) {
            if (!writeCommandLocked(
                    "{\"id\":$DEVICE_ID,\"command\":\"inject\",\"events\":[$EV_KEY,$scanCode,0,$EV_SYN,$SYN_REPORT,0]}"
                )
            ) {
                break
            }
        }
    }

    private fun teardownLocked(errorReason: String?, waitForProcessExit: Boolean) {
        registered = false
        virtualDeviceId = -1
        heldScanCodes.clear()
        if (errorReason != null) {
            lastError = errorReason
            nextRetryAllowedAtMs = SystemClock.uptimeMillis() + RETRY_BACKOFF_MS
        }

        // Closing stdin sends EOF to `/system/bin/uinput -`, instructing it to cleanly run
        // UI_DEV_DESTROY and close the `/dev/uinput` file descriptor before exiting.
        runCatching { writer?.flush() }
        runCatching { writer?.close() }
        writer = null

        val proc = process
        process = null
        if (proc != null) {
            if (waitForProcessExit) {
                awaitExit(proc, EOF_GRACE_WAIT_MS)
            }
            if (isProcessAlive(proc)) {
                runCatching { proc.destroy() }
                if (waitForProcessExit) {
                    awaitExit(proc, SIGTERM_WAIT_MS)
                }
            }
            if (isProcessAlive(proc)) {
                runCatching { proc.destroyForcibly() }
                if (waitForProcessExit) {
                    awaitExit(proc, SIGKILL_WAIT_MS)
                }
            }
            runCatching { proc.inputStream.close() }
            runCatching { proc.errorStream.close() }
            runCatching { proc.outputStream.close() }
        }
        KeyEventMetadata.invalidateDeviceIdCache()
    }

    private fun awaitExit(proc: Process, timeoutMs: Long) {
        if (!isProcessAlive(proc)) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                val deadline = SystemClock.uptimeMillis() + timeoutMs
                while (isProcessAlive(proc) && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(10L)
                }
            }
        }
    }

    private fun isProcessAliveLocked(): Boolean {
        val proc = process ?: return false
        return isProcessAlive(proc)
    }

    private fun isProcessAlive(proc: Process): Boolean {
        return try {
            proc.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }
    }

    private fun startStreamDrainer(
        stream: java.io.InputStream,
        threadName: String,
        sink: StringBuilder?
    ) {
        Thread({
            runCatching {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (sink != null && line.isNotBlank()) {
                            synchronized(sink) {
                                if (sink.length < 512) {
                                    if (sink.isNotEmpty()) sink.append("; ")
                                    sink.append(line.trim())
                                }
                            }
                        }
                    }
                }
            }
        }, threadName).apply {
            isDaemon = true
            start()
        }
    }

    private fun isFatalUinputError(errText: String): Boolean {
        if (errText.isBlank()) return false
        val lower = errText.lowercase()
        return lower.contains("permission denied") ||
            lower.contains("failed to open") ||
            lower.contains("cannot open") ||
            lower.contains("could not open") ||
            lower.contains("error") ||
            lower.contains("exception") ||
            lower.contains("usage:")
    }

    private fun findRegisteredInputDeviceId(): Int {
        return runCatching {
            val ids = InputDevice.getDeviceIds() ?: return -1
            for (id in ids) {
                if (id <= 0) continue
                val dev = InputDevice.getDevice(id) ?: continue
                if (dev.name == DEVICE_NAME) {
                    return id
                }
            }
            -1
        }.getOrDefault(-1)
    }

    private fun findUinputBinary(): String? {
        for (path in UINPUT_BINARY_CANDIDATES) {
            val f = File(path)
            if (f.exists() && f.canExecute()) {
                return path
            }
        }
        return null
    }

    companion object {
        const val DEVICE_NAME = "Nexus Control USB Keyboard"
        private const val DEVICE_ID = 1
        private const val USB_VENDOR_ID = 0x18D1   // Standard Google USB VID
        private const val USB_PRODUCT_ID = 0x4EE7  // Standard Android USB HID PID

        // Linux uinput ioctl command numbers recognized by AOSP /system/bin/uinput
        private const val UI_SET_EVBIT = 100
        private const val UI_SET_KEYBIT = 101

        // Linux input_event type & sync constants
        private const val EV_SYN = 0
        private const val EV_KEY = 1
        private const val SYN_REPORT = 0

        // Standard Linux keyboard scan code range (1..248; excludes BTN_MISC / BTN_GAMEPAD >= 256)
        const val MIN_KEYBOARD_SCANCODE = 1
        const val MAX_KEYBOARD_SCANCODE = 248

        private const val STARTUP_VERIFY_WINDOW_MS = 220L
        private const val STARTUP_POLL_INTERVAL_MS = 20L
        private const val EOF_GRACE_WAIT_MS = 80L
        private const val SIGTERM_WAIT_MS = 50L
        private const val SIGKILL_WAIT_MS = 120L
        private const val RETRY_BACKOFF_MS = 10_000L
        private const val UNAVAILABLE_BACKOFF_MS = 60_000L

        private val UINPUT_BINARY_CANDIDATES = arrayOf(
            "/system/bin/uinput",
            "/system/xbin/uinput",
            "/vendor/bin/uinput"
        )
    }
}
