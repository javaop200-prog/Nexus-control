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
    private var frameIntervalMs: Long = 16L

    private val moveLock = Any()
    private var hasPendingMove = false
    private var pendingTargetX = 640f
    private var pendingTargetY = 360f
    private var pendingDx = 0f
    private var pendingDy = 0f
    private var moveScheduled = false
    private var lastMoveDispatchMs = 0L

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
                val elapsed = SystemClock.uptimeMillis() - lastMoveDispatchMs
                delayMs = (frameIntervalMs - elapsed).coerceAtLeast(0L)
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
            val pressedOk = try {
                if (button == LEFT_BUTTON) {
                    shizukuBridge.injectVirtualTouchDown(
                        KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                        targetX,
                        targetY
                    ).also { ok ->
                        if (ok) leftTouchActive = true
                    }
                } else {
                    shizukuBridge.mcMouseButton(button, pressed = true, x = targetX, y = targetY)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "MC clickPulse press failed", t)
                false
            }
            if (!pressedOk) {
                if (activeButtonMask == 0) {
                    notifyPassThroughAsync(false)
                }
                return@post
            }
            updateActiveButtonMask(activeButtonMask or button)

            val releaseRunnable = Runnable {
                pendingClickReleaseRunnables.remove(button)
                if (released) return@Runnable
                try {
                    if (button == LEFT_BUTTON) {
                        leftTouchActive = false
                        shizukuBridge.injectVirtualTouchUp(
                            KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                            cursorX,
                            cursorY
                        )
                    } else {
                        shizukuBridge.mcMouseButton(button, pressed = false, x = cursorX, y = cursorY)
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "MC clickPulse release failed", t)
                }
                val nextMask = activeButtonMask and button.inv()
                updateActiveButtonMask(nextMask)
                if (nextMask == 0) {
                    notifyPassThroughAsync(false)
                }
            }
            pendingClickReleaseRunnables[button] = releaseRunnable
            workerHandler.postDelayed(releaseRunnable, holdMs.coerceIn(40L, 250L))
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
            pendingClickReleaseRunnables.remove(button)?.let { workerHandler.removeCallbacks(it) }

            if (pressed && settleMs > 0L) {
                runCatching { Thread.sleep(settleMs) }
                if (released) return@post
            }

            val ok = try {
                if (button == LEFT_BUTTON) {
                    if (pressed) {
                        shizukuBridge.injectVirtualTouchDown(
                            KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                            targetX,
                            targetY
                        ).also { injected ->
                            if (injected) leftTouchActive = true
                        }
                    } else {
                        leftTouchActive = false
                        shizukuBridge.injectVirtualTouchUp(
                            KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                            targetX,
                            targetY
                        )
                    }
                } else {
                    shizukuBridge.mcMouseButton(button, pressed = pressed, x = targetX, y = targetY)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "MC setButton($button, $pressed) failed", t)
                false
            }
            if (pressed) {
                if (ok) {
                    updateActiveButtonMask(activeButtonMask or button)
                } else if (activeButtonMask == 0) {
                    notifyPassThroughAsync(false)
                }
            } else {
                val nextMask = activeButtonMask and button.inv()
                updateActiveButtonMask(nextMask)
                if (nextMask == 0) {
                    notifyPassThroughAsync(false)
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
        }
        workerHandler.removeCallbacks(flushMoveRunnable)
        workerHandler.post {
            cancelPendingClickReleases()
            releaseLeftTouchIfHeld()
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
        }
        workerHandler.removeCallbacks(flushMoveRunnable)
        val latch = CountDownLatch(1)
        val posted = workerHandler.post {
            try {
                cancelPendingClickReleases()
                releaseLeftTouchIfHeld()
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

    private fun releaseLeftTouchIfHeld() {
        if (leftTouchActive) {
            leftTouchActive = false
            try {
                shizukuBridge.injectVirtualTouchUp(
                    KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID,
                    cursorX,
                    cursorY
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
                try {
                    shizukuBridge.mcMouseMove(x, y, dx, dy)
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
        const val LEFT_BUTTON = MotionEvent.BUTTON_PRIMARY
        const val RIGHT_BUTTON = MotionEvent.BUTTON_SECONDARY
        const val MIDDLE_BUTTON = MotionEvent.BUTTON_TERTIARY
    }
}
