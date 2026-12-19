package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.example.input.InputDispatcher
import com.example.input.KeyEventMetadata
import com.example.input.ShizukuStatus
import com.example.model.CursorMode
import com.example.model.JoystickShape
import com.example.model.KeyMappingCatalog
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.model.OverlayInputMode
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Coordinates slide-to-activate (swipe) gestures across adjacent tight-bounded
 * swipeable button windows using raw screen coordinates.
 */
interface SwipeControlCoordinator {
    fun findSwipeableControlAt(rawX: Float, rawY: Float): SwipeableTarget?
    fun setExternalPressedVisual(controlId: String, pressed: Boolean)
}

/**
 * Callbacks for direct native drag, corner-resize, and tap-to-edit on any control
 * while Edit Mode is active—completely avoiding a full-screen touch-blocking container!
 */
interface ControlEditCallbacks {
    fun onControlDragDelta(controlId: String, dxPx: Int, dyPx: Int)
    fun onControlDragEnd(controlId: String)
    fun onControlResizeDelta(controlId: String, newWidthPx: Int, newHeightPx: Int)
    fun onControlResizeEnd(controlId: String, finalWidthPx: Int, finalHeightPx: Int)
    fun onControlEditTap(controlId: String)
}

data class SwipeableTarget(
    val controlId: String,
    val keyCode: Int,
    val name: String,
    val extraKeyCodes: List<Int> = emptyList(),
    val isMacro: Boolean = false,
    val macroSlots: List<MacroSlot> = emptyList(),
    val macroExecutionMode: MacroExecutionMode = MacroExecutionMode.SIMULTANEOUS
)

private fun parseArgbInt(hex: String, fallback: Int): Int {
    val cleaned = hex.trim().removePrefix("#")
    return when (cleaned.length) {
        8 -> cleaned.toLongOrNull(16)?.toInt() ?: fallback
        6 -> cleaned.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() } ?: fallback
        else -> fallback
    }
}

private fun blendAlpha(argb: Int, opacityPercent: Int): Int {
    val origAlpha = Color.alpha(argb)
    val scaled = (origAlpha * (opacityPercent.coerceIn(0, 100) / 100f)).toInt().coerceIn(0, 255)
    return Color.argb(scaled, Color.red(argb), Color.green(argb), Color.blue(argb))
}

/**
 * Zero-allocation, VSync-driven spring-physics press scale animator for native overlay views.
 * Updates only GPU RenderNode properties (`scaleX` / `scaleY`) so tactile feedback runs at
 * locked 120Hz+ without triggering layout passes or software redraws.
 */
private class ViewSpringPressAnimator(
    private val view: View,
    private val pressedScale: Float = 0.91f
) {
    private val choreographer: Choreographer = Choreographer.getInstance()
    private var currentScale: Float = 1f
    private var targetScale: Float = 1f
    private var velocity: Float = 0f
    private var lastFrameNanos: Long = 0L
    private var isRunning: Boolean = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            if (!view.isAttachedToWindow) {
                isRunning = false
                return
            }
            val dt = if (lastFrameNanos == 0L) {
                0.00833f
            } else {
                ((frameTimeNanos - lastFrameNanos) * 1e-9f).coerceIn(0.001f, 0.025f)
            }
            lastFrameNanos = frameTimeNanos

            // Semi-implicit Euler spring integration (snappy tactile response at 60–144Hz)
            val displacement = currentScale - targetScale
            val force = -STIFFNESS * displacement - DAMPING * velocity
            velocity += force * dt
            currentScale = (currentScale + velocity * dt).coerceIn(0.75f, 1.12f)

            if (abs(currentScale - targetScale) < 0.0012f && abs(velocity) < 0.008f) {
                currentScale = targetScale
                velocity = 0f
                view.scaleX = currentScale
                view.scaleY = currentScale
                isRunning = false
                lastFrameNanos = 0L
            } else {
                view.scaleX = currentScale
                view.scaleY = currentScale
                choreographer.postFrameCallback(this)
            }
        }
    }

    fun setPressed(pressed: Boolean) {
        val desired = if (pressed) pressedScale else 1f
        if (targetScale == desired && !isRunning && abs(currentScale - desired) < 0.001f) return
        targetScale = desired
        if (!isRunning && view.isAttachedToWindow) {
            isRunning = true
            lastFrameNanos = 0L
            choreographer.postFrameCallback(frameCallback)
        }
    }

    fun detach() {
        if (isRunning) {
            isRunning = false
            choreographer.removeFrameCallback(frameCallback)
        }
        lastFrameNanos = 0L
        velocity = 0f
        currentScale = 1f
        targetScale = 1f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    companion object {
        private const val STIFFNESS = 780f
        private const val DAMPING = 36f
    }
}

/**
 * Shared Edit-Mode touch handler for native overlay control views:
 * - Touching the bottom-right corner handle resizes the control live.
 * - Dragging anywhere else moves the control smoothly via VSync-batched WindowManager updates.
 * - Tapping without dragging opens the Control Properties modal.
 */
private class EditModeTouchHelper(
    private val controlId: String,
    private val density: Float,
    private val isSquareLocked: Boolean,
    private val getWidthPx: () -> Int,
    private val getHeightPx: () -> Int,
    private val applyLiveSizePx: (Int, Int) -> Unit,
    private val callbacks: ControlEditCallbacks
) {
    private val tapSlop = 8f * density
    private val handleSizePx = 22f * density
    private val minSizePx = (32f * density).roundToInt()
    private val maxSizePx = (300f * density).roundToInt()
    private val gripPad = 4f * density
    private val gripLen = 10f * density
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var accumDragX = 0f
    private var accumDragY = 0f
    private var startW = 0
    private var startH = 0
    private var lastAppliedW = 0
    private var lastAppliedH = 0
    private var isResizing = false
    private var isDragging = false

    val isInteracting: Boolean get() = isDragging || isResizing

    private fun pointerRawX(event: MotionEvent, pointerIndex: Int): Float {
        return if (pointerIndex == 0) {
            event.rawX
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            event.getRawX(pointerIndex)
        } else {
            event.rawX + (event.getX(pointerIndex) - event.x)
        }
    }

    private fun pointerRawY(event: MotionEvent, pointerIndex: Int): Float {
        return if (pointerIndex == 0) {
            event.rawY
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            event.getRawY(pointerIndex)
        } else {
            event.rawY + (event.getY(pointerIndex) - event.y)
        }
    }

    fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = downRawX
                lastRawY = downRawY
                accumDragX = 0f
                accumDragY = 0f
                startW = getWidthPx()
                startH = getHeightPx()
                lastAppliedW = startW
                lastAppliedH = startH
                isDragging = false
                isResizing = event.x >= (startW - handleSizePx) && event.y >= (startH - handleSizePx)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else {
                    0
                }
                if (pIdx < 0) return true
                val curRawX = pointerRawX(event, pIdx)
                val curRawY = pointerRawY(event, pIdx)
                val totalDx = curRawX - downRawX
                val totalDy = curRawY - downRawY
                if (isResizing) {
                    val newW = (startW + totalDx).roundToInt().coerceIn(minSizePx, maxSizePx)
                    val newH = if (isSquareLocked) {
                        newW
                    } else {
                        (startH + totalDy).roundToInt().coerceIn(minSizePx, maxSizePx)
                    }
                    if (newW != lastAppliedW || newH != lastAppliedH) {
                        lastAppliedW = newW
                        lastAppliedH = newH
                        applyLiveSizePx(newW, newH)
                        callbacks.onControlResizeDelta(controlId, newW, newH)
                    }
                } else {
                    if (!isDragging && (abs(totalDx) > tapSlop || abs(totalDy) > tapSlop)) {
                        isDragging = true
                        accumDragX = totalDx
                        accumDragY = totalDy
                        val stepDx = accumDragX.toInt()
                        val stepDy = accumDragY.toInt()
                        if (stepDx != 0 || stepDy != 0) {
                            accumDragX -= stepDx
                            accumDragY -= stepDy
                            callbacks.onControlDragDelta(controlId, stepDx, stepDy)
                        }
                    } else if (isDragging) {
                        accumDragX += (curRawX - lastRawX)
                        accumDragY += (curRawY - lastRawY)
                        val stepDx = accumDragX.toInt()
                        val stepDy = accumDragY.toInt()
                        if (stepDx != 0 || stepDy != 0) {
                            accumDragX -= stepDx
                            accumDragY -= stepDy
                            callbacks.onControlDragDelta(controlId, stepDx, stepDy)
                        }
                    }
                }
                lastRawX = curRawX
                lastRawY = curRawY
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activePointerId) {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    when {
                        isResizing -> {
                            isResizing = false
                            callbacks.onControlResizeEnd(controlId, getWidthPx(), getHeightPx())
                        }
                        isDragging -> {
                            isDragging = false
                            callbacks.onControlDragEnd(controlId)
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                when {
                    isResizing -> {
                        isResizing = false
                        callbacks.onControlResizeEnd(controlId, getWidthPx(), getHeightPx())
                    }
                    isDragging -> {
                        isDragging = false
                        callbacks.onControlDragEnd(controlId)
                    }
                    event.actionMasked == MotionEvent.ACTION_UP -> {
                        callbacks.onControlEditTap(controlId)
                    }
                }
                return true
            }
        }
        return true
    }

    fun drawResizeGrip(canvas: Canvas, width: Int, height: Int) {
        canvas.drawLine(width - gripPad - gripLen, height - gripPad, width - gripPad, height - gripPad - gripLen, gripPaint)
        canvas.drawLine(width - gripPad - gripLen * 0.55f, height - gripPad, width - gripPad, height - gripPad - gripLen * 0.55f, gripPaint)
    }
}

/**
 * Resolves the effective primary key code for a button, normalizing legacy/Pojav names like
 * PRI/LMB/Attack and SEC/RMB/Place to MOUSE_LMB / MOUSE_RMB when keyCode is unset.
 */
internal fun resolveEffectiveButtonKeyCode(control: OverlayControl): Int {
    if (control.isMacroEnabled()) return control.keyCode
    if (control.keyCode == MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR || control.keyCode == MouseKeyCodes.KEY_NONE) {
        val upper = control.name.trim().uppercase(java.util.Locale.US)
        return when {
            upper == "PRI" || upper == "LMB" || upper == "LB" || upper == "ATK" ||
                upper.contains("ATTACK") || upper == "LEFT CLICK" || upper == "LEFT" ||
                upper == "HIT" || upper == "MINE" || upper == "BREAK" -> MouseKeyCodes.MOUSE_LMB
            upper == "SEC" || upper == "RMB" || upper == "RB" || upper == "USE" || upper == "PLACE" ||
                upper == "RIGHT CLICK" || upper == "RIGHT" -> MouseKeyCodes.MOUSE_RMB
            else -> control.keyCode
        }
    }
    return control.keyCode
}

/**
 * Lightweight native overlay Button window view supporting BOTH Play Mode (low-latency
 * ACTION_DOWN/ACTION_UP + swipeable hotbar/LMB/RMB handoff) and Edit Mode (drag, resize,
 * tap-to-edit, and multi-select bulk editing).
 */
@SuppressLint("ViewConstructor")
class PlayControlButtonView(
    context: Context,
    private val control: OverlayControl,
    private var targetWidthPx: Int,
    private var targetHeightPx: Int,
    private val isEditMode: Boolean,
    private val swipeThresholdPx: Float,
    private val inputDispatcher: InputDispatcher,
    private val swipeCoordinator: SwipeControlCoordinator,
    private val editCallbacks: ControlEditCallbacks? = null,
    initialBulkSelected: Boolean = false
) : View(context) {

    private val density = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFF00E5C3.toInt()
        textSize = 9.5f * density
    }
    private val swipeBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFFE5E5EA.toInt()
        textSize = 8f * density
    }
    private val selectBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }
    private val selectBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = 0xFF121212.toInt()
        textSize = 9.5f * density
    }
    private val rect = RectF()

    private val baseFillColor = blendAlpha(parseArgbInt(control.bgArgb, 0x4D000000), control.opacity)
    private val baseStrokeColor = blendAlpha(parseArgbInt(control.strokeArgb, 0xFFFFFFFF.toInt()), control.opacity.coerceAtLeast(35))
    private val textColor = Color.argb(((control.opacity / 100f).coerceIn(0.4f, 1f) * 255).toInt(), 255, 255, 255)
    private val cornerPx = control.cornerRadiusDp * density
    private val isMacroControl = control.isMacroEnabled()
    private val resolvedPrimaryKeyCode: Int = resolveEffectiveButtonKeyCode(control)
    private val resolvedMacroSlots = control.effectiveMacroSlots()
    private val macroBadgeText = "M${resolvedMacroSlots.size}"
    private val macroBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFFD1D1D6.toInt()
        textSize = 8.5f * density
    }
    private val shortKeyLabel = if (isMacroControl) {
        val modeTag = if (control.effectiveMacroExecutionMode() == MacroExecutionMode.SEQUENTIAL) {
            "${control.effectiveMacroDelayMs()}ms"
        } else {
            "SIM"
        }
        val keysPreview = resolvedMacroSlots.take(2).joinToString("+") { KeyMappingCatalog.resolveShortLabel(it.keyCode) }
        if (resolvedMacroSlots.size > 2) "${resolvedMacroSlots.size}S·$modeTag" else "$keysPreview·$modeTag"
    } else {
        KeyMappingCatalog.resolveShortLabel(resolvedPrimaryKeyCode)
    }
    private val selfSwipeTarget = SwipeableTarget(
        controlId = control.id,
        keyCode = resolvedPrimaryKeyCode,
        name = control.name,
        extraKeyCodes = control.extraKeyCodes,
        isMacro = isMacroControl,
        macroSlots = resolvedMacroSlots,
        macroExecutionMode = control.effectiveMacroExecutionMode()
    )
    private val activeStrokeW = 2.0f * density
    private val selectedStrokeW = 2.6f * density
    private val idleStrokeW = 1.3f * density

    private var cachedCenterX = 0f
    private var cachedBaseline = 0f
    private var cachedEditTopBaseline = 0f
    private var cachedEditSubBaseline = 0f

    private var isPressedLocally = false
    private var isExternalSwipePressed = false
    private var isToggledOn = false
    private var isEditBulkSelected = initialBulkSelected
    private val springPressAnimator = ViewSpringPressAnimator(this, pressedScale = 0.91f)

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var hasEnteredSwipeChain = false
    private var activeSwipeTarget: SwipeableTarget? = null
    var onPhysicalMouseGenericMotion: ((MotionEvent) -> Boolean)? = null

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        // Dedicated isolated OnTouchListener ensures button presses (Attack, LMB, RMB, Macros)
        // never propagate into parent layout state updates or trigger overlay view refreshes.
        setOnTouchListener { _, event -> handleIsolatedTouchEvent(event) }
    }

    private fun syncSpringScale() {
        springPressAnimator.setPressed(isPressedLocally || isExternalSwipePressed)
    }

    private val editHelper = if (isEditMode && editCallbacks != null) {
        EditModeTouchHelper(
            controlId = control.id,
            density = density,
            isSquareLocked = false,
            getWidthPx = { targetWidthPx },
            getHeightPx = { targetHeightPx },
            applyLiveSizePx = { w, h ->
                targetWidthPx = w
                targetHeightPx = h
                requestLayout()
                invalidate()
            },
            callbacks = editCallbacks
        )
    } else null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(targetWidthPx, targetHeightPx)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w * 0.5f
        pivotY = h * 0.5f
        cachedCenterX = w * 0.5f
        textPaint.textSize = (12.5f * density).coerceAtMost(h * 0.38f)
        val textHalf = (textPaint.descent() + textPaint.ascent()) * 0.5f
        cachedBaseline = h * 0.5f - textHalf
        cachedEditTopBaseline = h * 0.44f - textHalf
        cachedEditSubBaseline = h * 0.74f - (subTextPaint.descent() + subTextPaint.ascent()) * 0.5f
    }

    fun setExternalPressed(pressed: Boolean) {
        if (isExternalSwipePressed != pressed) {
            isExternalSwipePressed = pressed
            syncSpringScale()
            invalidate()
        }
    }

    fun setEditBulkSelected(selected: Boolean) {
        if (isEditBulkSelected != selected) {
            isEditBulkSelected = selected
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val active = isPressedLocally || isExternalSwipePressed || isToggledOn
        val editActive = editHelper?.isInteracting == true
        val strokeW = when {
            isEditMode && isEditBulkSelected -> selectedStrokeW
            active || isEditMode -> activeStrokeW
            else -> idleStrokeW
        }
        val inset = strokeW * 0.5f
        rect.set(inset, inset, width - inset, height - inset)

        fillPaint.color = when {
            isEditMode && isEditBulkSelected -> 0x55FFFFFF
            editActive || active -> if (isMacroControl) 0x55D1D1D6 else 0x55FFFFFF
            isEditMode -> 0x851C1C1E.toInt()
            else -> baseFillColor
        }
        strokePaint.color = when {
            isEditMode && isEditBulkSelected -> 0xFFFFFFFF.toInt()
            active -> if (isMacroControl) 0xFFE5E5EA.toInt() else 0xFFFFFFFF.toInt()
            isEditMode -> if (isMacroControl) 0xFFD1D1D6.toInt() else 0xFFFFFFFF.toInt()
            else -> baseStrokeColor
        }
        strokePaint.strokeWidth = strokeW

        canvas.drawRoundRect(rect, cornerPx, cornerPx, fillPaint)
        canvas.drawRoundRect(rect, cornerPx, cornerPx, strokePaint)

        textPaint.color = when {
            isEditMode && isEditBulkSelected -> 0xFFFFFFFF.toInt()
            active -> 0xFFFFFFFF.toInt()
            else -> textColor
        }

        if (isEditMode) {
            subTextPaint.color = if (isEditBulkSelected) 0xFFFFFFFF.toInt() else if (isMacroControl) 0xFFD1D1D6.toInt() else 0xFFB4B4BA.toInt()
            canvas.drawText(control.name, cachedCenterX, cachedEditTopBaseline, textPaint)
            canvas.drawText(shortKeyLabel, cachedCenterX, cachedEditSubBaseline, subTextPaint)
            if (control.swipeable) {
                canvas.drawText("SW", 4.5f * density, 10.5f * density, swipeBadgePaint)
            }
            if (isEditBulkSelected) {
                val badgeR = 6.5f * density
                val cx = width - badgeR - 3f * density
                val cy = badgeR + 3f * density
                canvas.drawCircle(cx, cy, badgeR, selectBadgeBgPaint)
                val checkBase = cy - (selectBadgeTextPaint.descent() + selectBadgeTextPaint.ascent()) * 0.5f
                canvas.drawText("✓", cx, checkBase, selectBadgeTextPaint)
            }
            editHelper?.drawResizeGrip(canvas, width, height)
        } else {
            canvas.drawText(control.name, cachedCenterX, cachedBaseline, textPaint)
            if (isMacroControl) {
                canvas.drawText(macroBadgeText, width - 5f * density, 11f * density, macroBadgePaint)
            }
        }
    }

    private fun triggerTarget(
        target: SwipeableTarget,
        pressed: Boolean,
        sourceTag: String,
        isToggleAction: Boolean = control.isToggle
    ) {
        if (target.isMacro) {
            if (pressed) {
                inputDispatcher.startMacro(
                    controlId = target.controlId,
                    slots = target.macroSlots,
                    mode = target.macroExecutionMode,
                    sourceTag = sourceTag,
                    holdUntilRelease = target.macroExecutionMode == MacroExecutionMode.SIMULTANEOUS
                )
            } else {
                inputDispatcher.releaseMacro(
                    controlId = target.controlId,
                    sourceTag = sourceTag,
                    forceCancel = isToggleAction && target.macroExecutionMode == MacroExecutionMode.SIMULTANEOUS
                )
            }
        } else {
            inputDispatcher.sendControlCombo(
                primaryCode = target.keyCode,
                extraCodes = target.extraKeyCodes,
                pressed = pressed,
                sourceTag = sourceTag
            )
        }
    }

    @Volatile
    var consumeAllRawMouseEvents: Boolean = false

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        return false
    }

    private fun handleIsolatedTouchEvent(event: MotionEvent): Boolean {
        // Never allow injected SOURCE_MOUSE clicks/hovers or Camera Touch-Drag pointer (id=9)
        // to re-trigger this overlay button or cause recursive input loops.
        if (isInjectedMouseMotionEvent(event) || isInjectedCameraTouchEvent(event)) {
            return false
        }
        if (consumeAllRawMouseEvents && isPhysicalMouseMotionEvent(event)) {
            onPhysicalMouseGenericMotion?.invoke(event)
            return true
        }

        if (editHelper != null) {
            val handled = editHelper.onTouch(event)
            invalidate()
            return handled
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pId = event.getPointerId(0)
                activePointerId = pId
                downRawX = event.rawX
                downRawY = event.rawY
                hasEnteredSwipeChain = false
                if (control.isToggle) {
                    if (isMacroControl && selfSwipeTarget.macroExecutionMode == MacroExecutionMode.SEQUENTIAL) {
                        springPressAnimator.setPressed(true)
                        triggerTarget(
                            target = selfSwipeTarget,
                            pressed = true,
                            sourceTag = "MacroTap:${control.name}"
                        )
                    } else {
                        isToggledOn = !isToggledOn
                        springPressAnimator.setPressed(true)
                        triggerTarget(
                            target = selfSwipeTarget,
                            pressed = isToggledOn,
                            sourceTag = "Toggle:${control.name}"
                        )
                    }
                } else if (!isPressedLocally) {
                    isPressedLocally = true
                    syncSpringScale()
                    activeSwipeTarget = selfSwipeTarget
                    triggerTarget(
                        target = selfSwipeTarget,
                        pressed = true,
                        sourceTag = control.name
                    )
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Keep activePointerId locked to this button's primary finger without resetting
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else {
                    0
                }
                if (pIdx < 0) return true

                // Seamless swipeable chaining for keyboard keys, LMB/RMB mouse buttons, and swipeable macros:
                // cleanly releases exited buttons (including into empty space) and triggers entered buttons
                // without dropping touch focus or interrupting active camera movement.
                if (control.swipeable && !control.isToggle) {
                    val rawX = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        event.getRawX(pIdx)
                    } else if (pIdx == 0) {
                        event.rawX
                    } else {
                        event.rawX + (event.getX(pIdx) - event.x)
                    }
                    val rawY = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        event.getRawY(pIdx)
                    } else if (pIdx == 0) {
                        event.rawY
                    } else {
                        event.rawY + (event.getY(pIdx) - event.y)
                    }
                    val localX = event.getX(pIdx)
                    val localY = event.getY(pIdx)
                    val leftOwnBounds = localX < 0f || localX > width.toFloat() || localY < 0f || localY > height.toFloat()
                    val moved = hypot(rawX - downRawX, rawY - downRawY)
                    if (hasEnteredSwipeChain || leftOwnBounds || moved >= swipeThresholdPx) {
                        hasEnteredSwipeChain = true
                        val hovered = swipeCoordinator.findSwipeableControlAt(rawX, rawY)
                        val current = activeSwipeTarget
                        if (hovered?.controlId != current?.controlId) {
                            if (current != null) {
                                triggerTarget(current, pressed = false, sourceTag = "SwipeOut")
                                if (current.controlId == control.id) {
                                    isPressedLocally = false
                                    syncSpringScale()
                                    invalidate()
                                } else {
                                    swipeCoordinator.setExternalPressedVisual(current.controlId, false)
                                }
                            }
                            activeSwipeTarget = hovered
                            if (hovered != null) {
                                triggerTarget(hovered, pressed = true, sourceTag = "Swipe:${hovered.name}")
                                if (hovered.controlId == control.id) {
                                    isPressedLocally = true
                                    syncSpringScale()
                                    invalidate()
                                } else {
                                    swipeCoordinator.setExternalPressedVisual(hovered.controlId, true)
                                }
                            }
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                if (liftedId == activePointerId) {
                    releaseActivePointerTouch()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                releaseActivePointerTouch()
                return true
            }
        }
        return false
    }

    override fun onDetachedFromWindow() {
        springPressAnimator.detach()
        releaseIfHeld()
        super.onDetachedFromWindow()
    }

    private fun releaseActivePointerTouch() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        hasEnteredSwipeChain = false
        if (!control.isToggle) {
            val current = activeSwipeTarget
            if (current != null) {
                triggerTarget(current, pressed = false, sourceTag = "Release")
                if (current.controlId != control.id) {
                    swipeCoordinator.setExternalPressedVisual(current.controlId, false)
                }
            }
            activeSwipeTarget = null
            isPressedLocally = false
            syncSpringScale()
            invalidate()
        } else {
            springPressAnimator.setPressed(false)
        }
    }

    fun hasActiveTouch(): Boolean = activePointerId != MotionEvent.INVALID_POINTER_ID

    fun releaseIfHeld() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        hasEnteredSwipeChain = false
        if (isToggledOn) {
            isToggledOn = false
            triggerTarget(selfSwipeTarget, pressed = false, sourceTag = "Cleanup", isToggleAction = true)
        }
        activeSwipeTarget?.let { target ->
            triggerTarget(target, pressed = false, sourceTag = "Cleanup", isToggleAction = true)
        }
        activeSwipeTarget = null
        isPressedLocally = false
        isExternalSwipePressed = false
    }
}

/**
 * Native overlay Joystick window view supporting BOTH Play Mode (WASD + outer-edge Auto-Sprint)
 * and Edit Mode (drag, proportional corner-resize, tap-to-edit).
 */
@SuppressLint("ViewConstructor")
class PlayJoystickView(
    context: Context,
    private val control: OverlayControl,
    private var targetWidthPx: Int,
    private var targetHeightPx: Int,
    private val isEditMode: Boolean,
    private val inputDispatcher: InputDispatcher,
    private val editCallbacks: ControlEditCallbacks? = null
) : View(context) {

    private val density = resources.displayMetrics.density
    private val baseFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = blendAlpha(parseArgbInt(control.bgArgb, 0x5918181A), control.opacity)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val sprintRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = 0x29FFFFFF
    }
    private val knobFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val knobStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = 0xE6FFFFFF.toInt()
    }
    private val editLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFFFFFFFF.toInt()
        textSize = 10.5f * density
    }

    private val isSquareShape = control.joystickShape == JoystickShape.SQUARE
    private val baseStrokeColor = blendAlpha(parseArgbInt(control.strokeArgb, 0xCCB4B4BA.toInt()), control.opacity.coerceAtLeast(40))
    private val editLabel = if (control.autoSprint) "WASD+SPR" else "WASD"
    private val deadzone = control.deadzone.coerceIn(0.08f, 0.5f)
    private val axisThreshold = deadzone * 0.7f
    private val activeRingStrokeW = 3.0f * density
    private val idleRingStrokeW = 2.0f * density

    private val outerRect = RectF()
    private val sprintRect = RectF()
    private val knobRect = RectF()

    private var cachedCx = 0f
    private var cachedCy = 0f
    private var cachedRadius = 0f
    private var cachedTouchRadius = 16f
    private var cachedKnobR = 0f
    private var cachedMaxTravel = 0f
    private var cachedSquareCornerR = 0f
    private var cachedSprintCornerR = 0f
    private var cachedKnobCornerR = 0f
    private var cachedEditBaseline = 0f

    private var normX = 0f
    private var normY = 0f
    private var lastDrawnNormX = 0f
    private var lastDrawnNormY = 0f
    private var activeMask = 0

    // VSync-coalesced redraw scheduler prevents 240Hz-480Hz touch input from invalidating
    // the joystick multiple times within a single 120Hz frame while keeping key dispatch instant.
    private val choreographer: Choreographer = Choreographer.getInstance()
    private var redrawScheduled: Boolean = false
    private val redrawCallback = Choreographer.FrameCallback {
        redrawScheduled = false
        if (isAttachedToWindow) {
            invalidate()
        }
    }

    private fun scheduleVsyncInvalidate() {
        if (!redrawScheduled && isAttachedToWindow) {
            redrawScheduled = true
            choreographer.postFrameCallback(redrawCallback)
        }
    }

    init {
        isFocusable = false
        isFocusableInTouchMode = false
    }

    private val editHelper = if (isEditMode && editCallbacks != null) {
        EditModeTouchHelper(
            controlId = control.id,
            density = density,
            isSquareLocked = true,
            getWidthPx = { targetWidthPx },
            getHeightPx = { targetHeightPx },
            applyLiveSizePx = { w, h ->
                targetWidthPx = w
                targetHeightPx = h
                requestLayout()
                invalidate()
            },
            callbacks = editCallbacks
        )
    } else null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(targetWidthPx, targetHeightPx)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedCx = w * 0.5f
        cachedCy = h * 0.5f
        val minDim = minOf(w, h).toFloat()
        cachedRadius = (minDim * 0.5f) - 2f * density
        cachedTouchRadius = (minDim * 0.45f).coerceAtLeast(16f)
        cachedKnobR = cachedRadius * 0.32f
        cachedMaxTravel = if (isSquareShape) {
            (cachedRadius - cachedKnobR - 3f * density).coerceAtLeast(cachedRadius * 0.54f)
        } else {
            cachedRadius * 0.6f
        }
        cachedSquareCornerR = (cachedRadius * 0.22f).coerceIn(6f * density, 18f * density)
        cachedSprintCornerR = (cachedSquareCornerR * 0.82f).coerceAtLeast(4f * density)
        cachedKnobCornerR = (cachedKnobR * 0.42f).coerceAtLeast(4f * density)
        outerRect.set(
            cachedCx - cachedRadius,
            cachedCy - cachedRadius,
            cachedCx + cachedRadius,
            cachedCy + cachedRadius
        )
        val sprintHalf = cachedRadius * 0.86f
        sprintRect.set(
            cachedCx - sprintHalf,
            cachedCy - sprintHalf,
            cachedCx + sprintHalf,
            cachedCy + sprintHalf
        )
        cachedEditBaseline = cachedCy - (editLabelPaint.descent() + editLabelPaint.ascent()) * 0.5f
    }

    override fun onDraw(canvas: Canvas) {
        val cx = cachedCx
        val cy = cachedCy
        val radius = cachedRadius
        val sprinting = (activeMask and BIT_SPRINT) != 0

        ringPaint.color = if (isEditMode || sprinting) 0xFFFFFFFF.toInt() else baseStrokeColor
        ringPaint.strokeWidth = if (isEditMode || sprinting) activeRingStrokeW else idleRingStrokeW

        if (isSquareShape) {
            canvas.drawRoundRect(outerRect, cachedSquareCornerR, cachedSquareCornerR, baseFillPaint)
            canvas.drawRoundRect(outerRect, cachedSquareCornerR, cachedSquareCornerR, ringPaint)

            if (control.autoSprint) {
                sprintRingPaint.color = if (sprinting) 0x99FFFFFF.toInt() else 0x33FFFFFF
                canvas.drawRoundRect(sprintRect, cachedSprintCornerR, cachedSprintCornerR, sprintRingPaint)
            }
        } else {
            canvas.drawCircle(cx, cy, radius, baseFillPaint)
            canvas.drawCircle(cx, cy, radius, ringPaint)

            if (control.autoSprint) {
                sprintRingPaint.color = if (sprinting) 0x99FFFFFF.toInt() else 0x33FFFFFF
                canvas.drawCircle(cx, cy, radius * 0.86f, sprintRingPaint)
            }
        }

        val guideSpan = radius * 0.65f
        canvas.drawLine(cx, cy - guideSpan, cx, cy + guideSpan, guidePaint)
        canvas.drawLine(cx - guideSpan, cy, cx + guideSpan, cy, guidePaint)

        val kx = cx + normX * cachedMaxTravel
        val ky = cy + normY * cachedMaxTravel
        lastDrawnNormX = normX
        lastDrawnNormY = normY

        knobFillPaint.color = if (sprinting || isEditMode) 0xB3FFFFFF.toInt() else 0xA69E9E9E.toInt()
        if (isSquareShape) {
            knobRect.set(kx - cachedKnobR, ky - cachedKnobR, kx + cachedKnobR, ky + cachedKnobR)
            canvas.drawRoundRect(knobRect, cachedKnobCornerR, cachedKnobCornerR, knobFillPaint)
            canvas.drawRoundRect(knobRect, cachedKnobCornerR, cachedKnobCornerR, knobStrokePaint)
        } else {
            canvas.drawCircle(kx, ky, cachedKnobR, knobFillPaint)
            canvas.drawCircle(kx, ky, cachedKnobR, knobStrokePaint)
        }

        if (isEditMode) {
            canvas.drawText(editLabel, cx, cachedEditBaseline, editLabelPaint)
            editHelper?.drawResizeGrip(canvas, width, height)
        }
    }

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    var onPhysicalMouseGenericMotion: ((MotionEvent) -> Boolean)? = null
    @Volatile
    var consumeAllRawMouseEvents: Boolean = false

    fun hasActiveTouch(): Boolean = activePointerId != MotionEvent.INVALID_POINTER_ID

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isInjectedMouseMotionEvent(event) || isInjectedCameraTouchEvent(event)) {
            return false
        }
        if (consumeAllRawMouseEvents && isPhysicalMouseMotionEvent(event)) {
            onPhysicalMouseGenericMotion?.invoke(event)
            return true
        }
        if (editHelper != null) {
            val handled = editHelper.onTouch(event)
            invalidate()
            return handled
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                updateStick(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else {
                    0
                }
                if (pIdx >= 0) {
                    updateStick(event.getX(pIdx), event.getY(pIdx))
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                if (liftedId == activePointerId) {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    releaseAllKeys()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                releaseAllKeys()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        if (redrawScheduled) {
            redrawScheduled = false
            choreographer.removeFrameCallback(redrawCallback)
        }
        activePointerId = MotionEvent.INVALID_POINTER_ID
        releaseAllKeys()
        super.onDetachedFromWindow()
    }

    private fun updateStick(touchX: Float, touchY: Float) {
        val dx = touchX - cachedCx
        val dy = touchY - cachedCy
        val sample = control.joystickShape.computeAxes(dx, dy, cachedTouchRadius)
        normX = sample.normX
        normY = sample.normY

        val mag = sample.magnitude
        var desiredMask = 0
        if (mag >= deadzone) {
            if (normY < -axisThreshold) desiredMask = desiredMask or BIT_W
            if (normY > axisThreshold) desiredMask = desiredMask or BIT_S
            if (normX < -axisThreshold) desiredMask = desiredMask or BIT_A
            if (normX > axisThreshold) desiredMask = desiredMask or BIT_D
            if (control.autoSprint && mag >= 0.86f && normY < -0.45f) {
                desiredMask = desiredMask or BIT_SPRINT
            }
        }

        val prevMask = activeMask
        if (desiredMask != prevMask) {
            // Release keys no longer held
            val released = prevMask and desiredMask.inv()
            if (released != 0) {
                if ((released and BIT_W) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_W, false, "Joystick")
                if ((released and BIT_A) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_A, false, "Joystick")
                if ((released and BIT_S) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_S, false, "Joystick")
                if ((released and BIT_D) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_D, false, "Joystick")
                if ((released and BIT_SPRINT) != 0) inputDispatcher.sendControlAction(control.sprintKeyCode, false, "Auto-Sprint")
            }
            // Press newly active keys
            val pressed = desiredMask and prevMask.inv()
            if (pressed != 0) {
                if ((pressed and BIT_W) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_W, true, "Joystick")
                if ((pressed and BIT_A) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_A, true, "Joystick")
                if ((pressed and BIT_S) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_S, true, "Joystick")
                if ((pressed and BIT_D) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_D, true, "Joystick")
                if ((pressed and BIT_SPRINT) != 0) inputDispatcher.sendControlAction(control.sprintKeyCode, true, "Auto-Sprint")
            }
            activeMask = desiredMask
            scheduleVsyncInvalidate()
        } else if (abs(normX - lastDrawnNormX) > 0.012f || abs(normY - lastDrawnNormY) > 0.012f) {
            scheduleVsyncInvalidate()
        }
    }

    fun releaseAllKeys() {
        val held = activeMask
        if (held != 0) {
            if ((held and BIT_W) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_W, false, "Joystick")
            if ((held and BIT_A) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_A, false, "Joystick")
            if ((held and BIT_S) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_S, false, "Joystick")
            if ((held and BIT_D) != 0) inputDispatcher.sendControlAction(KeyEvent.KEYCODE_D, false, "Joystick")
            if ((held and BIT_SPRINT) != 0) inputDispatcher.sendControlAction(control.sprintKeyCode, false, "Auto-Sprint")
            activeMask = 0
        }
        if (normX != 0f || normY != 0f) {
            normX = 0f
            normY = 0f
            scheduleVsyncInvalidate()
        }
    }

    companion object {
        private const val BIT_W = 1 shl 0
        private const val BIT_A = 1 shl 1
        private const val BIT_S = 1 shl 2
        private const val BIT_D = 1 shl 3
        private const val BIT_SPRINT = 1 shl 4
    }
}

/**
 * Native overlay Drawer header window view supporting BOTH Play Mode (expand/collapse children)
 * and Edit Mode (drag, resize, tap-to-edit drawer & child buttons).
 */
@SuppressLint("ViewConstructor")
class PlayDrawerHeaderView(
    context: Context,
    private val control: OverlayControl,
    private var targetWidthPx: Int,
    private var targetHeightPx: Int,
    private val isEditMode: Boolean,
    private var expanded: Boolean,
    private val onToggleExpanded: () -> Unit,
    private val editCallbacks: ControlEditCallbacks? = null
) : View(context) {

    private val density = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = 0xFFFFFFFF.toInt()
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFFD1D1D6.toInt()
        textSize = 9.5f * density
    }
    private val rect = RectF()
    private val baseFillColor = blendAlpha(parseArgbInt(control.bgArgb, 0x59141416), control.opacity)
    private val baseStrokeColor = blendAlpha(parseArgbInt(control.strokeArgb, 0xFFE5E5EA.toInt()), control.opacity.coerceAtLeast(45))
    private val cornerPx = control.cornerRadiusDp * density
    private var playLabel = "${control.name}${if (expanded) " ▴" else " ▾"}"
    private val editSubLabel = "${control.children.size} keys"
    private val activeStrokeW = 2.0f * density
    private val idleStrokeW = 1.3f * density

    fun setExpanded(isExpanded: Boolean) {
        if (expanded == isExpanded) return
        expanded = isExpanded
        playLabel = "${control.name}${if (expanded) " ▴" else " ▾"}"
        invalidate()
    }

    private var cachedCenterX = 0f
    private var cachedBaseline = 0f
    private var cachedEditTopBase = 0f
    private var cachedEditSubBase = 0f
    private val springPressAnimator = ViewSpringPressAnimator(this, pressedScale = 0.92f)

    init {
        isFocusable = false
        isFocusableInTouchMode = false
    }

    private val editHelper = if (isEditMode && editCallbacks != null) {
        EditModeTouchHelper(
            controlId = control.id,
            density = density,
            isSquareLocked = false,
            getWidthPx = { targetWidthPx },
            getHeightPx = { targetHeightPx },
            applyLiveSizePx = { w, h ->
                targetWidthPx = w
                targetHeightPx = h
                requestLayout()
                invalidate()
            },
            callbacks = editCallbacks
        )
    } else null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(targetWidthPx, targetHeightPx)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w * 0.5f
        pivotY = h * 0.5f
        cachedCenterX = w * 0.5f
        textPaint.textSize = (12f * density).coerceAtMost(h * 0.38f)
        val textHalf = (textPaint.descent() + textPaint.ascent()) * 0.5f
        cachedBaseline = h * 0.5f - textHalf
        cachedEditTopBase = h * 0.43f - textHalf
        cachedEditSubBase = h * 0.74f - (subTextPaint.descent() + subTextPaint.ascent()) * 0.5f
    }

    override fun onDraw(canvas: Canvas) {
        val strokeW = if (expanded || isEditMode) activeStrokeW else idleStrokeW
        val inset = strokeW * 0.5f
        rect.set(inset, inset, width - inset, height - inset)
        fillPaint.color = when {
            editHelper?.isInteracting == true -> 0x66FFFFFF
            expanded -> 0x802C2C2E.toInt()
            isEditMode -> 0x851C1C1E.toInt()
            else -> baseFillColor
        }
        strokePaint.color = if (expanded || isEditMode) 0xFFFFFFFF.toInt() else baseStrokeColor
        strokePaint.strokeWidth = strokeW

        canvas.drawRoundRect(rect, cornerPx, cornerPx, fillPaint)
        canvas.drawRoundRect(rect, cornerPx, cornerPx, strokePaint)

        if (isEditMode) {
            canvas.drawText(control.name, cachedCenterX, cachedEditTopBase, textPaint)
            canvas.drawText(editSubLabel, cachedCenterX, cachedEditSubBase, subTextPaint)
            editHelper?.drawResizeGrip(canvas, width, height)
        } else {
            canvas.drawText(playLabel, cachedCenterX, cachedBaseline, textPaint)
        }
    }

    private var isTouchingDrawer: Boolean = false
    var onPhysicalMouseGenericMotion: ((MotionEvent) -> Boolean)? = null
    @Volatile
    var consumeAllRawMouseEvents: Boolean = false

    fun hasActiveTouch(): Boolean = isTouchingDrawer

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        return false
    }

    override fun onDetachedFromWindow() {
        isTouchingDrawer = false
        springPressAnimator.detach()
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isInjectedMouseMotionEvent(event) || isInjectedCameraTouchEvent(event)) {
            return false
        }
        if (consumeAllRawMouseEvents && isPhysicalMouseMotionEvent(event)) {
            onPhysicalMouseGenericMotion?.invoke(event)
            return true
        }
        if (editHelper != null) {
            val handled = editHelper.onTouch(event)
            invalidate()
            return handled
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isTouchingDrawer = true
                springPressAnimator.setPressed(true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                isTouchingDrawer = false
                springPressAnimator.setPressed(false)
                onToggleExpanded()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isTouchingDrawer = false
                springPressAnimator.setPressed(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * Always-responsive tight-bounded draggable Floating Toggle Ball window.
 * Shows live Shizuku status dot and visually distinguishes Play ("HUD") vs Edit ("EDIT") mode.
 */
@SuppressLint("ViewConstructor")
class PlayToggleBallView(
    context: Context,
    private val targetSizePx: Int,
    private val onTap: () -> Unit,
    private val onDragDelta: (dx: Int, dy: Int) -> Unit,
    private val onDragEnd: () -> Unit,
    private val onDragStart: () -> Unit = {}
) : View(context) {

    private val density = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xEB161616.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        color = 0xCCFFFFFF.toInt()
    }
    private val pressedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x33FFFFFF.toInt()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFFFFFFFF.toInt()
        textSize = 9.5f * density
    }
    private val cpsTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = 0xFFA0A0A6.toInt()
        textSize = 8.2f * density
    }
    private val statusDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFB4B4BA.toInt()
    }

    private var editModeActive = false
    private var lastShizukuStatus: ShizukuStatus? = null
    private var lastA11yConnected: Boolean? = null
    private var lastHudVisible: Boolean? = null
    private var lastEditMode: Boolean? = null
    private var lmbCpsUnlimited = true
    private var lmbTargetCps = 20
    private var rmbCpsUnlimited = true
    private var rmbTargetCps = 20
    private var cpsBadgeText = "∞ CPS"

    private var cachedCx = 0f
    private var cachedCy = 0f
    private var cachedRadius = 0f
    private var cachedTopBaseline = 0f
    private var cachedCpsBaseline = 0f
    private var cachedDotX = 0f
    private var cachedDotY = 0f
    private val dotRadius = 4.2f * density

    // Strict drag vs single-tap gesture separation using system touch slop
    private val touchSlopPx = maxOf(
        ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        10f * density
    )
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false
    private var isBallPressed = false
    private var lastTapUptimeMs = 0L
    private val springPressAnimator = ViewSpringPressAnimator(this, pressedScale = 0.90f)

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        setOnTouchListener { _, event -> handleBallTouch(event) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(targetSizePx, targetSizePx)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w * 0.5f
        pivotY = h * 0.5f
        cachedCx = w * 0.5f
        cachedCy = h * 0.5f
        cachedRadius = (minOf(w, h) * 0.5f) - 2f * density
        cachedTopBaseline = (h * 0.42f) - (textPaint.descent() + textPaint.ascent()) * 0.5f
        cachedCpsBaseline = (h * 0.69f) - (cpsTextPaint.descent() + cpsTextPaint.ascent()) * 0.5f
        cachedDotX = cachedCx + cachedRadius * 0.62f
        cachedDotY = cachedCy - cachedRadius * 0.62f
    }

    override fun onDetachedFromWindow() {
        resetGestureVisuals()
        springPressAnimator.detach()
        super.onDetachedFromWindow()
    }

    fun hasActiveTouch(): Boolean =
        activePointerId != MotionEvent.INVALID_POINTER_ID || isDragging || isBallPressed

    fun updateState(
        shizukuStatus: ShizukuStatus,
        accessibilityConnected: Boolean,
        hudVisible: Boolean,
        isEditMode: Boolean
    ) {
        if (lastShizukuStatus == shizukuStatus &&
            lastA11yConnected == accessibilityConnected &&
            lastHudVisible == hudVisible &&
            lastEditMode == isEditMode
        ) {
            return
        }
        lastShizukuStatus = shizukuStatus
        lastA11yConnected = accessibilityConnected
        lastHudVisible = hudVisible
        lastEditMode = isEditMode
        editModeActive = isEditMode

        statusDotPaint.color = when {
            shizukuStatus == ShizukuStatus.CONNECTED -> 0xFFFFFFFF.toInt()
            shizukuStatus == ShizukuStatus.CONNECTING || accessibilityConnected -> 0xFF9E9E9E.toInt()
            else -> 0xFF555558.toInt()
        }
        bgPaint.color = if (isEditMode) 0xF228282B.toInt() else 0xEB161616.toInt()
        borderPaint.color = when {
            isEditMode -> 0xFFFFFFFF.toInt()
            hudVisible -> 0xCCFFFFFF.toInt()
            else -> 0x808E8E93.toInt()
        }
        textPaint.color = if (isEditMode) 0xFFFFFFFF.toInt() else 0xFFE5E5EA.toInt()
        invalidate()
    }

    /**
     * Immediately updates the live CPS target readout rendered on the floating ball
     * (invoked at 120Hz inside slider onValueChange without any disk I/O).
     */
    fun updateCpsState(
        lmbUnlimited: Boolean,
        lmbMaxCps: Int,
        rmbUnlimited: Boolean,
        rmbMaxCps: Int
    ) {
        val cleanLmb = lmbMaxCps.coerceIn(1, 50)
        val cleanRmb = rmbMaxCps.coerceIn(1, 50)
        if (lmbCpsUnlimited == lmbUnlimited &&
            lmbTargetCps == cleanLmb &&
            rmbCpsUnlimited == rmbUnlimited &&
            rmbTargetCps == cleanRmb
        ) {
            return
        }
        lmbCpsUnlimited = lmbUnlimited
        lmbTargetCps = cleanLmb
        rmbCpsUnlimited = rmbUnlimited
        rmbTargetCps = cleanRmb
        cpsBadgeText = when {
            lmbUnlimited && rmbUnlimited -> "∞ CPS"
            !lmbUnlimited && rmbUnlimited -> "${cleanLmb} CPS"
            lmbUnlimited && !rmbUnlimited -> "R${cleanRmb}"
            cleanLmb == cleanRmb -> "${cleanLmb} CPS"
            else -> "${cleanLmb}/${cleanRmb}"
        }
        cpsTextPaint.color = if (lmbUnlimited && rmbUnlimited) 0xFFA0A0A6.toInt() else 0xFFFFFFFF.toInt()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(cachedCx, cachedCy, cachedRadius, bgPaint)
        if (isBallPressed) {
            canvas.drawCircle(cachedCx, cachedCy, cachedRadius, pressedRingPaint)
        }
        canvas.drawCircle(cachedCx, cachedCy, cachedRadius, borderPaint)
        canvas.drawText(if (editModeActive) "EDIT" else "HUD", cachedCx, cachedTopBaseline, textPaint)
        canvas.drawText(cpsBadgeText, cachedCx, cachedCpsBaseline, cpsTextPaint)
        canvas.drawCircle(cachedDotX, cachedDotY, dotRadius, statusDotPaint)
    }

    var onPhysicalMouseGenericMotion: ((MotionEvent) -> Boolean)? = null
    @Volatile
    var consumeAllRawMouseEvents: Boolean = false

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun pointerRawX(event: MotionEvent, pointerIndex: Int): Float {
        return if (pointerIndex == 0) {
            event.rawX
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            event.getRawX(pointerIndex)
        } else {
            event.rawX + (event.getX(pointerIndex) - event.x)
        }
    }

    private fun pointerRawY(event: MotionEvent, pointerIndex: Int): Float {
        return if (pointerIndex == 0) {
            event.rawY
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            event.getRawY(pointerIndex)
        } else {
            event.rawY + (event.getY(pointerIndex) - event.y)
        }
    }

    private fun resetGestureVisuals() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        isDragging = false
        springPressAnimator.setPressed(false)
        if (isBallPressed) {
            isBallPressed = false
            invalidate()
        }
    }

    private fun handleBallTouch(event: MotionEvent): Boolean {
        if (isInjectedMouseMotionEvent(event) || isInjectedCameraTouchEvent(event)) {
            return false
        }
        if (consumeAllRawMouseEvents && isPhysicalMouseMotionEvent(event)) {
            onPhysicalMouseGenericMotion?.invoke(event)
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = downRawX
                lastRawY = downRawY
                isDragging = false
                springPressAnimator.setPressed(true)
                if (!isBallPressed) {
                    isBallPressed = true
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Keep tracking the primary pointer exclusively during multi-touch gameplay
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val curRawX = pointerRawX(event, idx)
                val curRawY = pointerRawY(event, idx)
                val totalDistance = hypot(
                    (curRawX - downRawX).toDouble(),
                    (curRawY - downRawY).toDouble()
                ).toFloat()

                if (!isDragging && totalDistance > touchSlopPx) {
                    isDragging = true
                    onDragStart()
                    val initDx = (curRawX - downRawX).roundToInt()
                    val initDy = (curRawY - downRawY).roundToInt()
                    lastRawX = downRawX + initDx
                    lastRawY = downRawY + initDy
                    if (initDx != 0 || initDy != 0) {
                        onDragDelta(initDx, initDy)
                    }
                    return true
                }

                if (isDragging) {
                    val dx = (curRawX - lastRawX).roundToInt()
                    val dy = (curRawY - lastRawY).roundToInt()
                    if (dx != 0 || dy != 0) {
                        lastRawX += dx
                        lastRawY += dy
                        onDragDelta(dx, dy)
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedIdx = event.actionIndex
                if (event.getPointerId(liftedIdx) == activePointerId) {
                    val wasDragging = isDragging
                    resetGestureVisuals()
                    if (wasDragging) {
                        onDragEnd()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                    resetGestureVisuals()
                    return true
                }
                val idx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                val curRawX = pointerRawX(event, idx)
                val curRawY = pointerRawY(event, idx)
                val totalDistance = hypot(
                    (curRawX - downRawX).toDouble(),
                    (curRawY - downRawY).toDouble()
                ).toFloat()
                val wasDragging = isDragging || totalDistance > touchSlopPx
                resetGestureVisuals()

                if (wasDragging) {
                    onDragEnd()
                } else {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastTapUptimeMs >= 240L) {
                        lastTapUptimeMs = now
                        performClick()
                        onTap()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasDragging = isDragging
                resetGestureVisuals()
                if (wasDragging) {
                    onDragEnd()
                }
                return true
            }
        }
        return false
    }
}

/**
 * Click-through PojavLauncher-style virtual mouse arrow pointer window.
 * Attached with FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE so injected SOURCE_MOUSE events
 * pass right through the arrow tip at (0, 0) into Minecraft underneath.
 */
@SuppressLint("ViewConstructor")
class VirtualMousePointerView(
    context: Context,
    initialSizeDp: Float
) : View(context) {

    private val density = resources.displayMetrics.density
    private var sizePx = (initialSizeDp.coerceIn(16f, 48f) * density).roundToInt().coerceAtLeast(24)

    private val arrowPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeJoin = Paint.Join.ROUND
        color = 0xFF121212.toInt()
    }
    private val hotspotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFE5E5EA.toInt()
    }

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        rebuildArrowPath()
    }

    fun updateSizeDp(sizeDp: Float) {
        val next = (sizeDp.coerceIn(16f, 48f) * density).roundToInt().coerceAtLeast(24)
        if (next != sizePx) {
            sizePx = next
            rebuildArrowPath()
            requestLayout()
            invalidate()
        }
    }

    private fun rebuildArrowPath() {
        val s = sizePx.toFloat()
        arrowPath.reset()
        // Sharp tip sits pixel-exact at (0.5, 0.5) so translationX/Y aligns directly with click hotspot
        arrowPath.moveTo(0.5f, 0.5f)
        arrowPath.lineTo(0.5f, s * 0.88f)
        arrowPath.lineTo(s * 0.28f, s * 0.66f)
        arrowPath.lineTo(s * 0.48f, s * 0.96f)
        arrowPath.lineTo(s * 0.62f, s * 0.88f)
        arrowPath.lineTo(s * 0.43f, s * 0.59f)
        arrowPath.lineTo(s * 0.78f, s * 0.59f)
        arrowPath.close()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(sizePx, sizePx)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, outlinePaint)
        canvas.drawCircle(2.0f * density.coerceAtMost(1.5f), 2.0f * density.coerceAtMost(1.5f), 1.8f * density, hotspotPaint)
    }
}

/**
 * Full-screen hardware-accelerated click-through container hosting [VirtualMousePointerView].
 * Moves the arrow strictly via RenderNode `translationX` / `translationY` (zero `updateViewLayout`
 * Binder IPC per frame) and compensates for any display cutout/notch inset via [getLocationOnScreen].
 */
@SuppressLint("ViewConstructor")
class VirtualMousePointerOverlay(
    context: Context,
    initialSizeDp: Float
) : FrameLayout(context) {

    private val pointerView = VirtualMousePointerView(context, initialSizeDp)
    private val locationOnScreen = IntArray(2)
    private var screenOffsetX: Float = 0f
    private var screenOffsetY: Float = 0f
    private var lastRawX: Float = 640f
    private var lastRawY: Float = 360f
    private var hasPosition: Boolean = false

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        isLongClickable = false
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        addView(pointerView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        getLocationOnScreen(locationOnScreen)
        screenOffsetX = locationOnScreen[0].toFloat()
        screenOffsetY = locationOnScreen[1].toFloat()
        if (hasPosition) {
            pointerView.translationX = lastRawX - screenOffsetX
            pointerView.translationY = lastRawY - screenOffsetY
        }
    }

    fun updateSizeDp(sizeDp: Float) {
        pointerView.updateSizeDp(sizeDp)
    }

    fun updateCursorPosition(rawX: Float, rawY: Float) {
        lastRawX = rawX
        lastRawY = rawY
        hasPosition = true
        pointerView.translationX = rawX - screenOffsetX
        pointerView.translationY = rawY - screenOffsetY
    }
}

/**
 * Zero-overdraw, full-screen transparent touch-to-mouse surface attached strictly BELOW all
 * overlay control windows, floating toggle ball, and cursor mode button whenever Virtual Cursor is ON.
 *
 * - Samples full Android MotionEvent touch history (120–240Hz) with exact timestamps.
 * - Filters digitizer spikes & micro-jitter and applies dynamic touch acceleration via
 *   [CameraMotionProcessor] so slow drags feel precise and fast swipes accelerate naturally.
 * - Syncs output emission strictly to display VSYNC via [Choreographer] (only while actively
 *   touched — zero idle CPU usage) for silky-smooth, lag-free camera panning & cursor motion.
 * - Handles multi-touch pointer IDs independently so one finger can pan the camera while another
 *   finger presses LB, RB, WASD, or macros simultaneously without jumps or freezes.
 * - Supports quick single-tap click in Visible Cursor Mode and Touch-Drag Mode (MB) without phantom drags.
 */
/**
 * Pure, unit-testable state machine disambiguating:
 * - 1-finger quick tap -> Right-Click (`BUTTON_SECONDARY`, 45ms pulse)
 * - 1-finger hold/drag past 50ms (when [enableRightClickHold] is true, e.g., M-B Blox Fruits) ->
 *   holds `BUTTON_SECONDARY` with `ACTION_MOVE` until all fingers lift
 * - 2-finger tap/hold within 50ms -> cancels pending Right-Click, marks [isTwoFingerGesture] = true,
 *   and fires Left-Click (`BUTTON_PRIMARY`), ignoring remaining finger lifts until final `ACTION_UP`/`CANCEL`.
 * - Early movement past tap slop before 50ms -> cancels pending Right-Click for clean cursor/camera drag.
 */
internal class VirtualCursorTapDisambiguator {
    enum class UpOutcome {
        NONE,
        RELEASE_LEFT_CLICK,
        RELEASE_RIGHT_CLICK,
        RIGHT_CLICK_TAP
    }

    var isTwoFingerGesture: Boolean = false
        private set
    var pendingRightClickCommit: Boolean = false
        private set
    var rightClickHoldActive: Boolean = false
        private set
    var leftClickHoldActive: Boolean = false
        private set
    var exceededTapSlop: Boolean = false
        private set

    fun onFirstFingerDown() {
        reset()
        pendingRightClickCommit = true
    }

    /**
     * Returns `true` when the 2nd finger cancels the pending Right-Click and starts Left-Click.
     */
    fun onPointerDown(pointerCount: Int): Boolean {
        if (pointerCount >= 2 &&
            pendingRightClickCommit &&
            !isTwoFingerGesture &&
            !exceededTapSlop &&
            !rightClickHoldActive
        ) {
            pendingRightClickCommit = false
            isTwoFingerGesture = true
            leftClickHoldActive = true
            return true
        }
        return false
    }

    /**
     * Called when the 50ms disambiguation timer expires without a 2nd finger or slop movement.
     * Returns `true` when a held Right-Click (`BUTTON_SECONDARY`) should start immediately.
     */
    fun onDisambiguationTimeout(enableRightClickHold: Boolean): Boolean {
        if (!pendingRightClickCommit || isTwoFingerGesture || exceededTapSlop) {
            pendingRightClickCommit = false
            return false
        }
        pendingRightClickCommit = false
        if (enableRightClickHold) {
            rightClickHoldActive = true
            return true
        }
        return false
    }

    /**
     * Returns `true` when this movement just crossed tap slop and cancelled any pending Right-Click.
     */
    fun onExceededTapSlop(): Boolean {
        if (exceededTapSlop) return false
        exceededTapSlop = true
        val cancelled = pendingRightClickCommit
        pendingRightClickCommit = false
        return cancelled
    }

    /**
     * Returns `true` when lifting a secondary/remaining pointer should be ignored because a
     * 2-finger Left-Click gesture is currently active.
     */
    fun shouldIgnorePointerUp(): Boolean = isTwoFingerGesture

    fun onFinalUpOrCancel(isCleanUp: Boolean, allowTapClick: Boolean, elapsedMs: Long): UpOutcome {
        val outcome = when {
            isTwoFingerGesture -> {
                if (leftClickHoldActive) UpOutcome.RELEASE_LEFT_CLICK else UpOutcome.NONE
            }
            rightClickHoldActive -> UpOutcome.RELEASE_RIGHT_CLICK
            isCleanUp && allowTapClick && !exceededTapSlop && elapsedMs <= QUICK_TAP_MAX_MS -> {
                UpOutcome.RIGHT_CLICK_TAP
            }
            else -> UpOutcome.NONE
        }
        reset()
        return outcome
    }

    fun reset() {
        isTwoFingerGesture = false
        pendingRightClickCommit = false
        rightClickHoldActive = false
        leftClickHoldActive = false
        exceededTapSlop = false
    }

    companion object {
        const val DISAMBIGUATION_WINDOW_MS = 50L
        const val QUICK_TAP_MAX_MS = 450L
    }
}

@SuppressLint("ViewConstructor")
class FullScreenVirtualMouseSurfaceView(
    context: Context,
    private val onMoveCursorDelta: (dxPx: Float, dyPx: Float) -> Unit,
    private val onDragFinished: (wasMoved: Boolean) -> Unit,
    private val onDragStarted: () -> Unit = {},
    private val onSingleTapClick: () -> Unit = {},
    private val onRightClickTap: () -> Unit = onSingleTapClick,
    private val onRightClickHoldChanged: (pressed: Boolean) -> Unit = {},
    private val onRightClickDragDelta: (dxPx: Float, dyPx: Float) -> Unit = { _, _ -> },
    private val onLeftClickHoldChanged: (pressed: Boolean) -> Unit = {},
    private val onPhysicalMouseScroll: (vScroll: Float) -> Unit = {},
    private val onPhysicalMouseButton: (buttonMask: Int, pressed: Boolean) -> Unit = { _, _ -> },
    private val onHoverCursorDelta: (dxPx: Float, dyPx: Float) -> Unit = { _, _ -> }
) : View(context) {

    @Volatile
    var isFingerDown: Boolean = false
        private set

    @Volatile
    var isVisibleCursorMode: Boolean = false

    @Volatile
    var isTouchDragMode: Boolean = false

    @Volatile
    var consumeAllRawMouseEvents: Boolean = false

    @Volatile
    var accelerationEnabled: Boolean = true

    @Volatile
    var accelerationStrength: Float = 1.0f

    @Volatile
    var cameraSmoothing: Float = 0.45f

    private val density = resources.displayMetrics.density
    private val tapSlopPx = maxOf(
        ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        8f * density
    )

    private val motionProcessor = CameraMotionProcessor(density)
    private val physicalMouseReader = PhysicalMouseDeltaReader()
    private val choreographer: Choreographer = Choreographer.getInstance()
    private val gestureHandler = Handler(Looper.getMainLooper())
    private val tapDisambiguator = VirtualCursorTapDisambiguator()
    private val frameDeltaBuf = FloatArray(2)
    private var vsyncRunning = false

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var physicalMouseButtonsDownMask = 0
    private var downX = 0f
    private var downY = 0f
    private var downUptimeMs = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var lastSampleTimeMs = 0L
    private var hasMoved = false
    private var exceededTapSlop = false
    private var startedDrag = false
    private val rightClickCommitRunnable = Runnable {
        if (!isFingerDown || (!isTouchDragMode && !isVisibleCursorMode)) return@Runnable
        if (tapDisambiguator.onDisambiguationTimeout(enableRightClickHold = isTouchDragMode)) {
            onRightClickHoldChanged(true)
        }
    }

    private val vsyncCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!vsyncRunning) return
            if (motionProcessor.consumeFrameDelta(frameDeltaBuf)) {
                if (isTouchDragMode && !isFingerDown && physicalMouseButtonsDownMask == 0) {
                    onHoverCursorDelta(frameDeltaBuf[0], frameDeltaBuf[1])
                } else {
                    hasMoved = true
                    onMoveCursorDelta(frameDeltaBuf[0], frameDeltaBuf[1])
                }
            }
            if (isFingerDown || physicalMouseButtonsDownMask != 0 || motionProcessor.hasPendingMotion()) {
                choreographer.postFrameCallback(this)
            } else {
                vsyncRunning = false
            }
        }
    }

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        setBackgroundColor(Color.TRANSPARENT)
        setWillNotDraw(true)
        setOnTouchListener { _, event -> handleSurfaceTouch(event) }
    }

    override fun onDetachedFromWindow() {
        gestureHandler.removeCallbacks(rightClickCommitRunnable)
        stopVsyncLoop()
        motionProcessor.reset()
        physicalMouseReader.reset()
        physicalMouseButtonsDownMask = 0
        tapDisambiguator.reset()
        super.onDetachedFromWindow()
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = handlePhysicalMouseEvent(event)
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = handlePhysicalMouseEvent(event)
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = handlePhysicalMouseEvent(event)
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        // Never intercept or consume Nexus Control's own injected SOURCE_MOUSE events
        return false
    }

    fun handlePhysicalMouseEvent(event: MotionEvent): Boolean {
        if (!isPhysicalMouseMotionEvent(event)) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (vScroll.isFinite() && vScroll != 0f) {
                    onPhysicalMouseScroll(vScroll)
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE,
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_CANCEL -> {
                syncPhysicalMouseButtons(
                    if (event.actionMasked == MotionEvent.ACTION_CANCEL) 0 else event.buttonState
                )
            }
        }

        val moved = physicalMouseReader.feedEvent(
            event = event,
            processor = motionProcessor,
            isVisibleCursorMode = isVisibleCursorMode || isTouchDragMode,
            accelerationEnabled = accelerationEnabled,
            accelerationStrength = accelerationStrength,
            smoothingAmount = cameraSmoothing
        )
        if (moved) {
            startVsyncLoopIfNeeded()
        }
        return true
    }

    private fun syncPhysicalMouseButtons(newButtonState: Int) {
        val target = newButtonState and PHYSICAL_MOUSE_RELEVANT_MASK
        val changed = target xor physicalMouseButtonsDownMask
        if (changed == 0) return

        for (btn in PHYSICAL_MOUSE_BUTTON_MASKS) {
            if ((changed and btn) != 0) {
                val pressed = (target and btn) != 0
                onPhysicalMouseButton(btn, pressed)
            }
        }
        physicalMouseButtonsDownMask = target
    }

    private fun startVsyncLoopIfNeeded() {
        if (!vsyncRunning) {
            vsyncRunning = true
            choreographer.postFrameCallback(vsyncCallback)
        }
    }

    private fun stopVsyncLoop() {
        if (vsyncRunning) {
            vsyncRunning = false
            choreographer.removeFrameCallback(vsyncCallback)
        }
    }

    private fun handleSurfaceTouch(event: MotionEvent): Boolean {
        if (isInjectedMouseMotionEvent(event) || isInjectedCameraTouchEvent(event)) {
            return false
        }
        if (isPhysicalMouseMotionEvent(event)) {
            return handlePhysicalMouseEvent(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureHandler.removeCallbacks(rightClickCommitRunnable)
                isFingerDown = true
                activePointerId = event.getPointerId(0)
                downX = event.getX(0)
                downY = event.getY(0)
                downUptimeMs = SystemClock.uptimeMillis()
                lastX = downX
                lastY = downY
                lastSampleTimeMs = event.eventTime
                hasMoved = false
                exceededTapSlop = false
                motionProcessor.reset()
                if (isTouchDragMode || isVisibleCursorMode) {
                    // Defer shrinking the full-screen overlay until movement exceeds tap slop so
                    // 2-finger taps are ALWAYS captured cleanly without leaking touches into Roblox.
                    startedDrag = false
                    tapDisambiguator.onFirstFingerDown()
                    gestureHandler.postDelayed(
                        rightClickCommitRunnable,
                        VirtualCursorTapDisambiguator.DISAMBIGUATION_WINDOW_MS
                    )
                } else {
                    // Mode A (Native Mouse / Minecraft): UNTOUCHED
                    startedDrag = true
                    onDragStarted()
                    startVsyncLoopIfNeeded()
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                isFingerDown = true
                if (isTouchDragMode || isVisibleCursorMode) {
                    if (tapDisambiguator.onPointerDown(event.pointerCount)) {
                        gestureHandler.removeCallbacks(rightClickCommitRunnable)
                        stopVsyncLoop()
                        motionProcessor.reset()
                        onLeftClickHoldChanged(true)
                        return true
                    }
                    if (tapDisambiguator.isTwoFingerGesture) {
                        return true
                    }
                }
                // Keep activePointerId locked on the primary finger without resetting or stuttering
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                    val idx = event.actionIndex
                    activePointerId = event.getPointerId(idx)
                    lastX = event.getX(idx)
                    lastY = event.getY(idx)
                    lastSampleTimeMs = event.eventTime
                    motionProcessor.reset()
                    startVsyncLoopIfNeeded()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (tapDisambiguator.isTwoFingerGesture) {
                    return true
                }
                var pIdx = event.findPointerIndex(activePointerId)
                if (pIdx < 0) {
                    if (event.pointerCount <= 0) return true
                    // Resilient recovery: re-acquire remaining finger without jumping or locking
                    pIdx = 0
                    activePointerId = event.getPointerId(0)
                    lastX = event.getX(0)
                    lastY = event.getY(0)
                    lastSampleTimeMs = event.eventTime
                    motionProcessor.reset()
                    return true
                }

                if (tapDisambiguator.rightClickHoldActive) {
                    val curX = event.getX(pIdx)
                    val curY = event.getY(pIdx)
                    val dx = curX - lastX
                    val dy = curY - lastY
                    lastX = curX
                    lastY = curY
                    lastSampleTimeMs = event.eventTime
                    if (dx != 0f || dy != 0f) {
                        onRightClickDragDelta(dx, dy)
                    }
                    return true
                }

                val visibleMode = isVisibleCursorMode
                val touchDragMode = isTouchDragMode
                val tapMode = visibleMode || touchDragMode
                val accelOn = accelerationEnabled
                val accelStrength = accelerationStrength
                val smoothing = cameraSmoothing

                // Sample full Android historical touch points for silky-smooth high-Hz tracking
                val historySize = event.historySize
                for (h in 0 until historySize) {
                    val hx = event.getHistoricalX(pIdx, h)
                    val hy = event.getHistoricalY(pIdx, h)
                    val ht = event.getHistoricalEventTime(h)
                    val dx = hx - lastX
                    val dy = hy - lastY
                    val dtMs = (ht - lastSampleTimeMs).coerceAtLeast(1L).toFloat()
                    if (!exceededTapSlop &&
                        hypot((hx - downX).toDouble(), (hy - downY).toDouble()).toFloat() > tapSlopPx
                    ) {
                        exceededTapSlop = true
                        if (tapDisambiguator.onExceededTapSlop()) {
                            gestureHandler.removeCallbacks(rightClickCommitRunnable)
                        }
                        if (tapMode && !startedDrag) {
                            startedDrag = true
                            onDragStarted()
                        }
                    }
                    if ((!tapMode || exceededTapSlop) && (dx != 0f || dy != 0f)) {
                        motionProcessor.pushSample(
                            rawDxPx = dx,
                            rawDyPx = dy,
                            dtMs = dtMs,
                            isVisibleCursorMode = visibleMode,
                            accelerationEnabled = accelOn,
                            accelerationStrength = accelStrength,
                            smoothingAmount = smoothing
                        )
                    }
                    lastX = hx
                    lastY = hy
                    lastSampleTimeMs = ht
                }

                val curX = event.getX(pIdx)
                val curY = event.getY(pIdx)
                val curT = event.eventTime
                val dx = curX - lastX
                val dy = curY - lastY
                val dtMs = (curT - lastSampleTimeMs).coerceAtLeast(1L).toFloat()
                if (!exceededTapSlop &&
                    hypot((curX - downX).toDouble(), (curY - downY).toDouble()).toFloat() > tapSlopPx
                ) {
                    exceededTapSlop = true
                    if (tapDisambiguator.onExceededTapSlop()) {
                        gestureHandler.removeCallbacks(rightClickCommitRunnable)
                    }
                    if (tapMode && !startedDrag) {
                        startedDrag = true
                        onDragStarted()
                    }
                }
                if ((!tapMode || exceededTapSlop) && (dx != 0f || dy != 0f)) {
                    motionProcessor.pushSample(
                        rawDxPx = dx,
                        rawDyPx = dy,
                        dtMs = dtMs,
                        isVisibleCursorMode = visibleMode,
                        accelerationEnabled = accelOn,
                        accelerationStrength = accelStrength,
                        smoothingAmount = smoothing
                    )
                    startVsyncLoopIfNeeded()
                }
                lastX = curX
                lastY = curY
                lastSampleTimeMs = curT
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (tapDisambiguator.shouldIgnorePointerUp()) {
                    // Ignore lifting fingers during a 2-finger Left-Click so we NEVER emit a stray Right-Click.
                    return true
                }
                val liftedIdx = event.actionIndex
                val liftedId = event.getPointerId(liftedIdx)
                if (liftedId == activePointerId) {
                    // Hand off cleanly to any remaining finger without resetting or jumping camera
                    var nextIdx = -1
                    for (i in 0 until event.pointerCount) {
                        if (i != liftedIdx) {
                            nextIdx = i
                            break
                        }
                    }
                    if (nextIdx >= 0) {
                        activePointerId = event.getPointerId(nextIdx)
                        lastX = event.getX(nextIdx)
                        lastY = event.getY(nextIdx)
                        lastSampleTimeMs = event.eventTime
                        motionProcessor.reset()
                    } else {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gestureHandler.removeCallbacks(rightClickCommitRunnable)
                val isCleanUp = event.actionMasked == MotionEvent.ACTION_UP
                val elapsedMs = SystemClock.uptimeMillis() - downUptimeMs
                val tapMode = isVisibleCursorMode || isTouchDragMode

                val outcome = tapDisambiguator.onFinalUpOrCancel(
                    isCleanUp = isCleanUp,
                    allowTapClick = tapMode,
                    elapsedMs = elapsedMs
                )
                when (outcome) {
                    VirtualCursorTapDisambiguator.UpOutcome.RELEASE_LEFT_CLICK -> {
                        resetGesture()
                        onLeftClickHoldChanged(false)
                        return true
                    }
                    VirtualCursorTapDisambiguator.UpOutcome.RELEASE_RIGHT_CLICK -> {
                        resetGesture()
                        onRightClickHoldChanged(false)
                        return true
                    }
                    VirtualCursorTapDisambiguator.UpOutcome.RIGHT_CLICK_TAP -> {
                        resetGesture()
                        onRightClickTap()
                        return true
                    }
                    VirtualCursorTapDisambiguator.UpOutcome.NONE -> {
                        if ((!tapMode || startedDrag) && motionProcessor.flushResidual(frameDeltaBuf)) {
                            hasMoved = true
                            onMoveCursorDelta(frameDeltaBuf[0], frameDeltaBuf[1])
                        }
                        val moved = hasMoved && startedDrag
                        resetGesture()
                        onDragFinished(moved)
                        return true
                    }
                }
            }
        }
        return true
    }

    fun resetGesture() {
        gestureHandler.removeCallbacks(rightClickCommitRunnable)
        stopVsyncLoop()
        motionProcessor.reset()
        physicalMouseReader.reset()
        physicalMouseButtonsDownMask = 0
        tapDisambiguator.reset()
        isFingerDown = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        hasMoved = false
        exceededTapSlop = false
        startedDrag = false
    }

    fun resetMotionProcessors() {
        stopVsyncLoop()
        motionProcessor.reset()
        physicalMouseReader.reset()
        physicalMouseButtonsDownMask = 0
    }

    companion object {
        private const val PHYSICAL_MOUSE_RELEVANT_MASK =
            MotionEvent.BUTTON_PRIMARY or
                MotionEvent.BUTTON_SECONDARY or
                MotionEvent.BUTTON_TERTIARY
        private val PHYSICAL_MOUSE_BUTTON_MASKS = intArrayOf(
            MotionEvent.BUTTON_PRIMARY,
            MotionEvent.BUTTON_SECONDARY,
            MotionEvent.BUTTON_TERTIARY
        )
    }
}

/**
 * Pinned, non-draggable floating Mode Cycle Button visible across all overlay layouts and modes.
 * Tapping cycles sequentially through:
 *  - M-A: Native Mouse Mode
 *  - M-B: Universal Touch-Drag Mode
 *  - M-C: Normal Virtual Mouse Mode
 */
@SuppressLint("ViewConstructor")
class PlayCursorModeToggleView(
    context: Context,
    private val targetSizePx: Int,
    private val onTap: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xEB161616.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        color = 0xCCFFFFFF.toInt()
    }
    private val pressedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x33FFFFFF.toInt()
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFD1D1D6.toInt()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 9.5f * density
        color = 0xFFFFFFFF.toInt()
    }

    private val rectF = RectF()
    private val touchArcRect = RectF()
    private val cursorIconPath = Path()
    private val cornerRadius = 14f * density
    private val touchSlopOutTolerancePx = 8f * density

    private var cursorEnabled = false
    private var inputMode = OverlayInputMode.MODE_A_NATIVE_MOUSE
    private var isPressedState = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastTapUptimeMs = 0L
    private val springPressAnimator = ViewSpringPressAnimator(this, pressedScale = 0.90f)

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        contentDescription = "Mode Cycle Button: ${inputMode.displayName}"
        setOnTouchListener { _, event -> handleToggleTouch(event) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(targetSizePx, targetSizePx)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w * 0.5f
        pivotY = h * 0.5f
        val inset = 2f * density
        rectF.set(inset, inset, w - inset, h - inset)
        rebuildCursorGlyph(w.toFloat(), h.toFloat())
    }

    override fun onDetachedFromWindow() {
        resetVisuals()
        springPressAnimator.detach()
        super.onDetachedFromWindow()
    }

    fun hasActiveTouch(): Boolean =
        activePointerId != MotionEvent.INVALID_POINTER_ID || isPressedState

    fun resetTouchState() {
        resetVisuals()
    }

    private fun rebuildCursorGlyph(w: Float, h: Float) {
        val cx = w * 0.5f
        val topY = h * 0.17f
        val sz = minOf(w, h) * 0.34f
        val leftX = cx - sz * 0.36f
        cursorIconPath.reset()
        cursorIconPath.moveTo(leftX, topY)
        cursorIconPath.lineTo(leftX, topY + sz * 0.92f)
        cursorIconPath.lineTo(leftX + sz * 0.30f, topY + sz * 0.68f)
        cursorIconPath.lineTo(leftX + sz * 0.50f, topY + sz * 1.00f)
        cursorIconPath.lineTo(leftX + sz * 0.66f, topY + sz * 0.90f)
        cursorIconPath.lineTo(leftX + sz * 0.46f, topY + sz * 0.60f)
        cursorIconPath.lineTo(leftX + sz * 0.80f, topY + sz * 0.60f)
        cursorIconPath.close()
    }

    fun updateState(enabled: Boolean, mode: OverlayInputMode) {
        if (cursorEnabled == enabled && inputMode == mode) return
        cursorEnabled = enabled
        inputMode = mode
        contentDescription = "Mode Cycle Button: ${mode.badgeLabel} (${mode.displayName})"

        when {
            !enabled -> {
                bgPaint.color = 0xD4161616.toInt()
                borderPaint.color = 0x668E8E93.toInt()
                iconStrokePaint.color = 0xFF8E8E93.toInt()
                iconFillPaint.color = 0xFF8E8E93.toInt()
                labelPaint.color = 0xFF8E8E93.toInt()
            }
            mode == OverlayInputMode.MODE_A_NATIVE_MOUSE -> {
                bgPaint.color = 0xF0222225.toInt()
                borderPaint.color = 0xE6FFFFFF.toInt()
                iconStrokePaint.color = 0xFFFFFFFF.toInt()
                iconFillPaint.color = 0xFFE5E5EA.toInt()
                labelPaint.color = 0xFFFFFFFF.toInt()
            }
            mode == OverlayInputMode.MODE_B_TOUCH_DRAG -> {
                bgPaint.color = 0xF015241F.toInt()
                borderPaint.color = 0xFF00E5A3.toInt()
                iconStrokePaint.color = 0xFF00E5A3.toInt()
                iconFillPaint.color = 0xFF66FFD1.toInt()
                labelPaint.color = 0xFF00E5A3.toInt()
            }
            else -> {
                bgPaint.color = 0xF21A2433.toInt()
                borderPaint.color = 0xFF4DA6FF.toInt()
                iconStrokePaint.color = 0xFFFFFFFF.toInt()
                iconFillPaint.color = 0xFF4DA6FF.toInt()
                labelPaint.color = 0xFF7EC2FF.toInt()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, bgPaint)
        if (isPressedState) {
            canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, pressedFillPaint)
        }
        canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, borderPaint)

        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.5f

        when (inputMode) {
            OverlayInputMode.MODE_A_NATIVE_MOUSE -> {
                // Mode A glyph: 360° crosshair reticle for Native Mouse look
                val cy = h * 0.36f
                val r = minOf(w, h) * 0.15f
                val tick = r * 0.6f
                canvas.drawCircle(cx, cy, r, iconStrokePaint)
                canvas.drawLine(cx - r - tick, cy, cx - r * 0.45f, cy, iconStrokePaint)
                canvas.drawLine(cx + r * 0.45f, cy, cx + r + tick, cy, iconStrokePaint)
                canvas.drawLine(cx, cy - r - tick, cx, cy - r * 0.45f, iconStrokePaint)
                canvas.drawLine(cx, cy + r * 0.45f, cx, cy + r + tick, iconStrokePaint)
            }
            OverlayInputMode.MODE_B_TOUCH_DRAG -> {
                // Mode B glyph: sweep-drag touch arc + touch anchor dot
                val cy = h * 0.36f
                val r = minOf(w, h) * 0.18f
                touchArcRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(touchArcRect, -200f, 230f, false, iconStrokePaint)
                canvas.drawCircle(cx + r * 0.78f, cy + r * 0.25f, 2.3f * density, iconFillPaint)
                canvas.drawCircle(cx, cy, 2.1f * density, iconStrokePaint)
            }
            OverlayInputMode.MODE_C_VIRTUAL_MOUSE -> {
                // Mode C glyph: crisp visible pointer arrow
                canvas.drawPath(cursorIconPath, iconFillPaint)
                canvas.drawPath(cursorIconPath, iconStrokePaint)
            }
        }

        canvas.drawText(inputMode.badgeLabel, cx, h * 0.83f, labelPaint)
    }

    var onPhysicalMouseGenericMotion: ((MotionEvent) -> Boolean)? = null
    @Volatile
    var consumeAllRawMouseEvents: Boolean = false

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        if (consumeAllRawMouseEvents && isMouseSourceMotionEvent(event) && !isInjectedMouseMotionEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPhysicalMouseMotionEvent(event)) {
            val handled = onPhysicalMouseGenericMotion?.invoke(event) == true
            return consumeAllRawMouseEvents || handled
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun isInsideTouchTolerance(x: Float, y: Float): Boolean {
        return x >= -touchSlopOutTolerancePx &&
            x <= width + touchSlopOutTolerancePx &&
            y >= -touchSlopOutTolerancePx &&
            y <= height + touchSlopOutTolerancePx
    }

    private fun resetVisuals() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        springPressAnimator.setPressed(false)
        if (isPressedState) {
            isPressedState = false
            invalidate()
        }
    }

    private fun handleToggleTouch(event: MotionEvent): Boolean {
        if (isInjectedMouseMotionEvent(event) || isInjectedCameraTouchEvent(event)) return false
        if (consumeAllRawMouseEvents && isPhysicalMouseMotionEvent(event)) {
            onPhysicalMouseGenericMotion?.invoke(event)
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                springPressAnimator.setPressed(true)
                if (!isPressedState) {
                    isPressedState = true
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val inside = isInsideTouchTolerance(event.getX(idx), event.getY(idx))
                if (isPressedState != inside) {
                    isPressedState = inside
                    springPressAnimator.setPressed(inside)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedIdx = event.actionIndex
                if (event.getPointerId(liftedIdx) == activePointerId) {
                    val triggerTap = isPressedState && isInsideTouchTolerance(event.getX(liftedIdx), event.getY(liftedIdx))
                    resetVisuals()
                    if (triggerTap) {
                        dispatchModeTap()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                    resetVisuals()
                    return true
                }
                val idx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                val triggerTap = isPressedState && isInsideTouchTolerance(event.getX(idx), event.getY(idx))
                resetVisuals()
                if (triggerTap) {
                    dispatchModeTap()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                resetVisuals()
                return true
            }
        }
        return false
    }

    private fun dispatchModeTap() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTapUptimeMs >= 160L) {
            lastTapUptimeMs = now
            performClick()
            onTap()
        }
    }
}

private fun isMouseSourceMotionEvent(event: MotionEvent): Boolean {
    return PhysicalMouseDeltaReader.isMouseSourceEvent(event)
}

private fun isInjectedMouseMotionEvent(event: MotionEvent): Boolean {
    return PhysicalMouseDeltaReader.isInjectedMouseEvent(event)
}

private fun isPhysicalMouseMotionEvent(event: MotionEvent): Boolean {
    return PhysicalMouseDeltaReader.isPhysicalMouseEvent(event)
}

private fun isInjectedCameraTouchEvent(event: MotionEvent): Boolean {
    val count = event.pointerCount
    for (i in 0 until count) {
        if (event.getPointerId(i) == KeyEventMetadata.CAMERA_TOUCH_POINTER_ID) return true
    }
    return false
}



