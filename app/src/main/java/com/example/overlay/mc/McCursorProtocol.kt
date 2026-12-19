package com.example.overlay.mc

import android.view.InputDevice
import android.view.MotionEvent
import com.example.input.KeyEventMetadata

/**
 * Pure, JVM-testable protocol definition and state machine for the rebuilt Mode C (MC)
 * authentic virtual mouse cursor.
 *
 * Guarantees:
 * - Single dedicated, consistent [MC_POINTER_ID] (`3`) across EVERY emitted event
 *   (`HOVER_ENTER`, `HOVER_MOVE`, `DOWN`, `BUTTON_PRESS`, `MOVE`, `BUTTON_RELEASE`,
 *   `UP`, `HOVER_EXIT`, `SCROLL`) — completely isolated from MA (`0`, `1`) and virtual touch (`8`, `9`).
 * - Strictly `InputDevice.SOURCE_MOUSE` and `MotionEvent.TOOL_TYPE_MOUSE` (zero `SOURCE_TOUCHSCREEN`).
 * - Monotonic `eventTime` values and preserved `downTime` from `ACTION_DOWN` through `ACTION_UP`.
 * - Proper `ACTION_DOWN` -> `ACTION_BUTTON_PRESS` (`BUTTON_PRIMARY` / `BUTTON_SECONDARY` /
 *   `BUTTON_TERTIARY`) -> `ACTION_MOVE` (while dragging) -> `ACTION_BUTTON_RELEASE` ->
 *   `ACTION_UP` -> `ACTION_HOVER_MOVE` lifecycle so Android games detect an authentic mouse.
 */
object McCursorProtocol {
    const val MC_POINTER_ID = KeyEventMetadata.MC_MOUSE_POINTER_ID
    const val MC_DEVICE_ID = 0
    const val MC_SOURCE = InputDevice.SOURCE_MOUSE
    const val MC_TOOL_TYPE = MotionEvent.TOOL_TYPE_MOUSE

    const val CLICK_HOLD_MS = 45L
    const val LONG_PRESS_DRAG_MS = 320L
    const val TWO_FINGER_TAP_WINDOW_MS = 90L
    const val QUICK_TAP_MAX_MS = 420L

    val SUPPORTED_BUTTON_MASKS = intArrayOf(
        MotionEvent.BUTTON_PRIMARY,
        MotionEvent.BUTTON_SECONDARY,
        MotionEvent.BUTTON_TERTIARY
    )
}

data class McMouseEventSpec(
    val pointerId: Int,
    val action: Int,
    val buttonState: Int,
    val actionButton: Int,
    val x: Float,
    val y: Float,
    val downTime: Long,
    val eventTime: Long,
    val pressure: Float,
    val relX: Float = 0f,
    val relY: Float = 0f,
    val vScroll: Float = 0f,
    val source: Int = McCursorProtocol.MC_SOURCE,
    val toolType: Int = McCursorProtocol.MC_TOOL_TYPE
)

/**
 * Thread-confined state machine planning authentic `SOURCE_MOUSE` event sequences on a single
 * consistent [McCursorProtocol.MC_POINTER_ID]. Zero Android runtime dependency beyond constants.
 */
class McMouseStateMachine(
    initialX: Float = 640f,
    initialY: Float = 360f
) {
    var cursorX: Float = initialX
        private set
    var cursorY: Float = initialY
        private set
    var activeButtons: Int = 0
        private set
    var activeDownTime: Long = 0L
        private set
    var lastEventTime: Long = 0L
        private set
    var hoverEntered: Boolean = false
        private set

    fun planMove(x: Float, y: Float, dx: Float, dy: Float, nowMs: Long): List<McMouseEventSpec> {
        val safeX = if (x.isFinite()) x.coerceAtLeast(0f) else cursorX
        val safeY = if (y.isFinite()) y.coerceAtLeast(0f) else cursorY
        val safeDx = if (dx.isFinite()) dx else 0f
        val safeDy = if (dy.isFinite()) dy else 0f
        cursorX = safeX
        cursorY = safeY

        val out = ArrayList<McMouseEventSpec>(2)
        if (activeButtons != 0) {
            val dt = if (activeDownTime > 0L) activeDownTime else nextTime(nowMs).also { activeDownTime = it }
            val evTime = nextTime(maxOf(nowMs, dt + 1L))
            out.add(
                McMouseEventSpec(
                    pointerId = McCursorProtocol.MC_POINTER_ID,
                    action = MotionEvent.ACTION_MOVE,
                    buttonState = activeButtons,
                    actionButton = 0,
                    x = cursorX,
                    y = cursorY,
                    downTime = dt,
                    eventTime = evTime,
                    pressure = 1f,
                    relX = safeDx,
                    relY = safeDy
                )
            )
            return out
        }

        if (!hoverEntered) {
            val enterTime = nextTime(nowMs)
            out.add(
                McMouseEventSpec(
                    pointerId = McCursorProtocol.MC_POINTER_ID,
                    action = MotionEvent.ACTION_HOVER_ENTER,
                    buttonState = 0,
                    actionButton = 0,
                    x = cursorX,
                    y = cursorY,
                    downTime = enterTime,
                    eventTime = enterTime,
                    pressure = 0f
                )
            )
            hoverEntered = true
        }
        val moveTime = nextTime(nowMs)
        out.add(
            McMouseEventSpec(
                pointerId = McCursorProtocol.MC_POINTER_ID,
                action = MotionEvent.ACTION_HOVER_MOVE,
                buttonState = 0,
                actionButton = 0,
                x = cursorX,
                y = cursorY,
                downTime = moveTime,
                eventTime = moveTime,
                pressure = 0f,
                relX = safeDx,
                relY = safeDy
            )
        )
        return out
    }

    fun planButton(button: Int, pressed: Boolean, x: Float, y: Float, nowMs: Long): List<McMouseEventSpec> {
        if (button == 0) return emptyList()
        val safeX = if (x.isFinite()) x.coerceAtLeast(0f) else cursorX
        val safeY = if (y.isFinite()) y.coerceAtLeast(0f) else cursorY
        cursorX = safeX
        cursorY = safeY

        val out = ArrayList<McMouseEventSpec>(4)
        if (pressed) {
            val prev = activeButtons
            if ((prev and button) != 0 && activeDownTime > 0L) {
                return emptyList()
            }
            val next = prev or button
            if (prev == 0) {
                // Anchor pointer position via HOVER_ENTER/HOVER_MOVE before ACTION_DOWN.
                if (!hoverEntered) {
                    val enterTime = nextTime(nowMs)
                    out.add(
                        McMouseEventSpec(
                            pointerId = McCursorProtocol.MC_POINTER_ID,
                            action = MotionEvent.ACTION_HOVER_ENTER,
                            buttonState = 0,
                            actionButton = 0,
                            x = cursorX,
                            y = cursorY,
                            downTime = enterTime,
                            eventTime = enterTime,
                            pressure = 0f
                        )
                    )
                    hoverEntered = true
                }
                val hoverTime = nextTime(nowMs)
                out.add(
                    McMouseEventSpec(
                        pointerId = McCursorProtocol.MC_POINTER_ID,
                        action = MotionEvent.ACTION_HOVER_MOVE,
                        buttonState = 0,
                        actionButton = 0,
                        x = cursorX,
                        y = cursorY,
                        downTime = hoverTime,
                        eventTime = hoverTime,
                        pressure = 0f
                    )
                )
                val downTime = nextTime(hoverTime + 1L)
                val pressTime = nextTime(downTime + 1L)
                activeDownTime = downTime
                activeButtons = next
                out.add(
                    McMouseEventSpec(
                        pointerId = McCursorProtocol.MC_POINTER_ID,
                        action = MotionEvent.ACTION_DOWN,
                        buttonState = next,
                        actionButton = 0,
                        x = cursorX,
                        y = cursorY,
                        downTime = downTime,
                        eventTime = downTime,
                        pressure = 1f
                    )
                )
                out.add(
                    McMouseEventSpec(
                        pointerId = McCursorProtocol.MC_POINTER_ID,
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = next,
                        actionButton = button,
                        x = cursorX,
                        y = cursorY,
                        downTime = downTime,
                        eventTime = pressTime,
                        pressure = 1f
                    )
                )
            } else {
                val dt = if (activeDownTime > 0L) activeDownTime else nextTime(nowMs).also { activeDownTime = it }
                val pressTime = nextTime(maxOf(nowMs, dt + 1L))
                activeButtons = next
                out.add(
                    McMouseEventSpec(
                        pointerId = McCursorProtocol.MC_POINTER_ID,
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = next,
                        actionButton = button,
                        x = cursorX,
                        y = cursorY,
                        downTime = dt,
                        eventTime = pressTime,
                        pressure = 1f
                    )
                )
            }
            return out
        }

        // Button release
        val prev = activeButtons
        if ((prev and button) == 0) {
            if (prev == 0) activeDownTime = 0L
            return emptyList()
        }
        val next = prev and button.inv()
        val dt = if (activeDownTime > 0L) activeDownTime else nowMs
        val relTime = nextTime(maxOf(nowMs, dt + 1L))
        activeButtons = next
        out.add(
            McMouseEventSpec(
                pointerId = McCursorProtocol.MC_POINTER_ID,
                action = MotionEvent.ACTION_BUTTON_RELEASE,
                buttonState = next,
                actionButton = button,
                x = cursorX,
                y = cursorY,
                downTime = dt,
                eventTime = relTime,
                pressure = if (next != 0) 1f else 0f
            )
        )
        if (next == 0) {
            val upTime = nextTime(relTime + 1L)
            val hoverTime = nextTime(upTime + 1L)
            out.add(
                McMouseEventSpec(
                    pointerId = McCursorProtocol.MC_POINTER_ID,
                    action = MotionEvent.ACTION_UP,
                    buttonState = 0,
                    actionButton = 0,
                    x = cursorX,
                    y = cursorY,
                    downTime = dt,
                    eventTime = upTime,
                    pressure = 0f
                )
            )
            out.add(
                McMouseEventSpec(
                    pointerId = McCursorProtocol.MC_POINTER_ID,
                    action = MotionEvent.ACTION_HOVER_MOVE,
                    buttonState = 0,
                    actionButton = 0,
                    x = cursorX,
                    y = cursorY,
                    downTime = hoverTime,
                    eventTime = hoverTime,
                    pressure = 0f
                )
            )
            activeDownTime = 0L
            hoverEntered = true
        }
        return out
    }

    fun planScroll(x: Float, y: Float, vScroll: Float, nowMs: Long): McMouseEventSpec? {
        if (!vScroll.isFinite() || vScroll == 0f) return null
        val safeX = if (x.isFinite()) x.coerceAtLeast(0f) else cursorX
        val safeY = if (y.isFinite()) y.coerceAtLeast(0f) else cursorY
        cursorX = safeX
        cursorY = safeY
        val evTime = nextTime(nowMs)
        val dt = if (activeButtons != 0 && activeDownTime > 0L) activeDownTime else evTime
        return McMouseEventSpec(
            pointerId = McCursorProtocol.MC_POINTER_ID,
            action = MotionEvent.ACTION_SCROLL,
            buttonState = activeButtons,
            actionButton = 0,
            x = cursorX,
            y = cursorY,
            downTime = dt,
            eventTime = evTime,
            pressure = if (activeButtons != 0) 1f else 0f,
            vScroll = vScroll
        )
    }

    fun planReset(nowMs: Long): List<McMouseEventSpec> {
        val out = ArrayList<McMouseEventSpec>(6)
        var t = nowMs
        if (activeButtons != 0) {
            val held = activeButtons
            for (btn in McCursorProtocol.SUPPORTED_BUTTON_MASKS) {
                if ((held and btn) != 0) {
                    val events = planButton(btn, pressed = false, x = cursorX, y = cursorY, nowMs = t)
                    out.addAll(events)
                    events.lastOrNull()?.let { t = it.eventTime + 1L }
                }
            }
        }
        if (hoverEntered) {
            val exitTime = nextTime(t)
            out.add(
                McMouseEventSpec(
                    pointerId = McCursorProtocol.MC_POINTER_ID,
                    action = MotionEvent.ACTION_HOVER_EXIT,
                    buttonState = 0,
                    actionButton = 0,
                    x = cursorX,
                    y = cursorY,
                    downTime = exitTime,
                    eventTime = exitTime,
                    pressure = 0f
                )
            )
            hoverEntered = false
        }
        activeButtons = 0
        activeDownTime = 0L
        return out
    }

    fun rollbackLastFailedDown() {
        activeButtons = 0
        activeDownTime = 0L
    }

    private fun nextTime(floorTime: Long): Long {
        val next = maxOf(floorTime, lastEventTime + 1L)
        lastEventTime = next
        return next
    }
}

/**
 * Pure, JVM-testable touchscreen gesture classifier for the MC virtual mouse trackpad surface:
 * - Quick 1-finger tap -> [UpOutcome.LEFT_CLICK_TAP] (`BUTTON_PRIMARY`).
 * - 2-finger tap (2nd finger down within [McCursorProtocol.TWO_FINGER_TAP_WINDOW_MS]) ->
 *   [UpOutcome.RIGHT_CLICK_TAP] (`BUTTON_SECONDARY`).
 * - 1-finger drag (> tap slop) -> hover move (or drag `ACTION_MOVE` if a button is already held).
 * - 1-finger hold (> [McCursorProtocol.LONG_PRESS_DRAG_MS] without moving) -> Left-Click drag
 *   hold (`BUTTON_PRIMARY` down -> `ACTION_MOVE` -> release on lift).
 */
class McGestureClassifier {
    enum class UpOutcome {
        NONE,
        LEFT_CLICK_TAP,
        RIGHT_CLICK_TAP,
        RELEASE_LEFT_DRAG
    }

    var isHoverDragging: Boolean = false
        private set
    var isLeftDragHolding: Boolean = false
        private set
    var isTwoFingerGesture: Boolean = false
        private set
    var twoFingerWindowOpen: Boolean = false
        private set
    var exceededTapSlop: Boolean = false
        private set

    fun onFirstFingerDown() {
        reset()
        twoFingerWindowOpen = true
    }

    /**
     * Returns `true` when the 2nd finger converts this gesture into a 2-finger Right-Click tap.
     */
    fun onPointerDown(pointerCount: Int): Boolean {
        if (pointerCount >= 2 &&
            twoFingerWindowOpen &&
            !isTwoFingerGesture &&
            !exceededTapSlop &&
            !isLeftDragHolding
        ) {
            twoFingerWindowOpen = false
            isTwoFingerGesture = true
            return true
        }
        return false
    }

    /**
     * Returns `true` when the first movement past tap slop starts a hover/drag gesture.
     */
    fun onExceededTapSlop(): Boolean {
        if (exceededTapSlop) return false
        exceededTapSlop = true
        twoFingerWindowOpen = false
        if (!isTwoFingerGesture && !isLeftDragHolding) {
            isHoverDragging = true
            return true
        }
        return false
    }

    /**
     * Called when the long-press timer fires without movement or a 2nd finger.
     * Returns `true` when an authentic Left-Click (`BUTTON_PRIMARY`) drag hold should begin.
     */
    fun onLongPressTimeout(): Boolean {
        if (isTwoFingerGesture || exceededTapSlop || isLeftDragHolding) {
            twoFingerWindowOpen = false
            return false
        }
        twoFingerWindowOpen = false
        isLeftDragHolding = true
        return true
    }

    fun onTwoFingerWindowExpired() {
        twoFingerWindowOpen = false
    }

    fun shouldIgnorePointerUp(): Boolean = isTwoFingerGesture

    fun onFinalUpOrCancel(isCleanUp: Boolean, elapsedMs: Long): UpOutcome {
        val outcome = when {
            isLeftDragHolding -> UpOutcome.RELEASE_LEFT_DRAG
            isTwoFingerGesture -> {
                if (isCleanUp && elapsedMs <= McCursorProtocol.QUICK_TAP_MAX_MS) {
                    UpOutcome.RIGHT_CLICK_TAP
                } else {
                    UpOutcome.NONE
                }
            }
            isCleanUp && !exceededTapSlop && elapsedMs <= McCursorProtocol.QUICK_TAP_MAX_MS -> {
                UpOutcome.LEFT_CLICK_TAP
            }
            else -> UpOutcome.NONE
        }
        reset()
        return outcome
    }

    fun reset() {
        isHoverDragging = false
        isLeftDragHolding = false
        isTwoFingerGesture = false
        twoFingerWindowOpen = false
        exceededTapSlop = false
    }
}
