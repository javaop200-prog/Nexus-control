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
import kotlin.math.abs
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

    // 60–120Hz display refresh-rate paced cursor batching accumulator (zero per-touch allocations)
    private val moveBatchLock = Any()
    @Volatile
    private var cursorFrameIntervalMs: Long = 16L
    private var lastCursorFlushUptimeMs: Long = 0L
    private var cursorTickScheduled: Boolean = false
    private var hasPendingMove: Boolean = false
    private var pendingMoveX: Float = 640f
    private var pendingMoveY: Float = 360f
    private var pendingMoveDx: Float = 0f
    private var pendingMoveDy: Float = 0f
    private var pendingMoveSendRelative: Boolean = false

    // Accessed exclusively on inputThread
    private var activeMouseButtonMask: Int = 0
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

    private val cursorFlushRunnable = Runnable {
        flushPendingCursorMoveOnInputThread(updateTimestamp = true)
    }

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
    private val activeMappedTouchButtons = HashMap<Int, Pair<Float, Float>>(4)
    private val mappedTouchDownUptimeMs = HashMap<Int, Long>(4)
    private val pendingMappedTouchReleaseRunnables = HashMap<Int, Runnable>(4)
    private val pressedMappedMouseButtons = HashSet<Int>(4)

    @Volatile
    var isCameraTouchActive: Boolean = false
        private set

    private val _activeCodes = MutableStateFlow<Set<Int>>(emptySet())
    val activeCodes: StateFlow<Set<Int>> = _activeCodes.asStateFlow()

    private val _recentEvents = MutableStateFlow<List<InputLogEvent>>(emptyList())
    val recentEvents: StateFlow<List<InputLogEvent>> = _recentEvents.asStateFlow()

    val shizukuDiagnostics: StateFlow<ShizukuDiagnostics> = shizukuBridge.diagnostics

    /**
     * Paces batched cursor ACTION_HOVER_MOVE / ACTION_MOVE injection to the active display
     * refresh rate (clamped to 60–120Hz => 8ms–17ms per frame).
     */
    fun updateDisplayRefreshRate(refreshRateHz: Float) {
        val clampedHz = refreshRateHz.takeIf { it.isFinite() && it > 1f }?.coerceIn(60f, 120f) ?: 60f
        cursorFrameIntervalMs = (1000f / clampedHz).roundToLong().coerceIn(8L, 17L)
    }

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
            if (wasSuppressed && (activeMouseButtonMask and button) == 0) {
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
    var mcMouseButtonInterceptor: ((button: Int, pressed: Boolean) -> Boolean)? = null

    @Volatile
    var mcMouseClickInterceptor: ((button: Int) -> Boolean)? = null

    @Volatile
    var mcMouseScrollInterceptor: ((vScroll: Float) -> Boolean)? = null

    @Volatile
    var suppressMouseEventsForTouchCamera: Boolean = false

    @Volatile
    var sandboxOnlyMode: Boolean = false

    /**
     * Only enabled while the Sandbox Key Logger UI is visible. Keeping this false during
     * live gameplay avoids allocating InputLogEvent + copying a 60-element list on every press.
     */
    @Volatile
    var loggingEnabled: Boolean = false

    /**
     * Optional resolver registered by FloatingOverlayService to nudge virtual mouse injection
     * coordinates away from any attached overlay window so our own floating buttons never swallow
     * injected Left/Right clicks intended for Minecraft underneath.
     */
    @Volatile
    var unobstructedPointResolver: ((Float, Float) -> Pair<Float, Float>)? = null

    /**
     * Optional resolver registered by FloatingOverlayService returning the exact screen center
     * `(centerX, centerY)` of a mapped overlay control for `MOUSE_LMB`, `MOUSE_RMB`, or `MOUSE_MMB`.
     * When non-null in M-A / keymapping mode, LMB/RMB inject multi-touch `SOURCE_TOUCHSCREEN`
     * events at those exact button coordinates with a minimum 40ms hold for reliable Roblox clicks.
     */
    @Volatile
    var mappedMouseButtonPointResolver: ((code: Int) -> Pair<Float, Float>?)? = null

    /**
     * Optional callback registered by FloatingOverlayService / Sandbox so any button mapped
     * to MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR (including PojavLauncher -3 Mouse buttons) can
     * toggle the virtual mouse cursor with a single tap.
     */
    @Volatile
    var onToggleVirtualCursor: (() -> Unit)? = null

    /**
     * Optional hook registered by FloatingOverlayService when the full-screen virtual mouse
     * background surface is active. Ensures the surface won't intercept injected mouse clicks
     * (either already shrunk to 1x1 during active drag or briefly pass-through when idle).
     * Returns the delay in ms to wait before injecting (0L when already clear).
     */
    @Volatile
    var onPrepareMousePassThrough: ((isDownOrClick: Boolean) -> Long)? = null

    /**
     * Deterministic callback invoked once an asynchronous click pulse (`ACTION_UP`) or held
     * click release has finished injecting so FloatingOverlayService can restore window
     * touchability cleanly without racing fixed-duration timers.
     */
    @Volatile
    var onMouseClickPassThroughComplete: (() -> Unit)? = null

    /**
     * Optional hook registered by FloatingOverlayService to ensure the full-screen capture surface
     * temporarily yields touch focus during a virtual Camera Touch-Drag ACTION_DOWN (initial entry
     * or boundary re-centering) when not already shrunk to 1x1.
     */
    @Volatile
    var onPrepareCameraTouchDown: (() -> Long)? = null

    /**
     * Optional hook invoked right after Camera Touch-Drag ACTION_DOWN finishes dispatching so
     * FloatingOverlayService restores touchability on the background capture surface without
     * racing fixed-duration timers.
     */
    @Volatile
    var onRestoreCameraTouchPassThrough: ((delayMs: Long) -> Unit)? = null

    /**
     * Optional rate-limited callback fired when Shizuku is inactive and Accessibility fallback
     * receives a non-system keyboard key that requires Shizuku to inject.
     */
    @Volatile
    var onKeyboardRequiresShizukuWarning: ((keyCode: Int, message: String) -> Unit)? = null

    @Volatile
    private var lastKeyboardWarningUptimeMs: Long = 0L

    @Volatile
    var cursorScreenX: Float = 640f

    @Volatile
    var cursorScreenY: Float = 360f

    fun syncScreenCenter(screenWidthPx: Int, screenHeightPx: Int) {
        if (screenWidthPx > 0 && screenHeightPx > 0) {
            cursorScreenX = screenWidthPx / 2f
            cursorScreenY = screenHeightPx / 2f
        }
    }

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
                if (!sandboxOnlyMode && suppressMouseEventsForTouchCamera && pressed) {
                    return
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
                if (pressed && !(!sandboxOnlyMode && suppressMouseEventsForTouchCamera)) {
                    val vScroll = if (code == MouseKeyCodes.MOUSE_SCROLL_UP) 1f else -1f
                    injectMouseScrollOnInputThread(
                        vScroll = vScroll,
                        label = if (vScroll > 0) "Scroll Up" else "Scroll Down",
                        sourceTag = sourceTag,
                        canUseShizuku = canUseShizuku,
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

    /**
     * Injects a clean click pulse (`ACTION_DOWN` -> `~25ms` -> `ACTION_UP`) at the exact current cursor
     * coordinates on the dedicated HandlerThread.
     */
    fun sendMouseClickPulse(code: Int, sourceTag: String = "VirtualMouse") {
        if (!sandboxOnlyMode && suppressMouseEventsForTouchCamera) {
            onMouseClickPassThroughComplete?.invoke()
            return
        }
        val button = when (code) {
            MouseKeyCodes.MOUSE_LMB -> MotionEvent.BUTTON_PRIMARY
            MouseKeyCodes.MOUSE_RMB -> MotionEvent.BUTTON_SECONDARY
            MouseKeyCodes.MOUSE_MMB -> MotionEvent.BUTTON_TERTIARY
            else -> return
        }
        if (!sandboxOnlyMode && mcMouseClickInterceptor?.invoke(button) == true) {
            return
        }
        val label = when (code) {
            MouseKeyCodes.MOUSE_LMB -> "LMB"
            MouseKeyCodes.MOUSE_RMB -> "RMB"
            else -> "MMB"
        }
        val canUseShizuku = shouldUseShizuku()
        val canUseA11y = ControlAccessibilityService.isConnected.value

        if (!sandboxOnlyMode) {
            scope.launch {
                try {
                    val isUnlimited = isUnlimitedForButton(button)
                    if (!isUnlimited && !shouldAllowMouseButtonOnInputThread(button, pressed = true)) {
                        return@launch
                    }
                    flushPendingCursorMoveOnInputThread(updateTimestamp = false)
                    val resolvedPoint = unobstructedPointResolver?.invoke(cursorScreenX, cursorScreenY)
                    val targetX = resolvedPoint?.first ?: cursorScreenX
                    val targetY = resolvedPoint?.second ?: cursorScreenY
                    val holdMs = resolveClickPulseHoldMs(button, isUnlimited)
                    val mappedPoint = mappedMouseButtonPointResolver?.invoke(codeForMouseButton(button))

                    val injected = if (canUseShizuku) {
                        if (mappedPoint != null) {
                            if (pressedMappedMouseButtons.contains(button) || activeMappedTouchButtons.containsKey(button)) {
                                false
                            } else {
                                val ptrId = pointerIdForMappedMouseButton(button)
                                val mx = mappedPoint.first
                                val my = mappedPoint.second
                                cancelPendingMappedReleaseOnInputThread(button)
                                val downOk = shizukuBridge.injectVirtualTouchDown(ptrId, mx, my)
                                if (downOk) {
                                    pressedMappedMouseButtons.add(button)
                                    activeMappedTouchButtons[button] = mappedPoint
                                    mappedTouchDownUptimeMs[button] = SystemClock.uptimeMillis()
                                    activeMouseButtonMask = activeMouseButtonMask or button
                                    try {
                                        delay(maxOf(holdMs, MouseButtonProtocol.MIN_MAPPED_MOUSE_HOLD_MS))
                                    } finally {
                                        pressedMappedMouseButtons.remove(button)
                                        activeMappedTouchButtons.remove(button)
                                        mappedTouchDownUptimeMs.remove(button)
                                        activeMouseButtonMask = activeMouseButtonMask and button.inv()
                                        shizukuBridge.injectVirtualTouchUp(ptrId, mx, my)
                                    }
                                    true
                                } else {
                                    false
                                }
                            }
                        } else {
                            activeMouseButtonMask = activeMouseButtonMask or button
                            val downOk = shizukuBridge.injectMouseButton(button, MotionEvent.ACTION_DOWN, targetX, targetY)
                            if (!isUnlimited) {
                                delay(maxOf(holdMs, MIN_CLICK_PULSE_HOLD_MS))
                            }
                            activeMouseButtonMask = activeMouseButtonMask and button.inv()
                            val upResolved = unobstructedPointResolver?.invoke(cursorScreenX, cursorScreenY)
                            val upX = upResolved?.first ?: cursorScreenX
                            val upY = upResolved?.second ?: cursorScreenY
                            val upOk = shizukuBridge.injectMouseButton(button, MotionEvent.ACTION_UP, upX, upY)
                            downOk && upOk
                        }
                    } else {
                        false
                    }
                    if (!injected && !canUseShizuku && shouldUseAccessibilityFallback()) {
                        val a11yX = mappedPoint?.first ?: targetX
                        val a11yY = mappedPoint?.second ?: targetY
                        ControlAccessibilityService.instance?.dispatchTapAt(a11yX, a11yY, durationMs = holdMs)
                        delay(holdMs + 10L)
                    }
                } finally {
                    onMouseClickPassThroughComplete?.invoke()
                }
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
                actionLabel = "MOUSE_CLICK",
                keyLabel = label,
                detail = "(${cursorScreenX.toInt()},${cursorScreenY.toInt()}) [$sourceTag]",
                backendTag = backend,
                isDown = true
            )
        }
    }

    fun sendCursorMove(
        screenX: Float,
        screenY: Float,
        dx: Float,
        dy: Float,
        sendRelative: Boolean = true,
        immediate: Boolean = false
    ) {
        if (suppressMouseEventsForTouchCamera) {
            cursorScreenX = screenX
            cursorScreenY = screenY
            return
        }
        cursorScreenX = screenX
        cursorScreenY = screenY
        val canUseShizuku = shouldUseShizuku()

        if (!sandboxOnlyMode && canUseShizuku) {
            enqueueBatchedCursorMove(screenX, screenY, dx, dy, sendRelative, immediate)
        }
        if (loggingEnabled) {
            val backend = if (sandboxOnlyMode) "SANDBOX" else if (canUseShizuku) "SHIZUKU" else "A11Y"
            recordEvent(
                actionLabel = "CURSOR",
                keyLabel = "MOVE",
                detail = "pos=(${screenX.toInt()},${screenY.toInt()}) Δ(${dx.toInt()},${dy.toInt()})",
                backendTag = backend,
                isDown = true
            )
        }
    }

    /**
     * Signals the Shizuku mouse stream when the camera swipe pointer (pointerId = 0) starts or ends,
     * so simultaneous LMB/RMB clicks inject on pointerId = 1 via ACTION_POINTER_DOWN / ACTION_POINTER_UP
     * without cancelling or freezing active camera rotation.
     */
    fun setCameraPointerActive(
        active: Boolean,
        screenX: Float = cursorScreenX,
        screenY: Float = cursorScreenY
    ) {
        if (sandboxOnlyMode || !shouldUseShizuku()) return
        inputHandler.post {
            if (!active) {
                inputHandler.removeCallbacks(cursorFlushRunnable)
                flushPendingCursorMoveOnInputThread(updateTimestamp = true)
            }
            shizukuBridge.setCameraPointerActive(active, screenX, screenY)
        }
    }

    /**
     * Immediately flushes any pending batched cursor deltas on the dedicated HandlerThread
     * (e.g., when a drag finishes so the final pointer coordinates land without delay).
     */
    fun flushPendingCursorMove() {
        inputHandler.post {
            flushPendingCursorMoveOnInputThread(updateTimestamp = true)
        }
    }

    private fun enqueueBatchedCursorMove(
        screenX: Float,
        screenY: Float,
        dx: Float,
        dy: Float,
        sendRelative: Boolean,
        immediate: Boolean = false
    ) {
        var scheduleAtUptime = -1L
        var postImmediate = false
        synchronized(moveBatchLock) {
            pendingMoveX = screenX
            pendingMoveY = screenY
            pendingMoveDx += dx
            pendingMoveDy += dy
            pendingMoveSendRelative = pendingMoveSendRelative || sendRelative
            hasPendingMove = true
            if (immediate) {
                if (!cursorTickScheduled) {
                    cursorTickScheduled = true
                    postImmediate = true
                }
            } else if (!cursorTickScheduled) {
                cursorTickScheduled = true
                val now = SystemClock.uptimeMillis()
                val nextAllowed = lastCursorFlushUptimeMs + cursorFrameIntervalMs
                scheduleAtUptime = if (nextAllowed > now) nextAllowed else now
            }
        }
        if (postImmediate) {
            inputHandler.post(cursorFlushRunnable)
        } else if (scheduleAtUptime >= 0L) {
            inputHandler.postAtTime(cursorFlushRunnable, scheduleAtUptime)
        }
    }

    /**
     * Must ONLY be called on [inputThread]. Drains accumulated cursor deltas and injects one
     * frame-synced ACTION_HOVER_MOVE or ACTION_MOVE (with active buttonState) via the persistent
     * Shizuku InputManager connection.
     */
    private fun flushPendingCursorMoveOnInputThread(updateTimestamp: Boolean) {
        val tx: Float
        val ty: Float
        val tdx: Float
        val tdy: Float
        val tRel: Boolean
        synchronized(moveBatchLock) {
            cursorTickScheduled = false
            if (!hasPendingMove) return
            hasPendingMove = false
            tx = pendingMoveX
            ty = pendingMoveY
            tdx = pendingMoveDx
            tdy = pendingMoveDy
            tRel = pendingMoveSendRelative
            pendingMoveDx = 0f
            pendingMoveDy = 0f
            pendingMoveSendRelative = false
            if (updateTimestamp) {
                lastCursorFlushUptimeMs = SystemClock.uptimeMillis()
            }
        }
        shizukuBridge.injectMouseMove(
            x = tx,
            y = ty,
            dx = tdx,
            dy = tdy,
            buttonState = activeMouseButtonMask,
            sendRelative = tRel
        )
    }

    fun sendCameraLookDelta(dx: Float, dy: Float) {
        if (suppressMouseEventsForTouchCamera) return
        val canUseShizuku = shouldUseShizuku()

        if (!sandboxOnlyMode) {
            if (canUseShizuku) {
                cursorScreenX = (cursorScreenX + dx).coerceAtLeast(0f)
                cursorScreenY = (cursorScreenY + dy).coerceAtLeast(0f)
                enqueueBatchedCursorMove(cursorScreenX, cursorScreenY, dx, dy, sendRelative = true)
            } else if (backendPreference == InputBackendPreference.ACCESSIBILITY) {
                val a11y = ControlAccessibilityService.instance
                if (a11y != null && (abs(dx) > 4f || abs(dy) > 4f)) {
                    val startX = cursorScreenX
                    val startY = cursorScreenY
                    a11y.dispatchDrag(startX, startY, startX + dx, startY + dy, 32L)
                }
            }
        }
        if (loggingEnabled) {
            val backend = if (sandboxOnlyMode) "SANDBOX" else if (canUseShizuku) "SHIZUKU" else "A11Y"
            recordEvent(
                actionLabel = "LOOK",
                keyLabel = "AIM",
                detail = "ΔX=${String.format(Locale.US, "%.1f", dx)} ΔY=${String.format(Locale.US, "%.1f", dy)}",
                backendTag = backend,
                isDown = true
            )
        }
    }

    fun releaseAll() {
        inputHandler.removeCallbacks(cursorFlushRunnable)
        synchronized(moveBatchLock) {
            cursorTickScheduled = false
            hasPendingMove = false
            pendingMoveDx = 0f
            pendingMoveDy = 0f
            pendingMoveSendRelative = false
        }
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
        inputHandler.post {
            runs.forEach { run ->
                releaseRunCodesOnInjector(run, "ReleaseAll")
                run.isRunning.set(false)
            }
            releaseAllHeldKeyboardKeysOnInputThread()
            releaseAllMappedTouchButtonsOnInputThread()
            activeMouseButtonMask = 0
            suppressedMouseDownMask = 0
            isCameraTouchActive = false
            shizukuBridge.setCameraPointerActive(false, cursorScreenX, cursorScreenY)
            shizukuBridge.setCameraTouchDragActive(false, cursorScreenX, cursorScreenY)
            ControlAccessibilityService.instance?.stopCameraTouchDrag()
            onRestoreCameraTouchPassThrough?.invoke(0L)
            onMouseClickPassThroughComplete?.invoke()
        }
    }

    /**
     * Immediately cancels any pending mouse-move batches and cleanly releases Mode A
     * (mouse camera pointer 0) without affecting currently held keyboard keys.
     * Used when switching between Mode A and Mode C or unlocking the cursor.
     */
    fun resetAllCameraStreams() {
        inputHandler.removeCallbacks(cursorFlushRunnable)
        synchronized(moveBatchLock) {
            cursorTickScheduled = false
            hasPendingMove = false
            pendingMoveDx = 0f
            pendingMoveDy = 0f
            pendingMoveSendRelative = false
        }
        inputHandler.post {
            isCameraTouchActive = false
            shizukuBridge.setCameraPointerActive(false, cursorScreenX, cursorScreenY)
            shizukuBridge.setCameraTouchDragActive(false, cursorScreenX, cursorScreenY)
            ControlAccessibilityService.instance?.stopCameraTouchDrag()
            onRestoreCameraTouchPassThrough?.invoke(0L)
            onMouseClickPassThroughComplete?.invoke()
        }
    }

    /**
     * Releases all held keys/buttons/camera pointers and blocks briefly until the dedicated
     * [inputThread] has finished flushing them to Shizuku before tearing down the UserService.
     */
    fun releaseAllAndAwait(timeoutMs: Long = 180L) {
        releaseAll()
        if (Looper.myLooper() == inputThread.looper) return
        val latch = CountDownLatch(1)
        if (inputHandler.post { latch.countDown() }) {
            runCatching { latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS) }
        }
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

    private fun resolveClickPulseHoldMs(button: Int, isUnlimited: Boolean): Long {
        if (isUnlimited) return MIN_CLICK_PULSE_HOLD_MS
        val minIntervalMs = when (button) {
            MotionEvent.BUTTON_PRIMARY -> lmbMinClickIntervalMs
            MotionEvent.BUTTON_SECONDARY -> rmbMinClickIntervalMs
            else -> 0L
        }
        return if (minIntervalMs <= 0L || minIntervalMs >= MIN_CLICK_PULSE_HOLD_MS * 2L) {
            MIN_CLICK_PULSE_HOLD_MS
        } else {
            (minIntervalMs / 2L).coerceAtLeast(16L)
        }
    }

    private fun dispatchMouseButton(button: Int, label: String, pressed: Boolean, sourceTag: String) {
        if (!sandboxOnlyMode && mcMouseButtonInterceptor?.invoke(button, pressed) == true) {
            return
        }
        if (!sandboxOnlyMode && suppressMouseEventsForTouchCamera && pressed) {
            return
        }
        val canUseShizuku = shouldUseShizuku()
        val canUseA11y = ControlAccessibilityService.isConnected.value
        val backend = when {
            sandboxOnlyMode -> "SANDBOX"
            canUseShizuku -> "SHIZUKU"
            canUseA11y -> "A11Y"
            else -> "LOCAL"
        }

        if (!sandboxOnlyMode) {
            val prepDelayMs = onPrepareMousePassThrough?.invoke(pressed) ?: 0L
            inputHandler.post {
                if (!shouldAllowMouseButtonOnInputThread(button, pressed)) {
                    if (!pressed) onMouseClickPassThroughComplete?.invoke()
                    return@post
                }
                // Strict FIFO sync: flush any pending cursor move FIRST so ACTION_DOWN/ACTION_UP
                // uses the exact up-to-the-millisecond cursor (x, y) coordinates.
                inputHandler.removeCallbacks(cursorFlushRunnable)
                flushPendingCursorMoveOnInputThread(updateTimestamp = true)

                if (prepDelayMs > 0L) {
                    SystemClock.sleep(prepDelayMs.coerceAtMost(24L))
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
                detail = "(${cursorScreenX.toInt()},${cursorScreenY.toInt()})${if (sourceTag.isNotEmpty()) " [$sourceTag]" else ""}",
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
        if (!sandboxOnlyMode && mcMouseButtonInterceptor?.invoke(button, pressed) == true) {
            return
        }
        if (!sandboxOnlyMode && !shouldAllowMouseButtonOnInputThread(button, pressed)) {
            return
        }
        inputHandler.removeCallbacks(cursorFlushRunnable)
        flushPendingCursorMoveOnInputThread(updateTimestamp = true)
        if (!sandboxOnlyMode) {
            val prepDelayMs = onPrepareMousePassThrough?.invoke(pressed) ?: 0L
            if (prepDelayMs > 0L) {
                SystemClock.sleep(prepDelayMs.coerceAtMost(24L))
            }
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
        val mappedPoint = mappedMouseButtonPointResolver?.invoke(codeForMouseButton(button))
        if (!sandboxOnlyMode && canUseShizuku && (mappedPoint != null || activeMappedTouchButtons.containsKey(button) || pressedMappedMouseButtons.contains(button))) {
            val ptrId = pointerIdForMappedMouseButton(button)
            if (pressed) {
                // Strict press-state guard: ignore duplicate DOWN while button is already held.
                if (pressedMappedMouseButtons.contains(button)) {
                    return
                }
                val mx = mappedPoint?.first ?: activeMappedTouchButtons[button]?.first ?: return
                val my = mappedPoint?.second ?: activeMappedTouchButtons[button]?.second ?: return
                // Flush any delayed release from a previous quick tap before starting the fresh press.
                if (pendingMappedTouchReleaseRunnables.containsKey(button)) {
                    cancelPendingMappedReleaseOnInputThread(button)
                    emitMappedTouchUpNowOnInputThread(button, ptrId)
                }
                val ok = shizukuBridge.injectVirtualTouchDown(ptrId, mx, my)
                if (ok) {
                    pressedMappedMouseButtons.add(button)
                    activeMappedTouchButtons[button] = Pair(mx, my)
                    mappedTouchDownUptimeMs[button] = SystemClock.uptimeMillis()
                    activeMouseButtonMask = activeMouseButtonMask or button
                }
                if (loggingEnabled) {
                    recordEvent(
                        actionLabel = "MAPPED_DOWN",
                        keyLabel = label,
                        detail = "(${mx.toInt()},${my.toInt()}) ptr=$ptrId${if (sourceTag.isNotEmpty()) " [$sourceTag]" else ""}",
                        backendTag = backend,
                        isDown = true
                    )
                }
                return
            } else {
                // Strict press-state guard: ignore duplicate UP when button is not currently held.
                if (!pressedMappedMouseButtons.remove(button)) {
                    return
                }
                val downMs = mappedTouchDownUptimeMs[button] ?: 0L
                val remainingMs = if (bypassMinHold) {
                    0L
                } else {
                    MouseButtonProtocol.computeRemainingHoldDelayMs(
                        downUptimeMs = downMs,
                        nowUptimeMs = SystemClock.uptimeMillis(),
                        minHoldMs = MouseButtonProtocol.MIN_MAPPED_MOUSE_HOLD_MS
                    )
                }
                if (remainingMs > 0L) {
                    cancelPendingMappedReleaseOnInputThread(button)
                    val releaseTask = Runnable {
                        pendingMappedTouchReleaseRunnables.remove(button)
                        emitMappedTouchUpNowOnInputThread(button, ptrId)
                    }
                    pendingMappedTouchReleaseRunnables[button] = releaseTask
                    inputHandler.postDelayed(releaseTask, remainingMs)
                } else {
                    cancelPendingMappedReleaseOnInputThread(button)
                    emitMappedTouchUpNowOnInputThread(button, ptrId)
                }
                if (loggingEnabled) {
                    val pt = activeMappedTouchButtons[button] ?: mappedPoint
                    recordEvent(
                        actionLabel = "MAPPED_UP",
                        keyLabel = label,
                        detail = "(${(pt?.first ?: 0f).toInt()},${(pt?.second ?: 0f).toInt()}) ptr=$ptrId${if (sourceTag.isNotEmpty()) " [$sourceTag]" else ""}",
                        backendTag = backend,
                        isDown = false
                    )
                }
                return
            }
        }

        val resolvedPoint = unobstructedPointResolver?.invoke(cursorScreenX, cursorScreenY)
        val targetX = resolvedPoint?.first ?: cursorScreenX
        val targetY = resolvedPoint?.second ?: cursorScreenY

        if (pressed) {
            activeMouseButtonMask = activeMouseButtonMask or button
            if (!sandboxOnlyMode) {
                val injected = if (canUseShizuku) {
                    shizukuBridge.injectMouseButton(button, MotionEvent.ACTION_DOWN, targetX, targetY)
                } else {
                    false
                }
                if (!injected && !canUseShizuku && canUseA11y) {
                    val a11yX = mappedPoint?.first ?: targetX
                    val a11yY = mappedPoint?.second ?: targetY
                    ControlAccessibilityService.instance?.dispatchTapAt(a11yX, a11yY, durationMs = a11yTapDurationMs)
                }
            }
        } else {
            activeMouseButtonMask = activeMouseButtonMask and button.inv()
            if (!sandboxOnlyMode && canUseShizuku) {
                shizukuBridge.injectMouseButton(button, MotionEvent.ACTION_UP, targetX, targetY)
            }
        }

        if (loggingEnabled) {
            recordEvent(
                actionLabel = if (pressed) "MOUSE_DOWN" else "MOUSE_UP",
                keyLabel = label,
                detail = buildString {
                    append("(${targetX.toInt()},${targetY.toInt()})")
                    if (sourceTag.isNotEmpty()) append(" [$sourceTag]")
                },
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

    private fun cancelPendingMappedReleaseOnInputThread(button: Int) {
        pendingMappedTouchReleaseRunnables.remove(button)?.let {
            inputHandler.removeCallbacks(it)
        }
    }

    private fun emitMappedTouchUpNowOnInputThread(button: Int, pointerId: Int) {
        pressedMappedMouseButtons.remove(button)
        val pt = activeMappedTouchButtons.remove(button)
        mappedTouchDownUptimeMs.remove(button)
        activeMouseButtonMask = activeMouseButtonMask and button.inv()
        if (pt != null) {
            shizukuBridge.injectVirtualTouchUp(pointerId, pt.first, pt.second)
        }
    }

    private fun releaseAllMappedTouchButtonsOnInputThread() {
        val buttons = LinkedHashSet<Int>(
            activeMappedTouchButtons.size + pendingMappedTouchReleaseRunnables.size + pressedMappedMouseButtons.size
        )
        buttons.addAll(pressedMappedMouseButtons)
        buttons.addAll(activeMappedTouchButtons.keys)
        buttons.addAll(pendingMappedTouchReleaseRunnables.keys)
        for (btn in buttons) {
            cancelPendingMappedReleaseOnInputThread(btn)
            emitMappedTouchUpNowOnInputThread(btn, pointerIdForMappedMouseButton(btn))
        }
        pressedMappedMouseButtons.clear()
        mappedTouchDownUptimeMs.clear()
    }

    private fun dispatchMouseScroll(vScroll: Float, label: String, sourceTag: String = "") {
        if (!sandboxOnlyMode && mcMouseScrollInterceptor?.invoke(vScroll) == true) {
            return
        }
        if (!sandboxOnlyMode && suppressMouseEventsForTouchCamera) return
        val canUseShizuku = shouldUseShizuku()
        val backend = if (sandboxOnlyMode) "SANDBOX" else if (canUseShizuku) "SHIZUKU" else "LOCAL"

        if (!sandboxOnlyMode && canUseShizuku) {
            val prepDelayMs = onPrepareMousePassThrough?.invoke(true) ?: 0L
            inputHandler.post {
                inputHandler.removeCallbacks(cursorFlushRunnable)
                flushPendingCursorMoveOnInputThread(updateTimestamp = true)
                if (prepDelayMs > 0L) {
                    SystemClock.sleep(prepDelayMs.coerceAtMost(20L))
                }
                injectMouseScrollCoreOnInputThread(vScroll, label, sourceTag, backend)
            }
        } else if (loggingEnabled) {
            recordEvent(
                actionLabel = "SCROLL",
                keyLabel = label,
                detail = "vScroll=${if (vScroll > 0) "+1" else "-1"}",
                backendTag = backend,
                isDown = true
            )
        }
    }

    private fun injectMouseScrollOnInputThread(
        vScroll: Float,
        label: String,
        sourceTag: String,
        canUseShizuku: Boolean,
        backend: String
    ) {
        if (!sandboxOnlyMode && mcMouseScrollInterceptor?.invoke(vScroll) == true) {
            return
        }
        inputHandler.removeCallbacks(cursorFlushRunnable)
        flushPendingCursorMoveOnInputThread(updateTimestamp = true)
        if (!sandboxOnlyMode && canUseShizuku) {
            val prepDelayMs = onPrepareMousePassThrough?.invoke(true) ?: 0L
            if (prepDelayMs > 0L) {
                SystemClock.sleep(prepDelayMs.coerceAtMost(20L))
            }
            injectMouseScrollCoreOnInputThread(vScroll, label, sourceTag, backend)
        } else if (loggingEnabled) {
            recordEvent(
                actionLabel = "SCROLL",
                keyLabel = label,
                detail = "vScroll=${if (vScroll > 0) "+1" else "-1"} [$sourceTag]",
                backendTag = backend,
                isDown = true
            )
        }
    }

    private fun injectMouseScrollCoreOnInputThread(
        vScroll: Float,
        label: String,
        sourceTag: String,
        backend: String
    ) {
        val resolvedPoint = unobstructedPointResolver?.invoke(cursorScreenX, cursorScreenY)
        val targetX = resolvedPoint?.first ?: cursorScreenX
        val targetY = resolvedPoint?.second ?: cursorScreenY
        shizukuBridge.injectMouseScroll(targetX, targetY, vScroll)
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
