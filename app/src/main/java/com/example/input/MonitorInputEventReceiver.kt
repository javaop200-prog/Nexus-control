package com.example.input

import android.os.Looper
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent

/**
 * Pure, JVM-unit-testable tracker that converts genuine physical `SOURCE_MOUSE` [MotionEvent]
 * streams from `InputMonitor` into relative `(dx, dy)` deltas and LMB/RMB button edge callbacks.
 *
 * - Prefers `AXIS_RELATIVE_X` / `AXIS_RELATIVE_Y` when non-zero.
 * - Falls back to `(x - lastX, y - lastY)` with sub-pixel accumulation so slow moves never
 *   truncate permanently to zero.
 * - Tracks `buttonState` transitions for `BUTTON_PRIMARY (1)` and `BUTTON_SECONDARY (2)`.
 */
class MonitorMotionTracker {
    private var hasLastPos = false
    private var lastX = 0f
    private var lastY = 0f
    private var accumX = 0f
    private var accumY = 0f
    private var lastButtonState = 0
    private var rawLoggedCount = 0

    fun feed(
        actionMasked: Int,
        x: Float,
        y: Float,
        relX: Float,
        relY: Float,
        buttonState: Int,
        onRawSample: (String) -> Unit,
        onMove: (dx: Int, dy: Int) -> Unit,
        onButton: (button: Int, isDown: Boolean) -> Unit
    ) {
        if (rawLoggedCount < MAX_RAW_LOG_LINES) {
            rawLoggedCount++
            onRawSample("CORE_RAW: mon a=$actionMasked x=$x y=$y rx=$relX ry=$relY btn=$buttonState")
        }

        val deltaX: Float
        val deltaY: Float
        if (relX != 0f || relY != 0f) {
            deltaX = relX
            deltaY = relY
            lastX = x
            lastY = y
            hasLastPos = true
        } else if (hasLastPos) {
            deltaX = x - lastX
            deltaY = y - lastY
            lastX = x
            lastY = y
        } else {
            deltaX = 0f
            deltaY = 0f
            lastX = x
            lastY = y
            hasLastPos = true
        }

        if (deltaX.isFinite() && deltaY.isFinite() && (deltaX != 0f || deltaY != 0f)) {
            accumX += deltaX
            accumY += deltaY
            val intDx = accumX.toInt()
            val intDy = accumY.toInt()
            if (intDx != 0 || intDy != 0) {
                accumX -= intDx
                accumY -= intDy
                onMove(intDx, intDy)
            }
        }

        val prevPrimary = (lastButtonState and MotionEvent.BUTTON_PRIMARY) != 0
        val nextPrimary = (buttonState and MotionEvent.BUTTON_PRIMARY) != 0
        if (prevPrimary != nextPrimary) {
            onButton(MotionEvent.BUTTON_PRIMARY, nextPrimary)
        }

        val prevSecondary = (lastButtonState and MotionEvent.BUTTON_SECONDARY) != 0
        val nextSecondary = (buttonState and MotionEvent.BUTTON_SECONDARY) != 0
        if (prevSecondary != nextSecondary) {
            onButton(MotionEvent.BUTTON_SECONDARY, nextSecondary)
        }

        lastButtonState = buttonState
    }

    fun reset() {
        hasLastPos = false
        lastX = 0f
        lastY = 0f
        accumX = 0f
        accumY = 0f
        lastButtonState = 0
        rawLoggedCount = 0
    }

    companion object {
        private const val MAX_RAW_LOG_LINES = 3

        /**
         * Returns true if any pointer inside [event] carries an isolated Nexus pointer ID
         * (`20`, `21`, `11`, `12`, `13`) so `InputMonitor` never feeds our own injected events
         * back into the capture loop.
         */
        fun isInjectedNexusPointerId(pointerId: Int): Boolean {
            return pointerId == KeyEventMetadata.POINTER_ID_CAMERA ||
                pointerId == KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR ||
                pointerId == KeyEventMetadata.MAPPED_LMB_POINTER_ID ||
                pointerId == KeyEventMetadata.MAPPED_RMB_POINTER_ID ||
                pointerId == KeyEventMetadata.MAPPED_MMB_POINTER_ID
        }
    }
}

/**
 * Isolated [InputEventReceiver] subclass loaded strictly inside the privileged Shizuku UID 2000
 * process when Tier A (`/dev/input`) is blocked by SELinux and Tier B
 * (`IInputManager.monitorGestureInput`) is active.
 *
 * - Skips any event carrying Nexus injected pointer IDs (`20`, `21`, `11`, `12`, `13`) so
 *   self-injected hover/click events never create a feedback loop.
 * - Triggers [onPilferMouseGesture] on genuine physical mouse press/down so Android stops
 *   delivering raw mouse-as-touch fallthrough events to games underneath.
 * - Always calls `finishInputEvent(event, false)` in `finally`.
 */
class MonitorInputEventReceiver(
    inputChannel: InputChannel,
    looper: Looper,
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onButton: (button: Int, isDown: Boolean) -> Unit,
    private val onStatus: (message: String) -> Unit,
    private val onPilferMouseGesture: () -> Unit = {}
) : InputEventReceiver(inputChannel, looper) {

    private val tracker = MonitorMotionTracker()

    override fun onInputEvent(event: InputEvent) {
        try {
            if (event is MotionEvent && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                val count = event.pointerCount
                for (i in 0 until count) {
                    if (MonitorMotionTracker.isInjectedNexusPointerId(event.getPointerId(i))) {
                        return
                    }
                }
                val actionMasked = event.actionMasked
                if (actionMasked == MotionEvent.ACTION_DOWN ||
                    actionMasked == MotionEvent.ACTION_BUTTON_PRESS
                ) {
                    onPilferMouseGesture()
                }
                tracker.feed(
                    actionMasked = actionMasked,
                    x = event.x,
                    y = event.y,
                    relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X),
                    relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y),
                    buttonState = event.buttonState,
                    onRawSample = onStatus,
                    onMove = onMove,
                    onButton = onButton
                )
            }
        } catch (_: Throwable) {
            // Never allow malformed events to kill the Shizuku input monitor loop.
        } finally {
            finishInputEvent(event, false)
        }
    }
}
