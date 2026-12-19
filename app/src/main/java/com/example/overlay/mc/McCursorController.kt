package com.example.overlay.mc

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.example.input.ShizukuBridge

/**
 * Self-contained lifecycle and window coordinator for the rebuilt Mode C (MC) authentic virtual
 * mouse cursor.
 *
 * Keeps:
 * - [McCursorOverlayView] ALWAYS `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE` at the top Z-order
 *   so the cursor arrow stays visible while never intercepting touches or focus.
 * - [McTouchInputSurfaceView] mounted strictly below interactive overlay controls and toggled to
 *   `FLAG_NOT_TOUCHABLE` during injected button clicks/drags/scrolls so `SOURCE_MOUSE` events
 *   reach the game window underneath cleanly.
 */
class McCursorController(
    private val context: Context,
    private val windowManager: WindowManager,
    shizukuBridge: ShizukuBridge,
    private val onRaiseOverlayControlsAboveTouchLayer: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var cursorView: McCursorOverlayView? = null
    private var touchSurfaceView: McTouchInputSurfaceView? = null
    private var touchSurfacePassThrough = false
    private var isActive = false
    private var isDestroyed = false

    private var screenWidthPx = 1280
    private var screenHeightPx = 720
    private var cursorSizeDp = 26f
    private var sensitivity = 1.1f
    private var accelerationEnabled = true
    private var accelerationStrength = 1.0f
    private var smoothingAmount = 0.4f

    private val passThroughWatchdogRunnable = Runnable {
        if (isActive && touchSurfacePassThrough && !engine.hasActiveButtons()) {
            setTouchSurfacePassThrough(false)
        }
    }

    private val engine = McCursorEngine(
        shizukuBridge = shizukuBridge,
        onActiveButtonsChanged = { mask ->
            cursorView?.setActiveButtons(mask)
        },
        onPassThroughRequired = { active ->
            handlePassThroughRequest(active)
        }
    )

    fun activate(
        screenWidth: Int,
        screenHeight: Int,
        cursorSizeDp: Float,
        sensitivity: Float,
        accelerationEnabled: Boolean,
        accelerationStrength: Float,
        smoothingAmount: Float,
        frameIntervalMs: Long,
        initialX: Float? = null,
        initialY: Float? = null
    ) {
        if (isDestroyed) return
        screenWidthPx = screenWidth.coerceAtLeast(1)
        screenHeightPx = screenHeight.coerceAtLeast(1)
        this.cursorSizeDp = cursorSizeDp
        this.sensitivity = sensitivity
        this.accelerationEnabled = accelerationEnabled
        this.accelerationStrength = accelerationStrength
        this.smoothingAmount = smoothingAmount

        engine.setScreenBounds(screenWidthPx, screenHeightPx)
        engine.setFrameIntervalMs(frameIntervalMs)

        val startX = initialX ?: if (isActive) engine.cursorX else screenWidthPx * 0.5f
        val startY = initialY ?: if (isActive) engine.cursorY else screenHeightPx * 0.5f
        engine.syncCursorPosition(startX, startY)

        ensureTouchSurfaceAttached()
        ensureCursorViewAttached()
        applySettingsToViews()

        touchSurfaceView?.visibility = View.VISIBLE
        cursorView?.visibility = View.VISIBLE
        cursorView?.reposition(engine.cursorX, engine.cursorY)
        setTouchSurfacePassThrough(false)

        if (!isActive) {
            isActive = true
            onRaiseOverlayControlsAboveTouchLayer()
            ensureCursorViewOnTop()
            // Send initial hover anchor so games immediately detect the authentic cursor position.
            engine.queueMove(engine.cursorX, engine.cursorY, 0f, 0f)
        }
    }

    fun updateSettings(
        cursorSizeDp: Float,
        sensitivity: Float,
        accelerationEnabled: Boolean,
        accelerationStrength: Float,
        smoothingAmount: Float,
        frameIntervalMs: Long
    ) {
        this.cursorSizeDp = cursorSizeDp
        this.sensitivity = sensitivity
        this.accelerationEnabled = accelerationEnabled
        this.accelerationStrength = accelerationStrength
        this.smoothingAmount = smoothingAmount
        engine.setFrameIntervalMs(frameIntervalMs)
        applySettingsToViews()
    }

    fun onScreenDimensionsChanged(width: Int, height: Int) {
        screenWidthPx = width.coerceAtLeast(1)
        screenHeightPx = height.coerceAtLeast(1)
        engine.setScreenBounds(screenWidthPx, screenHeightPx)
        cursorView?.reposition(engine.cursorX, engine.cursorY)
    }

    fun isCurrentlyActive(): Boolean = isActive

    fun currentCursorX(): Float = engine.cursorX

    fun currentCursorY(): Float = engine.cursorY

    fun handleExternalMouseButton(button: Int, pressed: Boolean): Boolean {
        if (!isActive || isDestroyed) return false
        engine.setButton(button, pressed)
        return true
    }

    fun handleExternalMouseClick(button: Int): Boolean {
        if (!isActive || isDestroyed) return false
        engine.clickPulse(button)
        return true
    }

    fun handleExternalMouseScroll(vScroll: Float): Boolean {
        if (!isActive || isDestroyed) return false
        engine.scroll(vScroll)
        return true
    }

    fun handlePhysicalMouseEvent(event: MotionEvent): Boolean {
        if (!isActive || isDestroyed) return false
        return touchSurfaceView?.handlePhysicalMouseMotion(event) ?: false
    }

    fun reset() {
        mainHandler.removeCallbacks(passThroughWatchdogRunnable)
        touchSurfaceView?.resetGestureState()
        engine.resetAsync()
        if (isActive) {
            setTouchSurfacePassThrough(false)
        }
    }

    fun deactivate() {
        if (!isActive && cursorView == null && touchSurfaceView == null) return
        isActive = false
        mainHandler.removeCallbacks(passThroughWatchdogRunnable)
        touchSurfaceView?.resetGestureState()
        engine.resetAndAwait(140L)
        cursorView?.setActiveButtons(0)
        cursorView?.visibility = View.GONE
        touchSurfaceView?.visibility = View.GONE
        detachViews()
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        isActive = false
        mainHandler.removeCallbacks(passThroughWatchdogRunnable)
        touchSurfaceView?.resetGestureState()
        detachViews()
        engine.destroy()
    }

    private fun handleMoveDelta(dx: Float, dy: Float) {
        if (!isActive || isDestroyed) return
        val maxX = (screenWidthPx - 1).coerceAtLeast(0).toFloat()
        val maxY = (screenHeightPx - 1).coerceAtLeast(0).toFloat()
        val prevX = engine.cursorX
        val prevY = engine.cursorY
        val nextX = (prevX + dx).coerceIn(0f, maxX)
        val nextY = (prevY + dy).coerceIn(0f, maxY)
        val actualDx = nextX - prevX
        val actualDy = nextY - prevY
        engine.syncCursorPosition(nextX, nextY)
        cursorView?.reposition(nextX, nextY)
        engine.queueMove(nextX, nextY, actualDx, actualDy)
    }

    private fun handlePassThroughRequest(active: Boolean): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return applyPassThroughOnMain(active)
        }
        val wasPassThrough = touchSurfacePassThrough
        mainHandler.post { applyPassThroughOnMain(active) }
        return if (active && !wasPassThrough) PASS_THROUGH_SETTLE_MS else 0L
    }

    private fun applyPassThroughOnMain(active: Boolean): Long {
        mainHandler.removeCallbacks(passThroughWatchdogRunnable)
        if (!isActive || isDestroyed) return 0L
        return if (active) {
            val changed = setTouchSurfacePassThrough(true)
            // Safety watchdog so touch surface never remains stuck in pass-through if a release drops.
            mainHandler.postDelayed(passThroughWatchdogRunnable, PASS_THROUGH_WATCHDOG_MS)
            if (changed) PASS_THROUGH_SETTLE_MS else 0L
        } else {
            if (!engine.hasActiveButtons()) {
                setTouchSurfacePassThrough(false)
            }
            0L
        }
    }

    private fun setTouchSurfacePassThrough(passThrough: Boolean): Boolean {
        val view = touchSurfaceView ?: return false
        if (touchSurfacePassThrough == passThrough) return false
        touchSurfacePassThrough = passThrough
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return false
        params.flags = if (passThrough) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        return runCatching {
            windowManager.updateViewLayout(view, params)
            true
        }.getOrDefault(false)
    }

    private fun ensureTouchSurfaceAttached() {
        if (touchSurfaceView != null) return
        val surface = McTouchInputSurfaceView(
            context = context,
            onMoveDelta = { dx, dy -> handleMoveDelta(dx, dy) },
            onClickTap = { btn -> engine.clickPulse(btn) },
            onHoldButton = { btn, pressed -> engine.setButton(btn, pressed) },
            onScroll = { vScroll -> engine.scroll(vScroll) }
        )
        val params = McTouchInputSurfaceView.buildWindowParams(passThrough = false)
        touchSurfacePassThrough = false
        runCatching {
            windowManager.addView(surface, params)
            touchSurfaceView = surface
        }
    }

    private fun ensureCursorViewAttached() {
        if (cursorView != null) return
        val cursor = McCursorOverlayView(context).apply {
            applySizeDp(cursorSizeDp)
        }
        val params = McCursorOverlayView.buildWindowParams(cursor.currentBoxSizePx())
        runCatching {
            windowManager.addView(cursor, params)
            cursorView = cursor
        }
    }

    private fun ensureCursorViewOnTop() {
        val cursor = cursorView ?: return
        val params = cursor.layoutParams as? WindowManager.LayoutParams ?: return
        runCatching {
            windowManager.removeView(cursor)
            windowManager.addView(cursor, params)
        }
    }

    private fun applySettingsToViews() {
        cursorView?.let { cursor ->
            cursor.applySizeDp(cursorSizeDp)
            val params = cursor.layoutParams as? WindowManager.LayoutParams
            if (params != null && cursor.isAttachedToWindow) {
                runCatching { windowManager.updateViewLayout(cursor, params) }
            }
        }
        touchSurfaceView?.apply {
            this.sensitivity = this@McCursorController.sensitivity
            this.accelerationEnabled = this@McCursorController.accelerationEnabled
            this.accelerationStrength = this@McCursorController.accelerationStrength
            this.smoothingAmount = this@McCursorController.smoothingAmount
        }
    }

    private fun detachViews() {
        cursorView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        cursorView = null
        touchSurfaceView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        touchSurfaceView = null
        touchSurfacePassThrough = false
    }

    companion object {
        private const val PASS_THROUGH_SETTLE_MS = 18L
        private const val PASS_THROUGH_WATCHDOG_MS = 1400L
    }
}
