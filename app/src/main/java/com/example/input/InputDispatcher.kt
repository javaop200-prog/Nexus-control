package com.example.input

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import com.example.model.CameraLookMode
import com.example.model.InputBackendPreference
import com.example.model.KeyMappingCatalog
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.model.OverlaySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

data class InputLogEvent(
    val id: Long,
    val timestampMs: Long,
    val actionLabel: String,
    val keyLabel: String,
    val detail: String,
    val backendTag: String,
    val isDown: Boolean
)

class InputDispatcher(
    private val shizukuBridge: ShizukuBridge
) {
    // Persistent dedicated high-priority HandlerThread for Shizuku InputManager injection.
    // Keeps strict FIFO ordering for KeyEvents, MotionEvents, and frame-paced cursor batching
    // with zero shell/binder process spawning per touch event.
    private val inputThread = HandlerThread(
        "pojav-shizuku-input",
        Process.THREAD_PRIORITY_URGENT_DISPLAY
    ).apply { start() }

    private val inputHandler = Handler(inputThread.looper)

    // Coroutine dispatcher pinned to the exact same HandlerThread for timed sequential macros & pulses
    private val injectionDispatcher = Executor { runnable ->
        inputHandler.post(runnable)
    }.asCoroutineDispatcher()

    private val scope = CoroutineScope(SupervisorJob() + injectionDispatcher)
    private val macroScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val eventIdSeq = AtomicLong(1L)

    // Accessed exclusively on inputThread
    private var heldMouseButtonsMask: Int = 0
    private var lastLmbDownUptimeMs: Long = 0L
    private var lastRmbDownUptimeMs: Long = 0L
    private var suppressedMouseDownMask: Int = 0

    // Live in-memory CPS limiter state updated instantaneously inside slider onValueChange
    @Volatile
    var lmbCpsUnlimited: Boolean = true
        private set
    @Volatile
    var lmbTargetCps: Int = 20
        private set
    @Volatile
    var rmbCpsUnlimited: Boolean = true
        private set
    @Volatile
    var rmbTargetCps: Int = 20
        private set

    // Non-blocking Shizuku click-rate throttle intervals (1000ms / target_CPS; 0L = Unlimited)
    @Volatile
    private var lmbMinClickIntervalMs: Long = 0L
    @Volatile
    private var rmbMinClickIntervalMs: Long = 0L

    private class ActiveMacroRun(
        val mode: MacroExecutionMode,
        val holdUntilRelease: Boolean,
        val isRunning: AtomicBoolean,
        val releaseSignal: CompletableDeferred<Unit> = CompletableDeferred(),
        var job: Job? = null,
        val pressedDownCodes: MutableList<Int> = Collections.synchronizedList(mutableListOf()),
        @Volatile var released: Boolean = false,
        @Volatile var forceCancelled: Boolean = false
    )

    private val macroRunningFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val activeMacroRuns = ConcurrentHashMap<String, ActiveMacroRun>()
    // Accessed exclusively on inputThread
    private val heldKeyboardKeys = HashSet<Int>(16)
    private val heldKeyDownUptimeMs = HashMap<Int, Long>(16)
    private val pendingKeyReleaseRunnables = HashMap<Int, Runnable>(16)

    private val _activeCodes = MutableStateFlow<Set<Int>>(emptySet())
    val activeCodes: StateFlow<Set<Int>> = _activeCodes.asStateFlow()

    private val _recentEvents = MutableStateFlow<List<InputLogEvent>>(emptyList())
    val recentEvents: StateFlow<List<InputLogEvent>> = _recentEvents.asStateFlow()

    val shizukuDiagnostics: StateFlow<ShizukuDiagnostics> = shizukuBridge.diagnostics

    /**
     * Updates non-blocking Shizuku LMB/RMB click-rate limits in real time (zero disk I/O,
     * lock-free volatile writes). Effective minimum click interval is 1000ms / target_CPS
     * when limited, or 0ms when Unlimited is enabled.
     */
    fun updateMouseCpsLimits(
        lmbUnlimited: Boolean,
        lmbMaxCps: Int,
        rmbUnlimited: Boolean,
        rmbMaxCps: Int
    ) {
        val cleanLmb = lmbMaxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
        val cleanRmb = rmbMaxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
        lmbCpsUnlimited = lmbUnlimited
        lmbTargetCps = cleanLmb
        rmbCpsUnlimited = rmbUnlimited
        rmbTargetCps = cleanRmb
        lmbMinClickIntervalMs = computeMinClickIntervalMs(lmbUnlimited, cleanLmb)
        rmbMinClickIntervalMs = computeMinClickIntervalMs(rmbUnlimited, cleanRmb)
    }

    private fun computeMinClickIntervalMs(unlimited: Boolean, maxCps: Int): Long {
        if (unlimited) return 0L
        val clamped = maxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
        return (1000.0 / clamped.toDouble()).roundToLong().coerceAtLeast(1L)
    }

    private fun isUnlimitedForButton(button: Int): Boolean = when (button) {
        MotionEvent.BUTTON_PRIMARY -> lmbCpsUnlimited
        MotionEvent.BUTTON_SECONDARY -> rmbCpsUnlimited
        else -> true
    }

    /**
     * Non-blocking click-rate gate executed strictly on [inputThread].
     * - When Unlimited is enabled, completely bypasses all uptimeMillis() & interval checks.
     * - Drops over-rate LMB/RMB ACTION_DOWN events immediately without sleeping/blocking.
     * - Suppresses the paired ACTION_UP of a dropped ACTION_DOWN to avoid orphan releases.
     * - NEVER throttles genuine ACTION_UP releases for buttons that are currently held down.
     */
    private fun shouldAllowMouseButtonOnInputThread(button: Int, pressed: Boolean): Boolean {
        val isRateLimitedButton =
            button == MotionEvent.BUTTON_PRIMARY || button == MotionEvent.BUTTON_SECONDARY
        if (!isRateLimitedButton) return true

        // Complete Unlimited-mode bypass: zero timestamp queries, zero interval checks
        if (isUnlimitedForButton(button)) {
            suppressedMouseDownMask = suppressedMouseDownMask and button.inv()
            return true
        }

        if (pressed) {
            val minIntervalMs = if (button == MotionEvent.BUTTON_PRIMARY) {
                lmbMinClickIntervalMs
            } else {
                rmbMinClickIntervalMs
            }
            if (minIntervalMs <= 0L) {
                suppressedMouseDownMask = suppressedMouseDownMask and button.inv()
                return true
            }
            val nowMs = SystemClock.uptimeMillis()
            val lastDownMs = if (button == MotionEvent.BUTTON_PRIMARY) {
                lastLmbDownUptimeMs
            } else {
                lastRmbDownUptimeMs
            }
            if (lastDownMs > 0L && (nowMs - lastDownMs) < minIntervalMs) {
                suppressedMouseDownMask = suppressedMouseDownMask or button
                return false
            }
            if (button == MotionEvent.BUTTON_PRIMARY) {
                lastLmbDownUptimeMs = nowMs
            } else {
                lastRmbDownUptimeMs = nowMs
            }
            suppressedMouseDownMask = suppressedMouseDownMask and button.inv()
            return true
        } else {
            val wasSuppressed = (suppressedMouseDownMask and button) != 0
            suppressedMouseDownMask = suppressedMouseDownMask and button.inv()
            // Only skip ACTION_UP if its matching ACTION_DOWN was throttled AND the button isn't held
            if (wasSuppressed && (heldMouseButtonsMask and button) == 0) {
                return false
            }
            return true
        }
    }

    fun sendTestKeyPulse(
        keyCode: Int = KeyEvent.KEYCODE_SPACE,
        onResult: ((success: Boolean, message: String) -> Unit)? = null
    ) {
        scope.launch {
            val prevSandbox = sandboxOnlyMode
            sandboxOnlyMode = false
            val canUseShizuku = shouldUseShizuku()
            var injected = false
            if (canUseShizuku) {
                val downOk = shizukuBridge.injectKeyEvent(keyCode, KeyEvent.ACTION_DOWN, 0)
                delay(45L)
                val upOk = shizukuBridge.injectKeyEvent(keyCode, KeyEvent.ACTION_UP, 0)
                injected = downOk && upOk
            } else {
                val a11y = ControlAccessibilityService.instance
                if (a11y != null) {
                    injected = a11y.dispatchFallbackKey(keyCode, true)
                }
            }
            sandboxOnlyMode = prevSandbox

            val diag = shizukuBridge.diagnostics.value
            val summary = when {
                injected && canUseShizuku -> "Injected SPACE key via ${diag.activeChannel}"
                injected -> "Dispatched via Accessibility fallback"
                else -> diag.lastError ?: "Injection failed — verify Shizuku is running and authorized"
            }
            recordEvent(
                actionLabel = if (injected) "TEST_OK" else "TEST_FAIL",
                keyLabel = KeyMappingCatalog.resolveShortLabel(keyCode),
                detail = summary,
                backendTag = if (canUseShizuku) "SHIZUKU" else "LOCAL",
                isDown = injected
            )
            if (onResult != null) {
                withContext(Dispatchers.Main) {
                    onResult(injected, summary)
                }
            }
        }
    }

    @Volatile
    var backendPreference: InputBackendPreference = InputBackendPreference.AUTO

    @Volatile
    var cameraLookMode: CameraLookMode = CameraLookMode.NATIVE_MOUSE

    @Volatile
    var sandboxOnlyMode: Boolean = false

    /**
     * Only enabled while the Sandbox Key Logger UI is visible. Keeping this false during
     * live gameplay avoids allocating InputLogEvent + copying a 60-element list on every press.
     */
    @Volatile
    var loggingEnabled: Boolean = false

    /**
     * Optional resolver registered by FloatingOverlayService returning the exact screen center
     * `(centerX, centerY)` of a mapped overlay control for `MOUSE_LMB`, `MOUSE_RMB`, or `MOUSE_MMB`.
     */
    @Volatile
    var mappedMouseButtonPointResolver: ((code: Int) -> Pair<Float, Float>?)? = null

    @Volatile
    var touchEngine: NexusTouchEngine? = null

    @Volatile
    var cursorPositionProvider: (() -> Pair<Float, Float>)? = null

    /**
     * Optional verification callback invoked with target `(x, y)`, whether a mapped layout
     * control matched, the isolated `pointerId`, and real injection `ok` result for clicks.
     */
    @Volatile
    var onMouseButtonInjectResult: ((
        button: Int,
        isDown: Boolean,
        x: Int,
        y: Int,
        mapped: Boolean,
        pointerId: Int,
        ok: Boolean
    ) -> Unit)? = null

    /**
     * Optional callback registered by FloatingOverlayService / Sandbox so any button mapped
     * to MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR can toggle the virtual mouse cursor with a single tap.
     */
    @Volatile
    var onToggleVirtualCursor: (() -> Unit)? = null

    /**
     * Optional rate-limited callback fired when Shizuku is inactive and Accessibility fallback
     * receives a non-system keyboard key that requires Shizuku to inject.
     */
    @Volatile
    var onKeyboardRequiresShizukuWarning: ((keyCode: Int, message: String) -> Unit)? = null

    @Volatile
    private var lastKeyboardWarningUptimeMs: Long = 0L

    fun sendControlCombo(
        primaryCode: Int,
        extraCodes: List<Int>,
        pressed: Boolean,
        sourceTag: String = ""
    ) {
        if (extraCodes.isEmpty()) {
            sendControlAction(primaryCode, pressed, sourceTag)
            return
        }
        val cappedExtras = extraCodes.take((OverlayControl.MAX_MACRO_SLOTS - 1).coerceAtLeast(0))
        if (pressed) {
            sendControlAction(primaryCode, true, sourceTag)
            for (i in cappedExtras.indices) {
                sendControlAction(cappedExtras[i], true, sourceTag)
            }
        } else {
            for (i in cappedExtras.lastIndex downTo 0) {
                sendControlAction(cappedExtras[i], false, sourceTag)
            }
            sendControlAction(primaryCode, false, sourceTag)
        }
    }

    fun isMacroRunning(controlId: String): Boolean = macroRunningFlags[controlId]?.get() == true

    /**
     * Executes a macro button sequence in a background coroutine
     * (`CoroutineScope(SupervisorJob() + Dispatchers.Default)`) without blocking the main/UI thread:
     * - Guarded by a per-macro `isRunning` [AtomicBoolean] so rapid accidental double-taps cannot
     *   overlap or corrupt the running sequence, always reset inside a `finally` block.
     * - In [MacroExecutionMode.SIMULTANEOUS], triggers all non-empty key/mouse slots together
     *   with zero delay, holds briefly (or until release when [holdUntilRelease] is true), and
     *   dispatches `ACTION_UP` cleanly for every slot.
     * - In [MacroExecutionMode.SEQUENTIAL], loops through every non-empty slot (up to 10 slots)
     *   from start to finish on a single tap: `ACTION_DOWN` -> `delay(40ms)` -> `ACTION_UP` ->
     *   `delay(nextSlot.delayMs)` for both Shizuku and AccessibilityService backends.
     */
    fun startMacro(
        controlId: String,
        slots: List<MacroSlot>,
        mode: MacroExecutionMode,
        sourceTag: String = "Macro",
        holdUntilRelease: Boolean = (mode == MacroExecutionMode.SIMULTANEOUS)
    ) {
        val safeSlots = filterValidMacroSlots(slots, mode)
        if (safeSlots.isEmpty()) return

        val runningFlag = macroRunningFlags.getOrPut(controlId) { AtomicBoolean(false) }
        if (!runningFlag.compareAndSet(false, true)) {
            return
        }

        val run = ActiveMacroRun(
            mode = mode,
            holdUntilRelease = holdUntilRelease,
            isRunning = runningFlag
        )
        activeMacroRuns[controlId] = run

        run.job = macroScope.launch {
            try {
                runMacroSequenceBody(
                    safeSlots = safeSlots,
                    mode = mode,
                    tapHoldMs = MACRO_TAP_HOLD_MS,
                    releaseSignal = if (holdUntilRelease) run.releaseSignal else null,
                    isForceCancelled = { run.forceCancelled || !isActive },
                    onAction = { code, pressed, _, slotTag ->
                        val label = "$sourceTag:$slotTag"
                        withContext(injectionDispatcher) {
                            if (pressed && run.forceCancelled) return@withContext
                            try {
                                if (pressed) {
                                    if (run.pressedDownCodes.remove(code)) {
                                        executeSingleActionOnInputThread(
                                            code = code,
                                            pressed = false,
                                            sourceTag = label,
                                            bypassMinHold = true,
                                            isMacroPulse = true
                                        )
                                    }
                                    executeSingleActionOnInputThread(
                                        code = code,
                                        pressed = true,
                                        sourceTag = label,
                                        bypassMinHold = true,
                                        isMacroPulse = true
                                    )
                                    if (!isInstantCode(code)) {
                                        run.pressedDownCodes.add(code)
                                    }
                                } else {
                                    run.pressedDownCodes.remove(code)
                                    executeSingleActionOnInputThread(
                                        code = code,
                                        pressed = false,
                                        sourceTag = label,
                                        bypassMinHold = true,
                                        isMacroPulse = true
                                    )
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                runCatching {
                                    Log.w("InputDispatcher", "Macro slot failed ($label, code=$code, pressed=$pressed)", t)
                                }
                                if (loggingEnabled) {
                                    recordEvent(
                                        actionLabel = "WARN",
                                        keyLabel = KeyMappingCatalog.resolveShortLabel(code),
                                        detail = "Macro slot error [$label]: ${t.javaClass.simpleName}",
                                        backendTag = "MACRO",
                                        isDown = false
                                    )
                                }
                            }
                        }
                    },
                    onBatchAction = { batchSlots, pressed, batchTag ->
                        val label = "$sourceTag:$batchTag"
                        withContext(injectionDispatcher) {
                            if (pressed && run.forceCancelled) return@withContext
                            if (pressed) {
                                for (i in batchSlots.indices) {
                                    val code = batchSlots[i].keyCode
                                    val slotLabel = "$label:S${i + 1}"
                                    try {
                                        if (run.pressedDownCodes.remove(code)) {
                                            executeSingleActionOnInputThread(
                                                code = code,
                                                pressed = false,
                                                sourceTag = slotLabel,
                                                bypassMinHold = true,
                                                isMacroPulse = true
                                            )
                                        }
                                        executeSingleActionOnInputThread(
                                            code = code,
                                            pressed = true,
                                            sourceTag = slotLabel,
                                            bypassMinHold = true,
                                            isMacroPulse = true
                                        )
                                        if (!isInstantCode(code)) {
                                            run.pressedDownCodes.add(code)
                                        }
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (t: Throwable) {
                                        runCatching {
                                            Log.w("InputDispatcher", "Macro batch DOWN failed ($slotLabel, code=$code)", t)
                                        }
                                    }
                                }
                            } else {
                                for (i in batchSlots.lastIndex downTo 0) {
                                    val code = batchSlots[i].keyCode
                                    if (isInstantCode(code)) continue
                                    val slotLabel = "$label:S${i + 1}"
                                    try {
                                        run.pressedDownCodes.remove(code)
                                        executeSingleActionOnInputThread(
                                            code = code,
                                            pressed = false,
                                            sourceTag = slotLabel,
                                            bypassMinHold = true,
                                            isMacroPulse = true
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (t: Throwable) {
                                        runCatching {
                                            Log.w("InputDispatcher", "Macro batch UP failed ($slotLabel, code=$code)", t)
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
            } finally {
                withContext(NonCancellable + injectionDispatcher) {
                    runCatching { releaseRunCodesOnInjector(run, "$sourceTag:Release") }
                }
                activeMacroRuns.remove(controlId, run)
                runningFlag.set(false)
            }
        }
    }

    /**
     * Signals finger release or cancellation for an active macro:
     * - For [MacroExecutionMode.SEQUENTIAL], finger `ACTION_UP` does NOT cancel the running
     *   sequence unless [forceCancel] is true (e.g., toggle-off or shutdown).
     * - For [MacroExecutionMode.SIMULTANEOUS], signals release so all held keys emit `ACTION_UP`
     *   cleanly once the minimum press window completes.
     */
    fun releaseMacro(
        controlId: String,
        sourceTag: String = "MacroRelease",
        forceCancel: Boolean = false
    ) {
        val run = activeMacroRuns[controlId] ?: return
        if (run.mode == MacroExecutionMode.SEQUENTIAL && !forceCancel) {
            return
        }
        run.released = true
        run.releaseSignal.complete(Unit)
        if (forceCancel) {
            run.forceCancelled = true
            activeMacroRuns.remove(controlId, run)
            run.job?.cancel()
            inputHandler.post {
                releaseRunCodesOnInjector(run, sourceTag)
                run.isRunning.set(false)
            }
        }
    }

    /**
     * Cancels all running macro jobs (e.g., when HUD hides, Edit Mode opens, or service pauses)
     * and guarantees every pressed key emits `ACTION_UP` before resetting its `isRunning` guard.
     */
    fun cancelAllMacros(sourceTag: String = "CancelMacros") {
        val runs = activeMacroRuns.values.toList()
        if (runs.isEmpty()) return
        activeMacroRuns.clear()
        runs.forEach { run ->
            run.forceCancelled = true
            run.released = true
            run.releaseSignal.complete(Unit)
            run.job?.cancel()
        }
        inputHandler.post {
            runs.forEach { run ->
                releaseRunCodesOnInjector(run, sourceTag)
                run.isRunning.set(false)
            }
        }
    }

    private fun releaseRunCodesOnInjector(run: ActiveMacroRun, sourceTag: String) {
        val codesToRelease = synchronized(run.pressedDownCodes) {
            if (run.pressedDownCodes.isEmpty()) {
                emptyList()
            } else {
                val copy = run.pressedDownCodes.toList()
                run.pressedDownCodes.clear()
                copy
            }
        }
        for (i in codesToRelease.lastIndex downTo 0) {
            executeSingleActionOnInputThread(
                code = codesToRelease[i],
                pressed = false,
                sourceTag = sourceTag,
                bypassMinHold = true,
                isMacroPulse = true
            )
        }
    }

    private fun executeSingleActionOnInputThread(
        code: Int,
        pressed: Boolean,
        sourceTag: String,
        bypassMinHold: Boolean = false,
        isMacroPulse: Boolean = false
    ) {
        if (code == MouseKeyCodes.KEY_NONE || code == MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR) return

        if (!isScrollCode(code)) {
            _activeCodes.update { current ->
                if (pressed) current + code else current - code
            }
        }

        val canUseShizuku = shouldUseShizuku()
        val canUseA11y = shouldUseAccessibilityFallback()
        val backend = when {
            sandboxOnlyMode -> "SANDBOX"
            canUseShizuku -> "SHIZUKU"
            canUseA11y -> "A11Y"
            else -> "LOCAL"
        }

        when (code) {
            MouseKeyCodes.MOUSE_LMB,
            MouseKeyCodes.MOUSE_RMB,
            MouseKeyCodes.MOUSE_MMB -> {
                val button = when (code) {
                    MouseKeyCodes.MOUSE_LMB -> MotionEvent.BUTTON_PRIMARY
                    MouseKeyCodes.MOUSE_RMB -> MotionEvent.BUTTON_SECONDARY
                    else -> MotionEvent.BUTTON_TERTIARY
                }
                val label = when (code) {
                    MouseKeyCodes.MOUSE_LMB -> "LMB"
                    MouseKeyCodes.MOUSE_RMB -> "RMB"
                    else -> "MMB"
                }
                injectMouseButtonOnInputThread(
                    button = button,
                    label = label,
                    pressed = pressed,
                    sourceTag = sourceTag,
                    canUseShizuku = canUseShizuku,
                    canUseA11y = canUseA11y,
                    backend = backend,
                    a11yTapDurationMs = if (isMacroPulse) A11Y_MACRO_TAP_DURATION_MS else A11Y_DEFAULT_TAP_DURATION_MS,
                    bypassMinHold = bypassMinHold
                )
            }
            MouseKeyCodes.MOUSE_SCROLL_UP,
            MouseKeyCodes.MOUSE_SCROLL_DOWN -> {
                if (pressed) {
                    val vScroll = if (code == MouseKeyCodes.MOUSE_SCROLL_UP) 1f else -1f
                    injectMouseScrollOnInputThread(
                        vScroll = vScroll,
                        label = if (vScroll > 0) "Scroll Up" else "Scroll Down",
                        sourceTag = sourceTag,
                        backend = backend
                    )
                }
            }
            else -> {
                if (!sandboxOnlyMode) {
                    injectKeyboardKeyOnInputThread(
                        keyCode = code,
                        pressed = pressed,
                        canUseShizuku = canUseShizuku,
                        canUseA11y = canUseA11y,
                        bypassMinHold = bypassMinHold
                    )
                }
                if (loggingEnabled) {
                    recordEvent(
                        actionLabel = if (pressed) "KEY_DOWN" else "KEY_UP",
                        keyLabel = KeyMappingCatalog.resolveShortLabel(code),
                        detail = "code=$code [$sourceTag]",
                        backendTag = backend,
                        isDown = pressed
                    )
                }
            }
        }
    }

    private fun isInstantCode(code: Int): Boolean {
        return isScrollCode(code) || code == MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR
    }

    fun sendControlAction(code: Int, pressed: Boolean, sourceTag: String = "") {
        if (code == MouseKeyCodes.KEY_NONE) return

        if (code == MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR) {
            if (pressed) {
                onToggleVirtualCursor?.invoke()
                if (loggingEnabled) {
                    recordEvent(
                        actionLabel = "CURSOR",
                        keyLabel = "TOGGLE",
                        detail = if (sourceTag.isNotEmpty()) "[$sourceTag]" else "Virtual Mouse",
                        backendTag = if (sandboxOnlyMode) "SANDBOX" else "OVERLAY",
                        isDown = true
                    )
                }
            }
            return
        }

        // Update active state for UI highlighting and releaseAll() safety
        if (!isScrollCode(code)) {
            _activeCodes.update { current ->
                if (pressed) current + code else current - code
            }
        }

        when (code) {
            MouseKeyCodes.MOUSE_LMB -> dispatchMouseButton(MotionEvent.BUTTON_PRIMARY, "LMB", pressed, sourceTag)
            MouseKeyCodes.MOUSE_RMB -> dispatchMouseButton(MotionEvent.BUTTON_SECONDARY, "RMB", pressed, sourceTag)
            MouseKeyCodes.MOUSE_MMB -> dispatchMouseButton(MotionEvent.BUTTON_TERTIARY, "MMB", pressed, sourceTag)
            MouseKeyCodes.MOUSE_SCROLL_UP -> if (pressed) dispatchMouseScroll(1f, "Scroll Up", sourceTag)
            MouseKeyCodes.MOUSE_SCROLL_DOWN -> if (pressed) dispatchMouseScroll(-1f, "Scroll Down", sourceTag)
            else -> dispatchKey(code, pressed, sourceTag)
        }
    }

    fun releaseAll() {
        val runs = activeMacroRuns.values.toList()
        activeMacroRuns.clear()
        runs.forEach { run ->
            run.forceCancelled = true
            run.released = true
            run.releaseSignal.complete(Unit)
            run.job?.cancel()
        }

        val held = _activeCodes.value.toList()
        held.forEach { code ->
            sendControlAction(code, pressed = false, sourceTag = "ReleaseAll")
        }
        _activeCodes.value = emptySet()
        touchEngine?.releaseAllPointers()
        inputHandler.post {
            runs.forEach { run ->
                releaseRunCodesOnInjector(run, "ReleaseAll")
                run.isRunning.set(false)
            }
            releaseAllHeldKeyboardKeysOnInputThread()
            heldMouseButtonsMask = 0
            suppressedMouseDownMask = 0
        }
    }

    /**
     * Releases all held keys/buttons/camera pointers and blocks briefly until the dedicated
     * [inputThread] has finished flushing them to Shizuku before tearing down the UserService.
     */
    fun releaseAllAndAwait(timeoutMs: Long = 180L) {
        val startMs = SystemClock.uptimeMillis()
        releaseAll()
        if (Looper.myLooper() != inputThread.looper) {
            val latch = CountDownLatch(1)
            if (inputHandler.post { latch.countDown() }) {
                runCatching { latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS) }
            }
        }
        val elapsedMs = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
        val remainingMs = (timeoutMs - elapsedMs).coerceAtLeast(40L)
        touchEngine?.releaseAllPointersAndAwait(timeoutMs = remainingMs)
    }

    fun clearLogs() {
        _recentEvents.value = emptyList()
    }

    fun activeBackendLabel(): String {
        return when {
            sandboxOnlyMode -> "Sandbox Monitor"
            shouldUseShizuku() -> "Shizuku (Shell UID)"
            ControlAccessibilityService.isConnected.value -> "Accessibility Fallback"
            else -> "Local Preview Only"
        }
    }

    /**
     * Must ONLY be called on [inputThread].
     * Holds a pressed key down cleanly with a single ACTION_DOWN (no artificial repeat spam),
     * enforces a minimum 32ms press hold window on quick taps so 30-60Hz 3D game engines reliably
     * capture every key (e.g., Q, E, F, hotbar keys), and always dispatches a clean ACTION_UP
     * with distinct realistic timestamps on finger release or cancel.
     */
    private fun injectKeyboardKeyOnInputThread(
        keyCode: Int,
        pressed: Boolean,
        canUseShizuku: Boolean,
        canUseA11y: Boolean,
        bypassMinHold: Boolean = false
    ) {
        if (pressed) {
            // If a rapid double-tap arrives while the prior tap's minimum-hold release is pending,
            // flush the previous ACTION_UP immediately so the fresh ACTION_DOWN registers cleanly.
            val pendingUp = pendingKeyReleaseRunnables.remove(keyCode)
            if (pendingUp != null) {
                inputHandler.removeCallbacks(pendingUp)
                emitKeyUpNowOnInputThread(keyCode, canUseShizuku, canUseA11y)
            }
            if (!heldKeyboardKeys.add(keyCode)) {
                return
            }
            val metaState = computeMetaState()
            val injected = if (canUseShizuku) {
                shizukuBridge.injectKeyEvent(keyCode, KeyEvent.ACTION_DOWN, metaState)
            } else {
                false
            }
            if (injected) {
                heldKeyDownUptimeMs[keyCode] = SystemClock.uptimeMillis()
            } else {
                heldKeyboardKeys.remove(keyCode)
                heldKeyDownUptimeMs.remove(keyCode)
                if (canUseA11y) {
                    val handledFallback = ControlAccessibilityService.instance?.dispatchFallbackKey(keyCode, true) == true
                    if (!handledFallback) {
                        notifyKeyboardRequiresShizukuWarning(keyCode)
                    }
                }
            }
        } else {
            val downTimeMs = heldKeyDownUptimeMs[keyCode]
            val elapsedMs = if (downTimeMs != null) {
                SystemClock.uptimeMillis() - downTimeMs
            } else {
                MIN_KEY_TAP_HOLD_MS
            }
            if (!bypassMinHold && downTimeMs != null && elapsedMs in 0L until MIN_KEY_TAP_HOLD_MS) {
                val remainingMs = MIN_KEY_TAP_HOLD_MS - elapsedMs
                pendingKeyReleaseRunnables.remove(keyCode)?.let { inputHandler.removeCallbacks(it) }
                val releaseTask = Runnable {
                    pendingKeyReleaseRunnables.remove(keyCode)
                    emitKeyUpNowOnInputThread(keyCode, shouldUseShizuku(), shouldUseAccessibilityFallback())
                }
                pendingKeyReleaseRunnables[keyCode] = releaseTask
                inputHandler.postDelayed(releaseTask, remainingMs)
            } else {
                pendingKeyReleaseRunnables.remove(keyCode)?.let { inputHandler.removeCallbacks(it) }
                emitKeyUpNowOnInputThread(keyCode, canUseShizuku, canUseA11y)
            }
        }
    }

    private fun emitKeyUpNowOnInputThread(
        keyCode: Int,
        canUseShizuku: Boolean,
        canUseA11y: Boolean
    ) {
        heldKeyboardKeys.remove(keyCode)
        heldKeyDownUptimeMs.remove(keyCode)
        val metaState = computeMetaState()
        val injected = if (canUseShizuku) {
            shizukuBridge.injectKeyEvent(keyCode, KeyEvent.ACTION_UP, metaState)
        } else {
            false
        }
        if (!injected && canUseA11y) {
            ControlAccessibilityService.instance?.dispatchFallbackKey(keyCode, false)
        }
    }

    private fun notifyKeyboardRequiresShizukuWarning(keyCode: Int) {
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastKeyboardWarningUptimeMs < KEYBOARD_WARNING_THROTTLE_MS) return
        lastKeyboardWarningUptimeMs = nowMs
        val keyLabel = KeyMappingCatalog.resolveShortLabel(keyCode)
        val message = "Shizuku is required for virtual keyboard keys ($keyLabel) — start & authorize Shizuku."
        if (loggingEnabled) {
            recordEvent(
                actionLabel = "WARN",
                keyLabel = keyLabel,
                detail = message,
                backendTag = "A11Y",
                isDown = false
            )
        }
        onKeyboardRequiresShizukuWarning?.invoke(keyCode, message)
    }

    private fun releaseAllHeldKeyboardKeysOnInputThread() {
        val keysToRelease = LinkedHashSet<Int>(heldKeyboardKeys.size + pendingKeyReleaseRunnables.size)
        keysToRelease.addAll(heldKeyboardKeys)
        for ((code, runnable) in pendingKeyReleaseRunnables) {
            inputHandler.removeCallbacks(runnable)
            keysToRelease.add(code)
        }
        pendingKeyReleaseRunnables.clear()
        heldKeyboardKeys.clear()
        heldKeyDownUptimeMs.clear()

        if (keysToRelease.isEmpty()) return
        val canUseShizuku = shouldUseShizuku()
        val canUseA11y = ControlAccessibilityService.isConnected.value
        for (keyCode in keysToRelease) {
            val injected = if (canUseShizuku) {
                shizukuBridge.injectKeyEvent(keyCode, KeyEvent.ACTION_UP, 0)
            } else {
                false
            }
            if (!injected && canUseA11y) {
                ControlAccessibilityService.instance?.dispatchFallbackKey(keyCode, false)
            }
        }
    }

    private fun dispatchKey(keyCode: Int, pressed: Boolean, sourceTag: String) {
        val canUseShizuku = shouldUseShizuku()
        val canUseA11y = ControlAccessibilityService.isConnected.value

        if (!sandboxOnlyMode) {
            inputHandler.post {
                injectKeyboardKeyOnInputThread(
                    keyCode = keyCode,
                    pressed = pressed,
                    canUseShizuku = canUseShizuku,
                    canUseA11y = canUseA11y
                )
            }
        }

        if (loggingEnabled) {
            val backend = when {
                sandboxOnlyMode -> "SANDBOX"
                canUseShizuku -> "SHIZUKU"
                canUseA11y -> "A11Y"
                else -> "LOCAL"
            }
            recordEvent(
                actionLabel = if (pressed) "KEY_DOWN" else "KEY_UP",
                keyLabel = KeyMappingCatalog.resolveShortLabel(keyCode),
                detail = buildString {
                    append("code=$keyCode")
                    if (sourceTag.isNotEmpty()) append(" [$sourceTag]")
                },
                backendTag = backend,
                isDown = pressed
            )
        }
    }

    private fun dispatchMouseButton(button: Int, label: String, pressed: Boolean, sourceTag: String) {
        val canUseShizuku = shouldUseShizuku()
        val canUseA11y = ControlAccessibilityService.isConnected.value
        val backend = when {
            sandboxOnlyMode -> "SANDBOX"
            canUseShizuku -> "SHIZUKU"
            canUseA11y -> "A11Y"
            else -> "LOCAL"
        }

        if (!sandboxOnlyMode) {
            inputHandler.post {
                if (!shouldAllowMouseButtonOnInputThread(button, pressed)) {
                    return@post
                }
                injectMouseButtonCoreOnInputThread(
                    button = button,
                    label = label,
                    pressed = pressed,
                    sourceTag = sourceTag,
                    canUseShizuku = canUseShizuku,
                    canUseA11y = canUseA11y,
                    backend = backend
                )
            }
        } else if (loggingEnabled) {
            recordEvent(
                actionLabel = if (pressed) "MOUSE_DOWN" else "MOUSE_UP",
                keyLabel = label,
                detail = if (sourceTag.isNotEmpty()) "[$sourceTag]" else "",
                backendTag = backend,
                isDown = pressed
            )
        }
    }

    private fun injectMouseButtonOnInputThread(
        button: Int,
        label: String,
        pressed: Boolean,
        sourceTag: String,
        canUseShizuku: Boolean,
        canUseA11y: Boolean,
        backend: String,
        a11yTapDurationMs: Long = A11Y_DEFAULT_TAP_DURATION_MS,
        bypassMinHold: Boolean = false
    ) {
        if (!sandboxOnlyMode && !shouldAllowMouseButtonOnInputThread(button, pressed)) {
            return
        }
        injectMouseButtonCoreOnInputThread(
            button = button,
            label = label,
            pressed = pressed,
            sourceTag = sourceTag,
            canUseShizuku = canUseShizuku,
            canUseA11y = canUseA11y,
            backend = backend,
            a11yTapDurationMs = a11yTapDurationMs,
            bypassMinHold = bypassMinHold
        )
    }

    private fun injectMouseButtonCoreOnInputThread(
        button: Int,
        label: String,
        pressed: Boolean,
        sourceTag: String,
        canUseShizuku: Boolean,
        canUseA11y: Boolean,
        backend: String,
        a11yTapDurationMs: Long = A11Y_DEFAULT_TAP_DURATION_MS,
        bypassMinHold: Boolean = false
    ) {
        heldMouseButtonsMask = if (pressed) {
            heldMouseButtonsMask or button
        } else {
            heldMouseButtonsMask and button.inv()
        }

        val mappedPoint = mappedMouseButtonPointResolver?.invoke(codeForMouseButton(button))
        val targetPoint = mappedPoint ?: cursorPositionProvider?.invoke()
        val isMapped = mappedPoint != null
        val ptrId = if (isMapped) {
            pointerIdForMappedMouseButton(button)
        } else {
            NexusPointerTable.POINTER_ID_VIRTUAL_CURSOR
        }

        if (!sandboxOnlyMode && canUseShizuku) {
            val engine = touchEngine
            if (engine != null && targetPoint != null) {
                val holdMs = if (bypassMinHold) 0L else NexusPointerTable.MIN_CLICK_HOLD_MS
                val tx = targetPoint.first
                val ty = targetPoint.second
                val callback = onMouseButtonInjectResult
                engine.setPointer(
                    pointerId = ptrId,
                    x = tx,
                    y = ty,
                    pressed = pressed,
                    minHoldMs = holdMs,
                    onResult = if (callback != null) {
                        { ok -> callback(button, pressed, tx.toInt(), ty.toInt(), isMapped, ptrId, ok) }
                    } else {
                        null
                    }
                )
            } else {
                onMouseButtonInjectResult?.invoke(
                    button,
                    pressed,
                    targetPoint?.first?.toInt() ?: -1,
                    targetPoint?.second?.toInt() ?: -1,
                    isMapped,
                    ptrId,
                    false
                )
            }
        } else if (pressed && !sandboxOnlyMode && canUseA11y) {
            val a11yPt = targetPoint ?: (640f to 360f)
            val ok = ControlAccessibilityService.instance?.dispatchTapAt(
                a11yPt.first,
                a11yPt.second,
                durationMs = a11yTapDurationMs
            ) == true
            onMouseButtonInjectResult?.invoke(button, true, a11yPt.first.toInt(), a11yPt.second.toInt(), isMapped, ptrId, ok)
        } else if (!sandboxOnlyMode) {
            onMouseButtonInjectResult?.invoke(
                button,
                pressed,
                targetPoint?.first?.toInt() ?: -1,
                targetPoint?.second?.toInt() ?: -1,
                isMapped,
                ptrId,
                false
            )
        }

        if (loggingEnabled) {
            val px = targetPoint?.first?.toInt() ?: 0
            val py = targetPoint?.second?.toInt() ?: 0
            recordEvent(
                actionLabel = if (pressed) "MOUSE_DOWN" else "MOUSE_UP",
                keyLabel = label,
                detail = "($px,$py)${if (sourceTag.isNotEmpty()) " [$sourceTag]" else ""}",
                backendTag = backend,
                isDown = pressed
            )
        }
    }

    private fun codeForMouseButton(button: Int): Int = when (button) {
        MotionEvent.BUTTON_PRIMARY -> MouseKeyCodes.MOUSE_LMB
        MotionEvent.BUTTON_SECONDARY -> MouseKeyCodes.MOUSE_RMB
        else -> MouseKeyCodes.MOUSE_MMB
    }

    private fun pointerIdForMappedMouseButton(button: Int): Int = when (button) {
        MotionEvent.BUTTON_PRIMARY -> KeyEventMetadata.MAPPED_LMB_POINTER_ID
        MotionEvent.BUTTON_SECONDARY -> KeyEventMetadata.MAPPED_RMB_POINTER_ID
        else -> KeyEventMetadata.MAPPED_MMB_POINTER_ID
    }

    private fun dispatchMouseScroll(vScroll: Float, label: String, sourceTag: String = "") {
        val canUseShizuku = shouldUseShizuku()
        val backend = if (sandboxOnlyMode) "SANDBOX" else if (canUseShizuku) "SHIZUKU" else "LOCAL"
        if (loggingEnabled) {
            recordEvent(
                actionLabel = "SCROLL",
                keyLabel = label,
                detail = buildString {
                    append("vScroll=${if (vScroll > 0) "+1" else "-1"}")
                    if (sourceTag.isNotEmpty()) append(" [$sourceTag]")
                },
                backendTag = backend,
                isDown = true
            )
        }
    }

    private fun injectMouseScrollOnInputThread(
        vScroll: Float,
        label: String,
        sourceTag: String,
        backend: String
    ) {
        if (loggingEnabled) {
            recordEvent(
                actionLabel = "SCROLL",
                keyLabel = label,
                detail = "vScroll=${if (vScroll > 0) "+1" else "-1"} [$sourceTag]",
                backendTag = backend,
                isDown = true
            )
        }
    }

    private fun shouldUseShizuku(): Boolean {
        return when (backendPreference) {
            InputBackendPreference.ACCESSIBILITY -> false
            InputBackendPreference.SHIZUKU, InputBackendPreference.AUTO -> shizukuBridge.isReadyOrConnecting()
        }
    }

    private fun shouldUseAccessibilityFallback(): Boolean {
        if (!ControlAccessibilityService.isConnected.value) return false
        return backendPreference == InputBackendPreference.ACCESSIBILITY ||
            backendPreference == InputBackendPreference.AUTO
    }

    private fun computeMetaState(): Int {
        var meta = 0
        val active = _activeCodes.value
        if (KeyEvent.KEYCODE_SHIFT_LEFT in active) {
            meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        }
        if (KeyEvent.KEYCODE_SHIFT_RIGHT in active) {
            meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_RIGHT_ON
        }
        if (KeyEvent.KEYCODE_CTRL_LEFT in active) {
            meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        }
        if (KeyEvent.KEYCODE_CTRL_RIGHT in active) {
            meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_RIGHT_ON
        }
        if (KeyEvent.KEYCODE_ALT_LEFT in active) {
            meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        }
        if (KeyEvent.KEYCODE_ALT_RIGHT in active) {
            meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        }
        if (KeyEvent.KEYCODE_META_LEFT in active) {
            meta = meta or KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        }
        if (KeyEvent.KEYCODE_META_RIGHT in active) {
            meta = meta or KeyEvent.META_META_ON or KeyEvent.META_META_RIGHT_ON
        }
        return KeyEvent.normalizeMetaState(meta)
    }

    private fun isScrollCode(code: Int): Boolean {
        return code == MouseKeyCodes.MOUSE_SCROLL_UP || code == MouseKeyCodes.MOUSE_SCROLL_DOWN
    }

    private fun recordEvent(
        actionLabel: String,
        keyLabel: String,
        detail: String,
        backendTag: String,
        isDown: Boolean
    ) {
        val entry = InputLogEvent(
            id = eventIdSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            actionLabel = actionLabel,
            keyLabel = keyLabel,
            detail = detail,
            backendTag = backendTag,
            isDown = isDown
        )
        _recentEvents.update { prev ->
            (listOf(entry) + prev).take(MAX_LOG_ENTRIES)
        }
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 60
        private const val MIN_KEY_TAP_HOLD_MS = 32L
        internal const val MIN_CLICK_PULSE_HOLD_MS = 45L
        internal const val MACRO_TAP_HOLD_MS = 40L
        private const val A11Y_DEFAULT_TAP_DURATION_MS = 45L
        private const val A11Y_MACRO_TAP_DURATION_MS = 40L
        private const val KEYBOARD_WARNING_THROTTLE_MS = 4500L
    }
}

internal fun filterValidMacroSlots(
    slots: List<MacroSlot>,
    mode: MacroExecutionMode
): List<MacroSlot> {
    return slots
        .filter { it.keyCode != MouseKeyCodes.KEY_NONE && it.keyCode != MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR }
        .take(OverlayControl.MAX_MACRO_SLOTS)
        .map { slot ->
            slot.copy(
                delayMs = if (mode == MacroExecutionMode.SIMULTANEOUS) {
                    0
                } else {
                    slot.delayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
                }
            )
        }
}

/**
 * Pure, unit-testable macro runner implementing:
 *  - Atomic `isRunning` guard with guaranteed `finally` reset (never overlaps on rapid double-taps).
 *  - Simultaneous zero-latency burst mode vs sequential `for` loop with per-slot `delay(slot.delayMs)`.
 *  - Clean `ACTION_DOWN` + `delay(tapHoldMs)` + `ACTION_UP` per non-instant key slot.
 */
internal suspend fun executeMacroSequence(
    slots: List<MacroSlot>,
    mode: MacroExecutionMode,
    isRunning: AtomicBoolean,
    tapHoldMs: Long = InputDispatcher.MACRO_TAP_HOLD_MS,
    releaseSignal: CompletableDeferred<Unit>? = null,
    isForceCancelled: () -> Boolean = { false },
    onAction: suspend (keyCode: Int, pressed: Boolean, slotIndex: Int, slotTag: String) -> Unit,
    onBatchAction: suspend (batchSlots: List<MacroSlot>, pressed: Boolean, batchTag: String) -> Unit = { batch, pressed, tag ->
        val indices = if (pressed) batch.indices else batch.lastIndex downTo 0
        for (i in indices) {
            onAction(batch[i].keyCode, pressed, i, "$tag:S${i + 1}")
        }
    }
): Boolean {
    val safeSlots = filterValidMacroSlots(slots, mode)
    if (safeSlots.isEmpty()) return false
    if (!isRunning.compareAndSet(false, true)) return false
    return try {
        runMacroSequenceBody(
            safeSlots = safeSlots,
            mode = mode,
            tapHoldMs = tapHoldMs,
            releaseSignal = releaseSignal,
            isForceCancelled = isForceCancelled,
            onAction = onAction,
            onBatchAction = onBatchAction
        )
        true
    } finally {
        isRunning.set(false)
    }
}

private suspend fun runMacroSequenceBody(
    safeSlots: List<MacroSlot>,
    mode: MacroExecutionMode,
    tapHoldMs: Long,
    releaseSignal: CompletableDeferred<Unit>?,
    isForceCancelled: () -> Boolean,
    onAction: suspend (keyCode: Int, pressed: Boolean, slotIndex: Int, slotTag: String) -> Unit,
    onBatchAction: suspend (batchSlots: List<MacroSlot>, pressed: Boolean, batchTag: String) -> Unit
) {
    when (mode) {
        MacroExecutionMode.SIMULTANEOUS -> {
            if (isForceCancelled()) return
            onBatchAction(safeSlots, true, "SIM")
            delay(tapHoldMs.coerceAtLeast(1L))
            if (!isForceCancelled() && releaseSignal != null && !releaseSignal.isCompleted) {
                releaseSignal.await()
            }
            onBatchAction(safeSlots, false, "SIM")
        }
        MacroExecutionMode.SEQUENTIAL -> {
            for (i in safeSlots.indices) {
                if (isForceCancelled()) break
                val slot = safeSlots[i]
                val code = slot.keyCode
                val slotDelayMs = if (i > 0) slot.delayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS).toLong() else 0L
                val slotTag = "S${i + 1}${if (slotDelayMs > 0L) "+${slotDelayMs}ms" else ""}"
                onAction(code, true, i, slotTag)
                val isInstant = code == MouseKeyCodes.MOUSE_SCROLL_UP ||
                    code == MouseKeyCodes.MOUSE_SCROLL_DOWN ||
                    code == MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR
                if (!isInstant) {
                    delay(tapHoldMs.coerceAtLeast(1L))
                    onAction(code, false, i, slotTag)
                }
                if (i < safeSlots.lastIndex) {
                    if (isForceCancelled()) break
                    val nextDelayMs = safeSlots[i + 1].delayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS).toLong()
                    if (nextDelayMs > 0L) {
                        delay(nextDelayMs)
                    }
                }
            }
        }
    }
}
