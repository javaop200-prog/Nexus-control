package com.example.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Shared, JVM-testable helper for reliable hardware mouse button tracking and Right-Click
 * (`KEYCODE_BACK`) interception across `onCapturedPointerEvent`, `onGenericMotionEvent`,
 * `dispatchTouchEvent`, and `dispatchKeyEvent`.
 */
object MouseButtonProtocol {
    const val MIN_MAPPED_MOUSE_HOLD_MS = 40L

    const val TRACKED_BUTTON_MASK =
        MotionEvent.BUTTON_PRIMARY or
            MotionEvent.BUTTON_SECONDARY or
            MotionEvent.BUTTON_TERTIARY

    val TRACKED_BUTTONS = intArrayOf(
        MotionEvent.BUTTON_PRIMARY,
        MotionEvent.BUTTON_SECONDARY,
        MotionEvent.BUTTON_TERTIARY
    )

    /**
     * Returns `true` when [keyCode] is `KEYCODE_BACK` originating from a mouse device
     * (`SOURCE_MOUSE` or `SOURCE_MOUSE_RELATIVE`) so Android does not turn hardware Right Click
     * into a system Back / game Pause action.
     */
    fun isMouseBackKey(keyCode: Int, source: Int): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) return false
        return (source and InputDevice.SOURCE_MOUSE) != 0 ||
            (source and InputDevice.SOURCE_MOUSE_RELATIVE) != 0
    }

    fun isMouseBackKeyEvent(event: KeyEvent): Boolean {
        return isMouseBackKey(event.keyCode, event.source)
    }

    /**
     * Returns the remaining delay (ms) required to satisfy [minHoldMs] before emitting a release
     * for a press started at [downUptimeMs]. Returns `0L` if the hold duration is already met.
     */
    fun computeRemainingHoldDelayMs(
        downUptimeMs: Long,
        nowUptimeMs: Long,
        minHoldMs: Long = MIN_MAPPED_MOUSE_HOLD_MS
    ): Long {
        if (downUptimeMs <= 0L || minHoldMs <= 0L) return 0L
        val elapsed = nowUptimeMs - downUptimeMs
        return if (elapsed in 0L until minHoldMs) {
            minHoldMs - elapsed
        } else {
            0L
        }
    }
}

/**
 * Tracks previous vs. current `MotionEvent.buttonState` bitmasks so LMB/RMB press and release
 * transitions are always caught even when delivered during `ACTION_MOVE` or `ACTION_HOVER_MOVE`
 * without dedicated `ACTION_BUTTON_PRESS` / `ACTION_BUTTON_RELEASE` events.
 */
class MouseButtonStateTracker(
    private val trackedMask: Int = MouseButtonProtocol.TRACKED_BUTTON_MASK
) {
    private var previousMask: Int = 0

    fun currentMask(): Int = previousMask

    fun isPressed(buttonMask: Int): Boolean = (previousMask and buttonMask) != 0

    /**
     * Diffs [newButtonState] against the previous tracked state and invokes [onChange] for every
     * button whose pressed bit flipped.
     */
    fun update(
        newButtonState: Int,
        onChange: (buttonMask: Int, pressed: Boolean) -> Unit
    ): Boolean {
        val target = newButtonState and trackedMask
        val changed = target xor previousMask
        if (changed == 0) return false
        previousMask = target
        for (btn in MouseButtonProtocol.TRACKED_BUTTONS) {
            if ((changed and btn) != 0) {
                onChange(btn, (target and btn) != 0)
            }
        }
        return true
    }

    /**
     * Updates a single button bit directly (e.g., from an intercepted mouse `KEYCODE_BACK` event).
     */
    fun setButton(
        buttonMask: Int,
        pressed: Boolean,
        onChange: (buttonMask: Int, pressed: Boolean) -> Unit
    ): Boolean {
        val bit = buttonMask and trackedMask
        if (bit == 0) return false
        val next = if (pressed) previousMask or bit else previousMask and bit.inv()
        if (next == previousMask) return false
        previousMask = next
        onChange(bit, pressed)
        return true
    }

    fun releaseAll(onChange: (buttonMask: Int, pressed: Boolean) -> Unit) {
        update(0, onChange)
    }

    fun reset() {
        previousMask = 0
    }
}
