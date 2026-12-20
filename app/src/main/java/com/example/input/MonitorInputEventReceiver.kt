package com.example.input

import android.os.Looper
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent

/**
 * Pure, JVM-unit-testable tracker that converts `SOURCE_MOUSE` [MotionEvent] streams from
 * `InputMonitor` into relative `(dx, dy)` deltas and LMB/RMB button edge callbacks.
 *
 * - Prefers `AXIS_RELATIVE_X` / `AXIS_RELATIVE_Y` when non-zero.
 * - Falls back to `(x - lastX, y - lastY)` while accumulating sub-pixel fractions so slow moves
 *   never truncate permanently to zero.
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
            onRawSample("V2_RAW_MOUSE: mon a=$actionMasked x=$x y=$y rx=$relX ry=$relY btn=$buttonState")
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
    }
}

/**
 * Isolated [InputEventReceiver] subclass loaded strictly inside the privileged Shizuku UID 2000
 * process when `/dev/input/event*` is blocked by SELinux and `IInputManager.monitorGestureInput`
 * is active. Always calls `finishInputEvent(event, false)` in `finally` so system input dispatch
 * is never stalled or consumed.
 */
class MonitorInputEventReceiver(
    inputChannel: InputChannel,
    looper: Looper,
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onButton: (button: Int, isDown: Boolean) -> Unit,
    private val onStatus: (message: String) -> Unit
) : InputEventReceiver(inputChannel, looper) {

    private val tracker = MonitorMotionTracker()

    override fun onInputEvent(event: InputEvent) {
        try {
            if (event is MotionEvent && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                tracker.feed(
                    actionMasked = event.actionMasked,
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
