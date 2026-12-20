package com.example.overlay.mc

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.example.input.ShizukuBridge
import com.example.util.PermissionGuards

/**
 * Self-contained lifecycle and window coordinator for the rebuilt Mode C (MC) authentic virtual
 * mouse cursor.
 *
 * Guarantees:
 * - ALL `WindowManager` mutations (`addView`, `updateViewLayout`, `removeView`) and view updates
 *   execute strictly on the Main thread (`Looper.getMainLooper()`), always verifying
 *   `view.isAttachedToWindow` before updating or removing, and wrapped in `try-catch (Throwable)`.
 * - [McCursorOverlayView] is ALWAYS `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE |
 *   FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS` at the top Z-order.
 * - Screen bounds are resolved via `WindowManager.currentWindowMetrics.bounds` on API 30+ (with
 *   safe fallback for older APIs) so cursor `(x, y)` stays strictly clamped in both portrait and
 *   landscape orientations.
 * - [McTouchInputSurfaceView] sits strictly below interactive overlay controls and switches to
 *   `FLAG_NOT_TOUCHABLE` while authentic `SOURCE_MOUSE` clicks/drags/scrolls are injected.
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
    private var touchSurfacePointerCapture = false
    @Volatile
    private var isActive = false
    @Volatile
    private var isDestroyed = false

    @Volatile
    private var screenWidthPx = 1280
    @Volatile
    private var screenHeightPx = 720
    private var cursorSizeDp = 26f
    private var sensitivity = 1.1f
    private var accelerationEnabled = true
    private var accelerationStrength = 1.0f
    private var smoothingAmount = 0.4f

    private val passThroughWatchdogRunnable = Runnable {
        if (isActive && touchSurfacePassThrough && !engine.hasActiveButtons()) {
            setTouchSurfacePassThroughOnMain(false)
        }
    }

    private val engine = McCursorEngine(
        shizukuBridge = shizukuBridge,
        onActiveButtonsChanged = { mask ->
            runOnMain {
                cursorView?.setActiveButtons(mask)
            }
        },
        onPassThroughRequired = { active ->
            handlePassThroughRequest(active)
        }
    )

    fun preAttachTouchSurfaceHidden() {
        if (isDestroyed) return
        runOnMain {
            if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(context)) return@runOnMain
            ensureTouchSurfaceAttachedOnMain(initiallyVisible = isActive)
            if (!isActive) {
                try {
                    touchSurfaceView?.visibility = View.GONE
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed hiding pre-attached MC touch surface", t)
                }
                setTouchSurfacePassThroughOnMain(true)
            }
        }
    }

    fun preAttachCursorOverlayHidden(screenWidth: Int, screenHeight: Int) {
        if (isDestroyed) return
        runOnMain {
            if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(context)) return@runOnMain
            val (resolvedW, resolvedH) = resolveScreenBoundsPx(screenWidth, screenHeight)
            screenWidthPx = resolvedW
            screenHeightPx = resolvedH
            engine.setScreenBounds(screenWidthPx, screenHeightPx)
            ensureCursorViewAttachedOnMain(initiallyVisible = isActive)
            try {
                cursorView?.reposition(engine.cursorX, engine.cursorY, immediate = true)
                if (!isActive) {
                    cursorView?.visibility = View.GONE
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed preparing pre-attached MC cursor overlay", t)
            }
        }
    }

    fun ensureCursorViewOnTop() {
        if (isDestroyed) return
        runOnMain {
            if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(context)) return@runOnMain
            ensureCursorViewOnTopOnMain()
        }
    }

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
        runOnMain {
            if (isDestroyed) return@runOnMain
            if (!PermissionGuards.safeCanDrawOverlays(context)) {
                Log.w(TAG, "Cannot activate MC cursor: SYSTEM_ALERT_WINDOW permission not granted")
                return@runOnMain
            }
            val (resolvedW, resolvedH) = resolveScreenBoundsPx(screenWidth, screenHeight)
            screenWidthPx = resolvedW
            screenHeightPx = resolvedH
            this.cursorSizeDp = cursorSizeDp
            this.sensitivity = sensitivity
            this.accelerationEnabled = accelerationEnabled
            this.accelerationStrength = accelerationStrength
            this.smoothingAmount = smoothingAmount

            engine.setScreenBounds(screenWidthPx, screenHeightPx)
            engine.setFrameIntervalMs(frameIntervalMs)

            val wasActive = isActive
            val startX = when {
                !wasActive -> screenWidthPx * 0.5f
                initialX != null && initialX.isFinite() -> initialX
                else -> engine.cursorX
            }
            val startY = when {
                !wasActive -> screenHeightPx * 0.5f
                initialY != null && initialY.isFinite() -> initialY
                else -> engine.cursorY
            }
            engine.syncCursorPosition(startX, startY)

            val surfaceNewlyAdded = ensureTouchSurfaceAttachedOnMain(initiallyVisible = true)
            val cursorNewlyAdded = ensureCursorViewAttachedOnMain(initiallyVisible = true)
            applySettingsToViewsOnMain()

            try {
                touchSurfaceView?.visibility = View.VISIBLE
                cursorView?.visibility = View.VISIBLE
                cursorView?.reposition(engine.cursorX, engine.cursorY, immediate = true)
                cursorView?.invalidate()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed updating MC cursor view visibility/position on activate", t)
            }
            touchSurfaceView?.setPointerCaptureEnabled(true)
            setTouchSurfacePassThroughOnMain(true)

            if (!wasActive) {
                isActive = true
                if (surfaceNewlyAdded) {
                    onRaiseOverlayControlsAboveTouchLayer()
                }
                if (cursorNewlyAdded || surfaceNewlyAdded) {
                    ensureCursorViewOnTopOnMain()
                }
                // Send initial hover anchor so games immediately detect the cursor position.
                engine.queueMove(engine.cursorX, engine.cursorY, 0f, 0f)
            } else if (surfaceNewlyAdded) {
                onRaiseOverlayControlsAboveTouchLayer()
                ensureCursorViewOnTopOnMain()
            }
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
        runOnMain {
            this.cursorSizeDp = cursorSizeDp
            this.sensitivity = sensitivity
            this.accelerationEnabled = accelerationEnabled
            this.accelerationStrength = accelerationStrength
            this.smoothingAmount = smoothingAmount
            engine.setFrameIntervalMs(frameIntervalMs)
            applySettingsToViewsOnMain()
        }
    }

    fun onScreenDimensionsChanged(width: Int, height: Int) {
        runOnMain {
            val (resolvedW, resolvedH) = resolveScreenBoundsPx(width, height)
            screenWidthPx = resolvedW
            screenHeightPx = resolvedH
            engine.setScreenBounds(screenWidthPx, screenHeightPx)
            try {
                cursorView?.reposition(engine.cursorX, engine.cursorY, immediate = true)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed repositioning MC cursor on bounds change", t)
            }
        }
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
        return try {
            touchSurfaceView?.handlePhysicalMouseMotion(event) ?: false
        } catch (t: Throwable) {
            Log.e(TAG, "Failed handling physical mouse event in MC", t)
            false
        }
    }

    fun reset() {
        runOnMain {
            mainHandler.removeCallbacks(passThroughWatchdogRunnable)
            try {
                touchSurfaceView?.resetGestureState()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed resetting MC touch surface gesture state", t)
            }
            engine.resetAsync()
            if (isActive) {
                setTouchSurfacePassThroughOnMain(false)
            }
        }
    }

    fun deactivate() {
        if (!isActive && cursorView == null && touchSurfaceView == null) return
        isActive = false
        runOnMain {
            mainHandler.removeCallbacks(passThroughWatchdogRunnable)
            try {
                touchSurfaceView?.setPointerCaptureEnabled(false)
                touchSurfaceView?.resetGestureState()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed resetting MC touch surface on deactivate", t)
            }
            engine.resetAsync()
            // Keep overlay views attached and toggle visibility ONLY to eliminate mode-switch flicker.
            try {
                cursorView?.setActiveButtons(0)
                cursorView?.visibility = View.GONE
                touchSurfaceView?.visibility = View.GONE
            } catch (t: Throwable) {
                Log.e(TAG, "Failed hiding MC cursor views on deactivate", t)
            }
            setTouchSurfacePassThroughOnMain(true, enablePointerCapture = false)
        }
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        isActive = false
        mainHandler.removeCallbacks(passThroughWatchdogRunnable)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                touchSurfaceView?.resetGestureState()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed resetting MC touch surface on destroy", t)
            }
            detachViewsOnMain()
        } else {
            mainHandler.post {
                try {
                    touchSurfaceView?.resetGestureState()
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed resetting MC touch surface on destroy", t)
                }
                detachViewsOnMain()
            }
        }
        engine.destroy()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveScreenBoundsPx(fallbackW: Int, fallbackH: Int): Pair<Int, Int> {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.currentWindowMetrics.bounds
                val w = bounds.width()
                val h = bounds.height()
                if (w > 0 && h > 0) {
                    return w to h
                }
            } else {
                val realSize = Point()
                windowManager.defaultDisplay?.getRealSize(realSize)
                if (realSize.x > 0 && realSize.y > 0) {
                    return realSize.x to realSize.y
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed querying WindowManager display bounds; using fallback", t)
        }
        val dm = context.resources.displayMetrics
        val w = if (fallbackW > 0) fallbackW else dm.widthPixels.coerceAtLeast(1)
        val h = if (fallbackH > 0) fallbackH else dm.heightPixels.coerceAtLeast(1)
        return w.coerceAtLeast(1) to h.coerceAtLeast(1)
    }

    private fun handleMoveDelta(dx: Float, dy: Float) {
        if (!isActive || isDestroyed) return
        val maxX = screenWidthPx.coerceAtLeast(1).toFloat()
        val maxY = screenHeightPx.coerceAtLeast(1).toFloat()
        val safeDx = if (dx.isFinite()) dx else 0f
        val safeDy = if (dy.isFinite()) dy else 0f
        val prevX = engine.cursorX
        val prevY = engine.cursorY
        val nextX = (prevX + safeDx).coerceIn(0f, maxX)
        val nextY = (prevY + safeDy).coerceIn(0f, maxY)
        val actualDx = nextX - prevX
        val actualDy = nextY - prevY
        engine.syncCursorPosition(nextX, nextY)
        runOnMain {
            try {
                cursorView?.reposition(engine.cursorX, engine.cursorY, immediate = false)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed repositioning MC cursor view", t)
            }
        }
        engine.queueMove(engine.cursorX, engine.cursorY, actualDx, actualDy)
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
            val changed = setTouchSurfacePassThroughOnMain(true)
            // Safety watchdog so touch surface never remains stuck in pass-through if a release drops.
            mainHandler.postDelayed(passThroughWatchdogRunnable, PASS_THROUGH_WATCHDOG_MS)
            if (changed) PASS_THROUGH_SETTLE_MS else 0L
        } else {
            if (!engine.hasActiveButtons()) {
                setTouchSurfacePassThroughOnMain(false)
            }
            0L
        }
    }

    private fun setTouchSurfacePassThroughOnMain(
        passThrough: Boolean,
        enablePointerCapture: Boolean = isActive
    ): Boolean {
        val view = touchSurfaceView ?: return false
        val effectivePassThrough = passThrough || enablePointerCapture
        if (touchSurfacePassThrough == effectivePassThrough &&
            touchSurfacePointerCapture == enablePointerCapture
        ) {
            return false
        }
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return false
        params.flags = (params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL).let { base ->
            val withTouch = if (effectivePassThrough) {
                base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                base and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            if (enablePointerCapture) {
                withTouch and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            } else {
                withTouch or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
        }
        if (!view.isAttachedToWindow) {
            touchSurfacePassThrough = effectivePassThrough
            touchSurfacePointerCapture = enablePointerCapture
            return false
        }
        return try {
            windowManager.updateViewLayout(view, params)
            touchSurfacePassThrough = effectivePassThrough
            touchSurfacePointerCapture = enablePointerCapture
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed updating MC touch surface pass-through=$effectivePassThrough capture=$enablePointerCapture", t)
            false
        }
    }

    private fun ensureTouchSurfaceAttachedOnMain(initiallyVisible: Boolean = true): Boolean {
        val existing = touchSurfaceView
        if (existing != null && existing.isAttachedToWindow) return false
        if (existing != null) {
            touchSurfaceView = null
        }
        if (!PermissionGuards.safeCanDrawOverlays(context)) {
            Log.w(TAG, "Skipping MC touch surface addView: overlay permission missing")
            return false
        }
        val enableCapture = initiallyVisible
        val passThrough = true
        val surface = McTouchInputSurfaceView(
            context = context,
            onMoveDelta = { dx, dy -> handleMoveDelta(dx, dy) },
            onClickTap = { btn -> engine.clickPulse(btn) },
            onHoldButton = { btn, pressed -> engine.setButton(btn, pressed) },
            onScroll = { vScroll -> engine.scroll(vScroll) }
        ).apply {
            visibility = if (initiallyVisible) View.VISIBLE else View.GONE
            setPointerCaptureEnabled(enableCapture)
        }
        val params = McTouchInputSurfaceView.buildWindowParams(
            passThrough = passThrough,
            enablePointerCapture = enableCapture
        )
        touchSurfacePassThrough = passThrough
        touchSurfacePointerCapture = enableCapture
        return try {
            windowManager.addView(surface, params)
            touchSurfaceView = surface
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed attaching MC touch input surface", t)
            false
        }
    }

    private fun ensureCursorViewAttachedOnMain(initiallyVisible: Boolean = true): Boolean {
        val existing = cursorView
        if (existing != null && existing.isAttachedToWindow) return false
        if (existing != null) {
            cursorView = null
        }
        if (!PermissionGuards.safeCanDrawOverlays(context)) {
            Log.w(TAG, "Skipping MC cursor overlay addView: overlay permission missing")
            return false
        }
        return try {
            val cursor = McCursorOverlayView(context).apply {
                applySizeDp(cursorSizeDp)
                visibility = if (initiallyVisible) View.VISIBLE else View.GONE
            }
            val params = McCursorOverlayView.buildWindowParams(cursor.currentBoxSizePx())
            windowManager.addView(cursor, params)
            cursorView = cursor
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed attaching MC cursor overlay view", t)
            false
        }
    }

    private fun ensureCursorViewOnTopOnMain() {
        val cursor = cursorView ?: return
        val params = cursor.layoutParams as? WindowManager.LayoutParams ?: return
        if (!PermissionGuards.safeCanDrawOverlays(context)) return
        try {
            if (cursor.isAttachedToWindow) {
                windowManager.removeViewImmediate(cursor)
            }
            windowManager.addView(cursor, params)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed raising MC cursor overlay to top", t)
        }
    }

    private fun applySettingsToViewsOnMain() {
        cursorView?.let { cursor ->
            try {
                // Full-screen MATCH_PARENT overlay stays stationary; only inner arrow resizes (no updateViewLayout IPC).
                cursor.applySizeDp(cursorSizeDp)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed updating MC cursor overlay size", t)
            }
        }
        touchSurfaceView?.apply {
            this.sensitivity = this@McCursorController.sensitivity
            this.accelerationEnabled = this@McCursorController.accelerationEnabled
            this.accelerationStrength = this@McCursorController.accelerationStrength
            this.smoothingAmount = this@McCursorController.smoothingAmount
        }
    }

    private fun detachViewsOnMain() {
        cursorView?.let { view ->
            if (view.isAttachedToWindow) {
                try {
                    windowManager.removeView(view)
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed removing MC cursor overlay view", t)
                }
            }
        }
        cursorView = null
        touchSurfaceView?.let { view ->
            if (view.isAttachedToWindow) {
                try {
                    windowManager.removeView(view)
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed removing MC touch input surface", t)
                }
            }
        }
        touchSurfaceView = null
        touchSurfacePassThrough = false
    }

    companion object {
        private const val TAG = "NexusMC_Controller"
        private const val PASS_THROUGH_SETTLE_MS = 18L
        private const val PASS_THROUGH_WATCHDOG_MS = 1400L
    }
}
