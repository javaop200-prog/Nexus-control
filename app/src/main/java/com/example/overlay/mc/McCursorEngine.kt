package com.example.overlay.mc

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import com.example.input.KeyEventMetadata
import com.example.input.ShizukuBridge
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/**
 * Dedicated high-priority input engine for the rebuilt Mode C (MC) authentic virtual mouse cursor.
 *
 * Runs all `ShizukuBridge.mcMouse*` IPC calls on a single isolated `HandlerThread`
 * (`nexus-mc-mouse`) with VSync-paced move coalescing so hover moves and drags stay silky smooth
 * at 60/120Hz without ever blocking the main UI thread or contending with MA pointers.
 */
class McCursorEngine(
    private val shizukuBridge: ShizukuBridge,
    private val onActiveButtonsChanged: (mask: Int) -> Unit,
    private val onPassThroughRequired: (active: Boolean) -> Long
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerThread = HandlerThread("nexus-mc-mouse", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply {
        start()
    }
    private val workerHandler = Handler(workerThread.looper)

    @Volatile
    private var released = false

    @Volatile
    var cursorX: Float = 640f
        private set

    @Volatile
    var cursorY: Float = 360f
        private set

    @Volatile
    var screenWidth: Float = 1280f
        private set

    @Volatile
    var screenHeight: Float = 720f
        private set

    @Volatile
    private var activeButtonMask: Int = 0

    @Volatile
    private var leftTouchActive: Boolean = false

    @Volatile
    private var leftTouchDownUptimeMs: Long = 0L

    @Volatile
    private var frameIntervalMs: Long = 16L

    /** Optional resolver for mapped button coordinates (e.g. RMB button in M-C mode). */
    @Volatile
    var mappedButtonPointResolver: ((buttonMask: Int) -> Pair<Float, Float>?)? = null

    private val activeSecondaryTouchCoords = HashMap<Int, Pair<Float, Float>>()
    private val secondaryTouchDownUptimeMs = HashMap<Int, Long>()

    private val moveLock = Any()
    private var hasPendingMove = false
    private var pendingTargetX = 640f
    private var pendingTargetY = 360f
    private var pendingDx = 0f
    private var pendingDy = 0f
    private var moveScheduled = false
    private var lastMoveDispatchMs = 0L
    private var hasInjectedHoverPos = false
    private var lastInjectedHoverX = 0f
    private var lastInjectedHoverY = 0f
    private var lastHoverInjectMs = 0L

    private val pendingClickReleaseRunnables = HashMap<Int, Runnable>()

    private val flushMoveRunnable = Runnable {
        dispatchPendingMoveNow()
    }

    fun setScreenBounds(width: Int, height: Int) {
        val safeW = width.coerceAtLeast(1).toFloat()
        val safeH = height.coerceAtLeast(1).toFloat()
        screenWidth = safeW
        screenHeight = safeH
        cursorX = cursorX.coerceIn(0f, (safeW - 1f).coerceAtLeast(0f))
        cursorY = cursorY.coerceIn(0f, (safeH - 1f).coerceAtLeast(0f))
    }

    fun setFrameIntervalMs(intervalMs: Long) {
        frameIntervalMs = intervalMs.coerceIn(8L, 17L)
    }

    fun syncCursorPosition(x: Float, y: Float) {
        val maxX = (screenWidth - 1f).coerceAtLeast(0f)
        val maxY = (screenHeight - 1f).coerceAtLeast(0f)
        cursorX = if (x.isFinite()) x.coerceIn(0f, maxX) else cursorX
        cursorY = if (y.isFinite()) y.coerceIn(0f, maxY) else cursorY
    }

    fun queueMove(x: Float, y: Float, dx: Float, dy: Float) {
        if (released) return
        val maxX = (screenWidth - 1f).coerceAtLeast(0f)
        val maxY = (screenHeight - 1f).coerceAtLeast(0f)
        val clampedX = if (x.isFinite()) x.coerceIn(0f, maxX) else cursorX
        val clampedY = if (y.isFinite()) y.coerceIn(0f, maxY) else cursorY
        val safeDx = if (dx.isFinite()) dx else 0f
        val safeDy = if (dy.isFinite()) dy else 0f
        cursorX = clampedX
        cursorY = clampedY

        var shouldSchedule = false
        var delayMs = 0L
        synchronized(moveLock) {
            pendingTargetX = clampedX
            pendingTargetY = clampedY
            pendingDx += safeDx
            pendingDy += safeDy
            hasPendingMove = true
            if (!moveScheduled) {
                moveScheduled = true
                val isHoverOnly = !leftTouchActive && activeButtonMask == 0
                val minInterval = if (isHoverOnly) {
                    maxOf(frameIntervalMs, HOVER_MIN_INTERVAL_MS)
                } else {
                    frameIntervalMs
                }
                val lastRefMs = if (isHoverOnly) lastHoverInjectMs else lastMoveDispatchMs
                val elapsed = SystemClock.uptimeMillis() - lastRefMs
                delayMs = (minInterval - elapsed).coerceAtLeast(0L)
                shouldSchedule = true
            }
        }
        if (shouldSchedule) {
            if (delayMs == 0L) {
                workerHandler.post(flushMoveRunnable)
            } else {
                workerHandler.postDelayed(flushMoveRunnable, delayMs)
            }
        }
    }

    fun clickPulse(button: Int, holdMs: Long = McCursorProtocol.CLICK_HOLD_MS) {
        if (released || button == 0) return
        val targetX = cursorX
        val targetY = cursorY
        val settleMs = onPassThroughRequired(true)

        workerHandler.post {
            if (released) return@post
            flushPendingMoveInline()
            val waitBeforeDown = settleMs.coerceAtLeast(0L)
            if (waitBeforeDown > 0L) {
                runCatching { Thread.sleep(waitBeforeDown) }
            }
            if (released) return@post

            pendingClickReleaseRunnables.remove(button)?.let { workerHandler.removeCallbacks(it) }
            val targetCoords = if (button == LEFT_BUTTON) {
                targetX to targetY
            } else {
                mappedButtonPointResolver?.invoke(button) ?: (targetX to targetY)
            }
            val ptrId = pointerIdForButton(button)
            if (button == LEFT_BUTTON && leftTouchActive) {
                return@post
            }
            if (button != LEFT_BUTTON && activeSecondaryTouchCoords.containsKey(button)) {
                return@post
            }
            pauseHoverBeforeLeftTouch()
            val pressedOk = try {
                shizukuBridge.injectVirtualTouchDown(
                    ptrId,
                    targetCoords.first,
                    targetCoords.second
                ).also { ok ->
                    if (ok) {
                        val now = SystemClock.uptimeMillis()
                        if (button == LEFT_BUTTON) {
                            leftTouchActive = true
                            leftTouchDownUptimeMs = now
                        } else {
                            activeSecondaryTouchCoords[button] = targetCoords
                            secondaryTouchDownUptimeMs[button] = now
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "MC clickPulse press failed (button=$button)", t)
                false
            }
            if (!pressedOk) {
                if (activeButtonMask == 0) {
                    notifyPassThroughAsync(false)
                    resumeHoverAfterClick(targetX, targetY)
                }
                return@post
            }
            updateActiveButtonMask(activeButtonMask or button)

            val releaseRunnable = Runnable {
                pendingClickReleaseRunnables.remove(button)
                if (released) return@Runnable
                if (button == LEFT_BUTTON) {
                    completeLeftTouchReleaseOnWorker()
                } else {
                    completeSecondaryTouchReleaseOnWorker(button)
                }
            }
            pendingClickReleaseRunnables[button] = releaseRunnable
            workerHandler.postDelayed(releaseRunnable, holdMs.coerceIn(MIN_LEFT_HOLD_MS, 250L))
        }
    }

    fun setButton(button: Int, pressed: Boolean) {
        if (released || button == 0) return
        val targetX = cursorX
        val targetY = cursorY
        val settleMs = if (pressed) onPassThroughRequired(true) else 0L

        workerHandler.post {
            if (released) return@post
            flushPendingMoveInline()

            if (button == LEFT_BUTTON) {
                if (pressed) {
                    // Flush any delayed release from a quick previous tap before starting a fresh press.
                    val hadPendingRelease = pendingClickReleaseRunnables.remove(LEFT_BUTTON)?.let {
                        workerHandler.removeCallbacks(it)
                        true
                    } ?: false
                    if (hadPendingRelease && leftTouchActive) {
                        releaseLeftTouchIfHeld()
                    }
                    if (leftTouchActive) {
                        return@post
                    }
                    if (settleMs > 0L) {
                        runCatching { Thread.sleep(settleMs) }
                        if (released) return@post
                    }
                    pauseHoverBeforeLeftTouch()
                    val ok = try {
                        shizukuBridge.injectVirtualTouchDown(
                            KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                            targetX,
                            targetY
                        ).also { injected ->
                            if (injected) {
                                leftTouchActive = true
                                leftTouchDownUptimeMs = SystemClock.uptimeMillis()
                            }
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "MC LMB touch down failed", t)
                        false
                    }
                    if (ok) {
                        updateActiveButtonMask(activeButtonMask or LEFT_BUTTON)
                    } else if (activeButtonMask == 0) {
                        notifyPassThroughAsync(false)
                        resumeHoverAfterClick(targetX, targetY)
                    }
                } else {
                    if (!leftTouchActive) {
                        val nextMask = activeButtonMask and LEFT_BUTTON.inv()
                        updateActiveButtonMask(nextMask)
                        if (nextMask == 0) notifyPassThroughAsync(false)
                        return@post
                    }
                    if (pendingClickReleaseRunnables.containsKey(LEFT_BUTTON)) {
                        return@post
                    }
                    val elapsed = SystemClock.uptimeMillis() - leftTouchDownUptimeMs
                    val remainingMs = if (leftTouchDownUptimeMs > 0L) {
                        (MIN_LEFT_HOLD_MS - elapsed).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    if (remainingMs > 0L) {
                        val releaseRunnable = Runnable {
                            pendingClickReleaseRunnables.remove(LEFT_BUTTON)
                            if (!released) {
                                completeLeftTouchReleaseOnWorker()
                            }
                        }
                        pendingClickReleaseRunnables[LEFT_BUTTON] = releaseRunnable
                        workerHandler.postDelayed(releaseRunnable, remainingMs)
                    } else {
                        completeLeftTouchReleaseOnWorker()
                    }
                }
                return@post
            }

            val ptrId = pointerIdForButton(button)
            if (pressed) {
                val hadPendingRelease = pendingClickReleaseRunnables.remove(button)?.let {
                    workerHandler.removeCallbacks(it)
                    true
                } ?: false
                if (hadPendingRelease && activeSecondaryTouchCoords.containsKey(button)) {
                    releaseSecondaryTouchIfHeld(button)
                }
                if (activeSecondaryTouchCoords.containsKey(button)) {
                    return@post
                }
                if (settleMs > 0L) {
                    runCatching { Thread.sleep(settleMs) }
                    if (released) return@post
                }
                val targetCoords = mappedButtonPointResolver?.invoke(button) ?: (targetX to targetY)
                pauseHoverBeforeLeftTouch()
                val ok = try {
                    shizukuBridge.injectVirtualTouchDown(
                        ptrId,
                        targetCoords.first,
                        targetCoords.second
                    ).also { injected ->
                        if (injected) {
                            activeSecondaryTouchCoords[button] = targetCoords
                            secondaryTouchDownUptimeMs[button] = SystemClock.uptimeMillis()
                        }
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "MC setButton touch down failed (button=$button)", t)
                    false
                }
                if (ok) {
                    updateActiveButtonMask(activeButtonMask or button)
                } else if (activeButtonMask == 0) {
                    notifyPassThroughAsync(false)
                    resumeHoverAfterClick(targetX, targetY)
                }
            } else {
                if (!activeSecondaryTouchCoords.containsKey(button)) {
                    val nextMask = activeButtonMask and button.inv()
                    updateActiveButtonMask(nextMask)
                    if (nextMask == 0) notifyPassThroughAsync(false)
                    return@post
                }
                if (pendingClickReleaseRunnables.containsKey(button)) {
                    return@post
                }
                val downMs = secondaryTouchDownUptimeMs[button] ?: 0L
                val elapsed = SystemClock.uptimeMillis() - downMs
                val remainingMs = if (downMs > 0L) {
                    (MIN_LEFT_HOLD_MS - elapsed).coerceAtLeast(0L)
                } else {
                    0L
                }
                if (remainingMs > 0L) {
                    val releaseRunnable = Runnable {
                        pendingClickReleaseRunnables.remove(button)
                        if (!released) {
                            completeSecondaryTouchReleaseOnWorker(button)
                        }
                    }
                    pendingClickReleaseRunnables[button] = releaseRunnable
                    workerHandler.postDelayed(releaseRunnable, remainingMs)
                } else {
                    completeSecondaryTouchReleaseOnWorker(button)
                }
            }
        }
    }

    fun scroll(vScroll: Float) {
        if (released || !vScroll.isFinite() || vScroll == 0f) return
        val targetX = cursorX
        val targetY = cursorY
        val settleMs = onPassThroughRequired(true)

        workerHandler.post {
            if (released) return@post
            flushPendingMoveInline()
            if (settleMs > 0L) {
                runCatching { Thread.sleep(settleMs) }
                if (released) return@post
            }
            try {
                shizukuBridge.mcMouseScroll(targetX, targetY, vScroll)
            } catch (t: Throwable) {
                Log.e(TAG, "MC scroll failed", t)
            }
            if (activeButtonMask == 0) {
                notifyPassThroughAsync(false)
            }
        }
    }

    fun resetAsync() {
        if (released) return
        synchronized(moveLock) {
            hasPendingMove = false
            pendingDx = 0f
            pendingDy = 0f
            moveScheduled = false
            hasInjectedHoverPos = false
            lastHoverInjectMs = 0L
        }
        workerHandler.removeCallbacks(flushMoveRunnable)
        workerHandler.post {
            cancelPendingClickReleases()
            releaseLeftTouchIfHeld()
            releaseAllSecondaryTouchesIfHeld()
            try {
                shizukuBridge.mcMouseReset()
            } catch (t: Throwable) {
                Log.e(TAG, "MC resetAsync failed", t)
            }
            updateActiveButtonMask(0)
            notifyPassThroughAsync(false)
        }
    }

    fun resetAndAwait(timeoutMs: Long = 160L) {
        if (released) return
        synchronized(moveLock) {
            hasPendingMove = false
            pendingDx = 0f
            pendingDy = 0f
            moveScheduled = false
            hasInjectedHoverPos = false
            lastHoverInjectMs = 0L
        }
        workerHandler.removeCallbacks(flushMoveRunnable)
        val latch = CountDownLatch(1)
        val posted = workerHandler.post {
            try {
                cancelPendingClickReleases()
                releaseLeftTouchIfHeld()
                releaseAllSecondaryTouchesIfHeld()
                try {
                    shizukuBridge.mcMouseReset()
                } catch (t: Throwable) {
                    Log.e(TAG, "MC resetAndAwait failed", t)
                }
                updateActiveButtonMask(0)
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
        }
    }

    private fun pauseHoverBeforeLeftTouch() {
        val shouldExitHover = synchronized(moveLock) {
            val hadHover = hasInjectedHoverPos
            hasInjectedHoverPos = false
            lastHoverInjectMs = 0L
            hadHover
        }
        if (shouldExitHover) {
            try {
                // Emits ACTION_HOVER_EXIT so games drop hover state before touch ACTION_DOWN.
                shizukuBridge.mcMouseReset()
            } catch (t: Throwable) {
                Log.e(TAG, "MC hover exit before LMB touch down failed", t)
            }
        }
    }

    private fun completeLeftTouchReleaseOnWorker() {
        flushPendingMoveInline()
        val upX = cursorX
        val upY = cursorY
        releaseLeftTouchIfHeld(upX, upY)
        val nextMask = activeButtonMask and LEFT_BUTTON.inv()
        updateActiveButtonMask(nextMask)
        if (nextMask == 0) {
            notifyPassThroughAsync(false)
            resumeHoverAfterClick(upX, upY)
        }
    }

    private fun resumeHoverAfterClick(x: Float, y: Float) {
        if (released || leftTouchActive || activeSecondaryTouchCoords.isNotEmpty() || activeButtonMask != 0) return
        try {
            val ok = shizukuBridge.mcMouseMove(x, y, 0f, 0f)
            if (ok) {
                synchronized(moveLock) {
                    hasInjectedHoverPos = true
                    lastInjectedHoverX = x
                    lastInjectedHoverY = y
                    lastHoverInjectMs = SystemClock.uptimeMillis()
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "MC hover resume after touch release failed", t)
        }
    }

    private fun pointerIdForButton(button: Int): Int = when (button) {
        LEFT_BUTTON -> KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID
        RIGHT_BUTTON -> KeyEventMetadata.MAPPED_RMB_POINTER_ID
        else -> KeyEventMetadata.MAPPED_MMB_POINTER_ID
    }

    private fun completeSecondaryTouchReleaseOnWorker(button: Int) {
        releaseSecondaryTouchIfHeld(button)
        val nextMask = activeButtonMask and button.inv()
        updateActiveButtonMask(nextMask)
        if (nextMask == 0) {
            notifyPassThroughAsync(false)
            resumeHoverAfterClick(cursorX, cursorY)
        }
    }

    private fun releaseSecondaryTouchIfHeld(button: Int) {
        val coords = activeSecondaryTouchCoords.remove(button) ?: return
        secondaryTouchDownUptimeMs.remove(button)
        val ptrId = pointerIdForButton(button)
        try {
            shizukuBridge.injectVirtualTouchUp(ptrId, coords.first, coords.second)
        } catch (t: Throwable) {
            Log.e(TAG, "MC secondary touch release failed (button=$button)", t)
        }
    }

    private fun releaseAllSecondaryTouchesIfHeld() {
        val buttons = activeSecondaryTouchCoords.keys.toList()
        for (button in buttons) {
            releaseSecondaryTouchIfHeld(button)
        }
    }

    private fun releaseLeftTouchIfHeld(x: Float = cursorX, y: Float = cursorY) {
        if (leftTouchActive) {
            leftTouchActive = false
            leftTouchDownUptimeMs = 0L
            try {
                shizukuBridge.injectVirtualTouchUp(
                    KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                    x,
                    y
                )
            } catch (t: Throwable) {
                Log.e(TAG, "MC left touch release failed", t)
            }
        }
    }

    fun hasActiveButtons(): Boolean = activeButtonMask != 0

    fun activeButtons(): Int = activeButtonMask

    fun destroy() {
        if (released) return
        resetAndAwait(160L)
        released = true
        workerHandler.removeCallbacksAndMessages(null)
        mainHandler.removeCallbacksAndMessages(null)
        workerThread.quitSafely()
    }

    private fun dispatchPendingMoveNow() {
        if (released) return
        flushPendingMoveInline()
    }

    private fun flushPendingMoveInline() {
        var shouldSend = false
        var x = 0f
        var y = 0f
        var dx = 0f
        var dy = 0f
        synchronized(moveLock) {
            moveScheduled = false
            if (hasPendingMove) {
                shouldSend = true
                hasPendingMove = false
                x = pendingTargetX
                y = pendingTargetY
                dx = pendingDx
                dy = pendingDy
                pendingDx = 0f
                pendingDy = 0f
                lastMoveDispatchMs = SystemClock.uptimeMillis()
            }
        }
        if (shouldSend && !released) {
            if (leftTouchActive) {
                try {
                    shizukuBridge.injectVirtualTouchMove(
                        KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                        x,
                        y
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "MC left touch drag move failed", t)
                }
            } else {
                val isHoverOnly = activeButtonMask == 0
                if (isHoverOnly) {
                    val skipSmallMove = synchronized(moveLock) {
                        hasInjectedHoverPos &&
                            hypot(
                                (x - lastInjectedHoverX).toDouble(),
                                (y - lastInjectedHoverY).toDouble()
                            ) < HOVER_MIN_DISTANCE_PX
                    }
                    if (skipSmallMove) return
                }
                try {
                    val ok = shizukuBridge.mcMouseMove(x, y, dx, dy)
                    if (ok && isHoverOnly) {
                        synchronized(moveLock) {
                            hasInjectedHoverPos = true
                            lastInjectedHoverX = x
                            lastInjectedHoverY = y
                            lastHoverInjectMs = SystemClock.uptimeMillis()
                        }
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "MC move failed", t)
                }
            }
        }
    }

    private fun cancelPendingClickReleases() {
        for (r in pendingClickReleaseRunnables.values) {
            workerHandler.removeCallbacks(r)
        }
        pendingClickReleaseRunnables.clear()
    }

    private fun updateActiveButtonMask(nextMask: Int) {
        if (activeButtonMask == nextMask) return
        activeButtonMask = nextMask
        mainHandler.post {
            onActiveButtonsChanged(nextMask)
        }
    }

    private fun notifyPassThroughAsync(active: Boolean) {
        mainHandler.post {
            if (!released) {
                onPassThroughRequired(active)
            }
        }
    }

    companion object {
        private const val TAG = "NexusMC_Engine"
        private const val HOVER_MIN_INTERVAL_MS = 16L
        private const val HOVER_MIN_DISTANCE_PX = 1.0
        private const val MIN_LEFT_HOLD_MS = 40L
        const val LEFT_BUTTON = MotionEvent.BUTTON_PRIMARY
        const val RIGHT_BUTTON = MotionEvent.BUTTON_SECONDARY
        const val MIDDLE_BUTTON = MotionEvent.BUTTON_TERTIARY
    }
}
