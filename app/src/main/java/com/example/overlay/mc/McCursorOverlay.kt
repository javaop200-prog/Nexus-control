package com.example.overlay.mc

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import com.example.input.MouseButtonProtocol
import com.example.input.MouseButtonStateTracker
import com.example.overlay.CameraMotionProcessor
import com.example.overlay.PhysicalMouseDeltaReader
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Lightweight overlay that renders the Mode C (MC) white-with-black-outline mouse arrow cursor.
 *
 * Uses a full-screen transparent `MATCH_PARENT` window with
 * `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS` so it
 * never intercepts touches, never steals focus, and NEVER clips the arrow when moved away from
 * the top-left corner. Only the small inner [arrowView] translates on RenderThread — zero
 * `WindowManager.updateViewLayout()` IPC per frame.
 */
class McCursorOverlayView(context: Context) : FrameLayout(context) {
    private val density = context.resources.displayMetrics.density
    private val choreographer = Choreographer.getInstance()
    private val arrowView = ArrowGraphicView(context)
    private var cursorSizeDp: Float = 26f
    private var boxSizePx: Int = 64

    private var hotspotX: Float = 0f
    private var hotspotY: Float = 0f
    private var pendingTipX: Float = 0f
    private var pendingTipY: Float = 0f
    private var boundsWidthPx: Float = context.resources.displayMetrics.widthPixels.coerceAtLeast(1).toFloat()
    private var boundsHeightPx: Float = context.resources.displayMetrics.heightPixels.coerceAtLeast(1).toFloat()
    private var vsyncUpdateScheduled: Boolean = false

    private val vsyncFrameCallback = Choreographer.FrameCallback {
        vsyncUpdateScheduled = false
        arrowView.translationX = pendingTipX
        arrowView.translationY = pendingTipY
    }

    init {
        clipChildren = false
        clipToPadding = false
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        setBackgroundColor(Color.TRANSPARENT)
        arrowView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        addView(arrowView, LayoutParams(boxSizePx, boxSizePx, Gravity.TOP or Gravity.START))
        refreshDynamicBounds()
        applySizeDp(cursorSizeDp)
    }

    private fun refreshDynamicBounds() {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { wm.currentWindowMetrics.bounds }.getOrNull()?.let { b ->
                if (b.width() > 0 && b.height() > 0) {
                    boundsWidthPx = b.width().toFloat()
                    boundsHeightPx = b.height().toFloat()
                    return
                }
            }
        }
        val dm = context.resources.displayMetrics
        boundsWidthPx = dm.widthPixels.coerceAtLeast(1).toFloat()
        boundsHeightPx = dm.heightPixels.coerceAtLeast(1).toFloat()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshDynamicBounds()
        reposition(hotspotX, hotspotY, immediate = true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshDynamicBounds()
        reposition(hotspotX, hotspotY, immediate = true)
    }

    fun applySizeDp(sizeDp: Float) {
        cursorSizeDp = sizeDp.coerceIn(14f, 52f)
        val arrowPx = cursorSizeDp * density
        val strokePad = ceil((arrowPx * 0.068f).coerceIn(1.5f, 3.2f)).toInt() + 2
        // Tight bounds anchored at the sharp top-left tip (0, 0) with padding on bottom/right only.
        boxSizePx = (arrowPx + strokePad).roundToInt().coerceAtLeast(24)
        arrowView.setSizePx(arrowPx)
        val childParams = (arrowView.layoutParams as? LayoutParams)
            ?: LayoutParams(boxSizePx, boxSizePx, Gravity.TOP or Gravity.START)
        if (childParams.width != boxSizePx || childParams.height != boxSizePx) {
            childParams.width = boxSizePx
            childParams.height = boxSizePx
            arrowView.layoutParams = childParams
        }
        reposition(hotspotX, hotspotY, immediate = true)
    }

    fun setActiveButtons(mask: Int) {
        arrowView.setActiveButtons(mask)
    }

    fun reposition(tipX: Float, tipY: Float, immediate: Boolean = false) {
        val maxX = (boundsWidthPx - 1f).coerceAtLeast(0f)
        val maxY = (boundsHeightPx - 1f).coerceAtLeast(0f)
        val safeX = (if (tipX.isFinite()) tipX else hotspotX).coerceIn(0f, maxX)
        val safeY = (if (tipY.isFinite()) tipY else hotspotY).coerceIn(0f, maxY)
        hotspotX = safeX
        hotspotY = safeY
        pendingTipX = safeX
        pendingTipY = safeY
        if (immediate || !isAttachedToWindow || visibility != View.VISIBLE) {
            cancelPendingFrame()
            arrowView.translationX = safeX
            arrowView.translationY = safeY
            return
        }
        if (!vsyncUpdateScheduled) {
            vsyncUpdateScheduled = true
            choreographer.postFrameCallback(vsyncFrameCallback)
        }
    }

    private fun cancelPendingFrame() {
        if (vsyncUpdateScheduled) {
            vsyncUpdateScheduled = false
            choreographer.removeFrameCallback(vsyncFrameCallback)
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            cancelPendingFrame()
        }
    }

    override fun onDetachedFromWindow() {
        cancelPendingFrame()
        super.onDetachedFromWindow()
    }

    fun currentBoxSizePx(): Int = boxSizePx

    companion object {
        fun buildWindowParams(@Suppress("UNUSED_PARAMETER") boxSizePx: Int = 0): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                title = "NexusMC_Cursor"
            }
        }
    }

    private class ArrowGraphicView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.rgb(18, 22, 30)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * context.resources.displayMetrics.density
            color = Color.TRANSPARENT
        }
        private val arrowPath = Path()
        private var arrowSizePx: Float = 26f * context.resources.displayMetrics.density
        private var activeButtonMask: Int = 0

        fun setSizePx(sizePx: Float) {
            arrowSizePx = sizePx.coerceAtLeast(14f)
            strokePaint.strokeWidth = (arrowSizePx * 0.068f).coerceIn(1.5f, 3.2f)
            rebuildPath()
            invalidate()
        }

        fun setActiveButtons(mask: Int) {
            if (activeButtonMask == mask) return
            activeButtonMask = mask
            when {
                (mask and MotionEvent.BUTTON_SECONDARY) != 0 -> {
                    fillPaint.color = Color.rgb(255, 214, 128)
                    ringPaint.color = Color.argb(200, 245, 158, 11)
                }
                (mask and MotionEvent.BUTTON_PRIMARY) != 0 -> {
                    fillPaint.color = Color.rgb(165, 243, 252)
                    ringPaint.color = Color.argb(205, 6, 182, 212)
                }
                (mask and MotionEvent.BUTTON_TERTIARY) != 0 -> {
                    fillPaint.color = Color.rgb(221, 214, 254)
                    ringPaint.color = Color.argb(200, 139, 92, 246)
                }
                else -> {
                    fillPaint.color = Color.WHITE
                    ringPaint.color = Color.TRANSPARENT
                }
            }
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildPath()
        }

        private fun rebuildPath() {
            // Anchor the sharp outer top-left tip directly at (0, 0) while keeping stroke unclipped.
            val inset = strokePaint.strokeWidth * 0.5f
            val tipX = inset
            val tipY = inset
            val s = arrowSizePx
            arrowPath.reset()
            arrowPath.moveTo(tipX, tipY)
            arrowPath.lineTo(tipX, tipY + s * 0.86f)
            arrowPath.lineTo(tipX + s * 0.22f, tipY + s * 0.65f)
            arrowPath.lineTo(tipX + s * 0.38f, tipY + s * 0.96f)
            arrowPath.lineTo(tipX + s * 0.50f, tipY + s * 0.90f)
            arrowPath.lineTo(tipX + s * 0.34f, tipY + s * 0.59f)
            arrowPath.lineTo(tipX + s * 0.62f, tipY + s * 0.59f)
            arrowPath.close()
        }

        override fun onDraw(canvas: Canvas) {
            if (activeButtonMask != 0) {
                val inset = strokePaint.strokeWidth * 0.5f
                canvas.drawCircle(inset, inset, arrowSizePx * 0.22f, ringPaint)
            }
            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)
        }
    }
}

/**
 * Transparent full-screen touch & physical-mouse capture layer for Mode C (MC).
 *
 * Mounted strictly below overlay controls and toggle balls using
 * `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN` (NO `FLAG_SPLIT_TOUCH` so
 * 2-finger Right-Click taps are always grouped cleanly into one gesture stream).
 *
 * Touch gesture semantics:
 * - 1-finger drag (> tap slop) -> smooth cursor hover move (or `ACTION_MOVE` drag when a button is held)
 * - 1-finger quick tap -> authentic `BUTTON_PRIMARY` Left-Click at `(cursorX, cursorY)`
 * - 2-finger tap -> authentic `BUTTON_SECONDARY` Right-Click at `(cursorX, cursorY)`
 * - 1-finger long-press hold -> authentic `BUTTON_PRIMARY` drag hold at `(cursorX, cursorY)`
 *
 * Physical USB/Bluetooth mouse events are passed straight through into the same MC pipeline.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class McTouchInputSurfaceView(
    context: Context,
    private val onMoveDelta: (dx: Float, dy: Float) -> Unit,
    private val onClickTap: (button: Int) -> Unit,
    private val onHoldButton: (button: Int, pressed: Boolean) -> Unit,
    private val onScroll: (vScroll: Float) -> Unit
) : View(context) {

    var sensitivity: Float = 1.1f
    var accelerationEnabled: Boolean = true
    var accelerationStrength: Float = 1.0f
    var smoothingAmount: Float = 0.4f

    private val density = context.resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(10f * density)
    private val motionProcessor = CameraMotionProcessor(density)
    private val physicalMouseReader = PhysicalMouseDeltaReader()
    private val mouseButtonTracker = MouseButtonStateTracker()
    private val gestureClassifier = McGestureClassifier()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()
    private val frameDeltaBuf = FloatArray(2)

    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var downRawX: Float = 0f
    private var downRawY: Float = 0f
    private var downTimeMs: Long = 0L
    private var lastRawX: Float = 0f
    private var lastRawY: Float = 0f
    private var lastSampleTimeMs: Long = 0L
    private var vsyncActive: Boolean = false
    private var leftDragHoldActive: Boolean = false
    private var pointerCaptureEnabled: Boolean = false
    private var lastCapturedSampleTimeMs: Long = 0L

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun setPointerCaptureEnabled(enabled: Boolean) {
        pointerCaptureEnabled = enabled
        isFocusable = enabled
        isFocusableInTouchMode = enabled
        if (enabled) {
            if (isAttachedToWindow && hasWindowFocus()) {
                requestFocus()
                requestCaptureSafely()
            }
        } else {
            releaseCaptureSafely()
            clearFocus()
        }
    }

    private fun requestCaptureSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isAttachedToWindow && hasWindowFocus()) {
            runCatching { requestPointerCapture() }
        }
    }

    private fun releaseCaptureSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                if (hasPointerCapture()) {
                    releasePointerCapture()
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && pointerCaptureEnabled) {
            requestFocus()
            requestCaptureSafely()
        } else if (!hasWindowFocus) {
            releaseCaptureSafely()
            lastCapturedSampleTimeMs = 0L
        }
    }

    private val twoFingerWindowRunnable = Runnable {
        gestureClassifier.onTwoFingerWindowExpired()
    }

    private val longPressRunnable = Runnable {
        if (gestureClassifier.onLongPressTimeout()) {
            leftDragHoldActive = true
            onHoldButton(McCursorEngine.LEFT_BUTTON, true)
        }
    }

    private val vsyncCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!vsyncActive) return
            if (motionProcessor.consumeFrameDelta(frameDeltaBuf)) {
                val dx = frameDeltaBuf[0] * sensitivity
                val dy = frameDeltaBuf[1] * sensitivity
                if (dx != 0f || dy != 0f) {
                    onMoveDelta(dx, dy)
                }
            }
            if (activePointerId != MotionEvent.INVALID_POINTER_ID || motionProcessor.hasPendingMotion()) {
                choreographer.postFrameCallback(this)
            } else {
                vsyncActive = false
            }
        }
    }

    private fun startVsyncLoop() {
        if (!vsyncActive) {
            vsyncActive = true
            choreographer.postFrameCallback(vsyncCallback)
        }
    }

    private fun stopVsyncLoop() {
        if (vsyncActive) {
            vsyncActive = false
            choreographer.removeFrameCallback(vsyncCallback)
        }
    }

    private fun cancelTimers() {
        mainHandler.removeCallbacks(twoFingerWindowRunnable)
        mainHandler.removeCallbacks(longPressRunnable)
    }

    fun resetGestureState() {
        cancelTimers()
        stopVsyncLoop()
        if (leftDragHoldActive) {
            leftDragHoldActive = false
            onHoldButton(McCursorEngine.LEFT_BUTTON, false)
        }
        mouseButtonTracker.releaseAll { btn, pressed ->
            onHoldButton(btn, pressed)
        }
        activePointerId = MotionEvent.INVALID_POINTER_ID
        lastCapturedSampleTimeMs = 0L
        motionProcessor.reset()
        physicalMouseReader.reset()
        gestureClassifier.reset()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isMouseBack = (event.keyCode == KeyEvent.KEYCODE_BACK && event.isFromSource(InputDevice.SOURCE_MOUSE)) ||
            MouseButtonProtocol.isMouseBackKeyEvent(event)
        if (isMouseBack) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    mouseButtonTracker.setButton(McCursorEngine.RIGHT_BUTTON, true) { btn, pressed ->
                        onHoldButton(btn, pressed)
                    }
                }
                KeyEvent.ACTION_UP -> {
                    mouseButtonTracker.setButton(McCursorEngine.RIGHT_BUTTON, false) { btn, pressed ->
                        onHoldButton(btn, pressed)
                    }
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (PhysicalMouseDeltaReader.isPhysicalMouseEvent(event)) {
            return handlePhysicalMouseMotion(event)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onCapturedPointerEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (vScroll.isFinite() && vScroll != 0f) {
                    onScroll(vScroll)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                mouseButtonTracker.releaseAll { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                lastCapturedSampleTimeMs = 0L
                physicalMouseReader.reset()
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val trackerChanged = mouseButtonTracker.update(event.buttonState) { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                val btn = mapMouseButton(event.actionButton)
                if (!trackerChanged && btn != 0) {
                    mouseButtonTracker.setButton(btn, true) { mask, pressed ->
                        onHoldButton(mask, pressed)
                    }
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val trackerChanged = mouseButtonTracker.update(event.buttonState) { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                val btn = mapMouseButton(event.actionButton)
                if (!trackerChanged && btn != 0) {
                    mouseButtonTracker.setButton(btn, false) { mask, pressed ->
                        onHoldButton(mask, pressed)
                    }
                }
                return true
            }
        }

        mouseButtonTracker.update(event.buttonState) { btn, pressed ->
            onHoldButton(btn, pressed)
        }

        var moved = false
        for (h in 0 until event.historySize) {
            val hRelX = event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X, 0, h)
            val hRelY = event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y, 0, h)
            val hAxisX = event.getHistoricalAxisValue(MotionEvent.AXIS_X, 0, h)
            val hAxisY = event.getHistoricalAxisValue(MotionEvent.AXIS_Y, 0, h)
            val hdx = when {
                hRelX.isFinite() && hRelX != 0f -> hRelX
                hAxisX.isFinite() && hAxisX != 0f -> hAxisX
                else -> event.getHistoricalX(0, h).takeIf { it.isFinite() } ?: 0f
            }
            val hdy = when {
                hRelY.isFinite() && hRelY != 0f -> hRelY
                hAxisY.isFinite() && hAxisY != 0f -> hAxisY
                else -> event.getHistoricalY(0, h).takeIf { it.isFinite() } ?: 0f
            }
            val hTime = event.getHistoricalEventTime(h)
            val dtMs = if (lastCapturedSampleTimeMs > 0L) (hTime - lastCapturedSampleTimeMs).coerceAtLeast(1L).toFloat() else 8f
            lastCapturedSampleTimeMs = hTime
            if (hdx != 0f || hdy != 0f) {
                motionProcessor.pushSample(
                    rawDxPx = hdx,
                    rawDyPx = hdy,
                    dtMs = dtMs,
                    isVisibleCursorMode = true,
                    accelerationEnabled = accelerationEnabled,
                    accelerationStrength = accelerationStrength,
                    smoothingAmount = smoothingAmount,
                    isPhysicalMouse = true
                )
                moved = true
            }
        }

        val relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        val relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        val axisX = event.getAxisValue(MotionEvent.AXIS_X)
        val axisY = event.getAxisValue(MotionEvent.AXIS_Y)
        val dx = when {
            relX.isFinite() && relX != 0f -> relX
            axisX.isFinite() && axisX != 0f -> axisX
            else -> event.x.takeIf { it.isFinite() } ?: 0f
        }
        val dy = when {
            relY.isFinite() && relY != 0f -> relY
            axisY.isFinite() && axisY != 0f -> axisY
            else -> event.y.takeIf { it.isFinite() } ?: 0f
        }
        val curTime = event.eventTime
        val dtMs = if (lastCapturedSampleTimeMs > 0L) (curTime - lastCapturedSampleTimeMs).coerceAtLeast(1L).toFloat() else 8f
        lastCapturedSampleTimeMs = curTime
        if (dx != 0f || dy != 0f) {
            motionProcessor.pushSample(
                rawDxPx = dx,
                rawDyPx = dy,
                dtMs = dtMs,
                isVisibleCursorMode = true,
                accelerationEnabled = accelerationEnabled,
                accelerationStrength = accelerationStrength,
                smoothingAmount = smoothingAmount,
                isPhysicalMouse = true
            )
            moved = true
        }
        if (moved) {
            startVsyncLoop()
        }
        return true
    }

    fun handlePhysicalMouseMotion(event: MotionEvent): Boolean {
        if (!PhysicalMouseDeltaReader.isPhysicalMouseEvent(event)) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (vScroll.isFinite() && vScroll != 0f) {
                    onScroll(vScroll)
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                mouseButtonTracker.releaseAll { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                physicalMouseReader.reset()
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val trackerChanged = mouseButtonTracker.update(event.buttonState) { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                val btn = mapMouseButton(event.actionButton)
                if (!trackerChanged && btn != 0) {
                    mouseButtonTracker.setButton(btn, true) { mask, pressed ->
                        onHoldButton(mask, pressed)
                    }
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val trackerChanged = mouseButtonTracker.update(event.buttonState) { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                val btn = mapMouseButton(event.actionButton)
                if (!trackerChanged && btn != 0) {
                    mouseButtonTracker.setButton(btn, false) { mask, pressed ->
                        onHoldButton(mask, pressed)
                    }
                }
                return true
            }
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE,
            MotionEvent.ACTION_MOVE -> {
                mouseButtonTracker.update(event.buttonState) { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                val moved = physicalMouseReader.feedEvent(
                    event = event,
                    processor = motionProcessor,
                    isVisibleCursorMode = true,
                    accelerationEnabled = accelerationEnabled,
                    accelerationStrength = accelerationStrength,
                    smoothingAmount = smoothingAmount
                )
                if (moved) {
                    startVsyncLoop()
                }
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                mouseButtonTracker.update(event.buttonState) { btn, pressed ->
                    onHoldButton(btn, pressed)
                }
                physicalMouseReader.reset()
                return true
            }
        }
        return false
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (handlePhysicalMouseMotion(event)) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (PhysicalMouseDeltaReader.isInjectedMouseEvent(event)) {
            return false
        }
        if (PhysicalMouseDeltaReader.isPhysicalMouseEvent(event)) {
            return handlePhysicalMouseMotion(event)
        }

        val rawOffsetX = event.rawX - event.x
        val rawOffsetY = event.rawY - event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelTimers()
                motionProcessor.reset()
                activePointerId = event.getPointerId(0)
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                downTimeMs = event.eventTime
                lastSampleTimeMs = event.eventTime
                gestureClassifier.onFirstFingerDown()
                mainHandler.postDelayed(twoFingerWindowRunnable, McCursorProtocol.TWO_FINGER_TAP_WINDOW_MS)
                mainHandler.postDelayed(longPressRunnable, McCursorProtocol.LONG_PRESS_DRAG_MS)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (gestureClassifier.onPointerDown(event.pointerCount)) {
                    cancelTimers()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (gestureClassifier.isTwoFingerGesture) {
                    return true
                }
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true

                val curRawX = event.getX(idx) + rawOffsetX
                val curRawY = event.getY(idx) + rawOffsetY
                val distFromDown = hypot((curRawX - downRawX).toDouble(), (curRawY - downRawY).toDouble()).toFloat()

                if (!gestureClassifier.exceededTapSlop && distFromDown > touchSlopPx) {
                    cancelTimers()
                    gestureClassifier.onExceededTapSlop()
                    lastRawX = curRawX
                    lastRawY = curRawY
                    lastSampleTimeMs = event.eventTime
                    return true
                }

                if (gestureClassifier.isHoverDragging || gestureClassifier.isLeftDragHolding) {
                    val historySize = event.historySize
                    for (h in 0 until historySize) {
                        val hRawX = event.getHistoricalX(idx, h) + rawOffsetX
                        val hRawY = event.getHistoricalY(idx, h) + rawOffsetY
                        val hTime = event.getHistoricalEventTime(h)
                        val dtMs = (hTime - lastSampleTimeMs).coerceAtLeast(1L).toFloat()
                        motionProcessor.pushSample(
                            rawDxPx = hRawX - lastRawX,
                            rawDyPx = hRawY - lastRawY,
                            dtMs = dtMs,
                            isVisibleCursorMode = true,
                            accelerationEnabled = accelerationEnabled,
                            accelerationStrength = accelerationStrength,
                            smoothingAmount = smoothingAmount
                        )
                        lastRawX = hRawX
                        lastRawY = hRawY
                        lastSampleTimeMs = hTime
                    }
                    val dtMs = (event.eventTime - lastSampleTimeMs).coerceAtLeast(1L).toFloat()
                    motionProcessor.pushSample(
                        rawDxPx = curRawX - lastRawX,
                        rawDyPx = curRawY - lastRawY,
                        dtMs = dtMs,
                        isVisibleCursorMode = true,
                        accelerationEnabled = accelerationEnabled,
                        accelerationStrength = accelerationStrength,
                        smoothingAmount = smoothingAmount
                    )
                    lastRawX = curRawX
                    lastRawY = curRawY
                    lastSampleTimeMs = event.eventTime
                    startVsyncLoop()
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (gestureClassifier.shouldIgnorePointerUp()) {
                    return true
                }
                val liftedId = event.getPointerId(event.actionIndex)
                if (liftedId == activePointerId) {
                    val nextIdx = if (event.actionIndex == 0) 1 else 0
                    if (nextIdx < event.pointerCount) {
                        activePointerId = event.getPointerId(nextIdx)
                        lastRawX = event.getX(nextIdx) + rawOffsetX
                        lastRawY = event.getY(nextIdx) + rawOffsetY
                        lastSampleTimeMs = event.eventTime
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelTimers()
                val isCleanUp = event.actionMasked == MotionEvent.ACTION_UP
                val elapsedMs = (event.eventTime - downTimeMs).coerceAtLeast(0L)

                if (motionProcessor.flushResidual(frameDeltaBuf)) {
                    onMoveDelta(frameDeltaBuf[0] * sensitivity, frameDeltaBuf[1] * sensitivity)
                }
                stopVsyncLoop()
                activePointerId = MotionEvent.INVALID_POINTER_ID

                val outcome = gestureClassifier.onFinalUpOrCancel(isCleanUp, elapsedMs)
                when (outcome) {
                    McGestureClassifier.UpOutcome.LEFT_CLICK_TAP -> onClickTap(McCursorEngine.LEFT_BUTTON)
                    McGestureClassifier.UpOutcome.RIGHT_CLICK_TAP -> onClickTap(McCursorEngine.RIGHT_BUTTON)
                    McGestureClassifier.UpOutcome.RELEASE_LEFT_DRAG -> {
                        leftDragHoldActive = false
                        onHoldButton(McCursorEngine.LEFT_BUTTON, false)
                    }
                    McGestureClassifier.UpOutcome.NONE -> {
                        if (leftDragHoldActive) {
                            leftDragHoldActive = false
                            onHoldButton(McCursorEngine.LEFT_BUTTON, false)
                        }
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        releaseCaptureSafely()
        resetGestureState()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun mapMouseButton(actionButton: Int): Int = when (actionButton) {
        MotionEvent.BUTTON_PRIMARY -> McCursorEngine.LEFT_BUTTON
        MotionEvent.BUTTON_SECONDARY -> McCursorEngine.RIGHT_BUTTON
        MotionEvent.BUTTON_TERTIARY -> McCursorEngine.MIDDLE_BUTTON
        else -> 0
    }

    companion object {
        fun buildWindowParams(
            passThrough: Boolean,
            enablePointerCapture: Boolean = false
        ): WindowManager.LayoutParams {
            var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (passThrough || enablePointerCapture) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            if (!enablePointerCapture) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                title = "NexusMC_TouchInput"
            }
        }
    }
}
