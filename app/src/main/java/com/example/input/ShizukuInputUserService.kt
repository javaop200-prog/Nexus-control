package com.example.input

import android.annotation.SuppressLint
import android.content.Context
import android.os.IBinder
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.example.overlay.mc.McCursorProtocol
import com.example.overlay.mc.McMouseEventSpec
import com.example.overlay.mc.McMouseStateMachine
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService running under UID 2000 (shell / ADB) or UID 0 (root).
 *
 * Key Android 14–16 compatibility fixes:
 *  - Exempts hidden APIs inside the remote process via VMRuntime double-reflection so
 *    InputManagerGlobal, IInputManager, InputEvent.setDisplayId, and MotionEvent.setActionButton
 *    resolve reliably across Android 10–16 OEM builds.
 *  - Dynamically discovers InputManagerGlobal.injectInputEvent(InputEvent, int),
 *    InputManagerGlobal.mIm (IInputManager), ServiceManager("input") -> IInputManager, and
 *    legacy InputManager.getInstance()—always preferring 2-arg injectInputEvent(..., MODE_ASYNC)
 *    and passing INVALID_UID (-1) instead of 0 if a 3-arg target overload is ever required.
 *  - Populates displayId = Display.DEFAULT_DISPLAY, hardware Linux EVDEV scanCode,
 *    KeyEvent.FLAG_FROM_SYSTEM, and InputDevice.SOURCE_KEYBOARD so Minecraft: Bedrock Edition
 *    recognizes held keys (WASD, Shift, Space, 1–9, F1–F5) natively.
 *  - Implements Hardware Mouse injection (SOURCE_MOUSE) with automatic Screen-Touch fallback
 *    (SOURCE_TOUCHSCREEN) for PRI / SEC combat controls.
 *  - Returns genuine Boolean injection results and exact diagnostic errors (never false positives).
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class ShizukuInputUserService(
    @Suppress("UNUSED_PARAMETER") private val context: Context?
) : IShizukuInputService.Stub() {

    constructor() : this(null)

    private data class InjectorHandle(
        val target: Any,
        val method: Method,
        val argCount: Int,
        val channelName: String
    )

    private val injectorLock = Any()

    @Volatile
    private var injectorHandle: InjectorHandle? = null

    @Volatile
    private var lastErrorMessage: String? = null

    private val setDisplayIdMethod: Method?
    private val setActionButtonMethod: Method?

    private val uinputKeyboard = UinputKeyboardDriver()
    private val keyEventFactory = KeyEventMetadata.HardwareKeyEventFactory()
    private val mouseLock = Any()
    private val cameraTouchLock = Any()
    private var cameraPointerActive: Boolean = false
    private var activeButtonState: Int = 0
    private var streamDownTime: Long = 0L
    private var lastMouseEventTime: Long = 0L
    private var camX: Float = 640f
    private var camY: Float = 360f
    private var clickX: Float = 640f
    private var clickY: Float = 360f
    private var hasHoveredOnce: Boolean = false

    private fun nextMouseEventTime(floorTime: Long = 0L): Long {
        val now = SystemClock.uptimeMillis()
        val next = maxOf(now, floorTime, lastMouseEventTime + 1L)
        lastMouseEventTime = next
        return next
    }

    // Multi-touch-safe Virtual Touch-Drag Camera state (SOURCE_TOUCHSCREEN, dedicated pointerId = 9)
    @Volatile
    var isCameraTouchActive: Boolean = false
        private set
    private var cameraTouchDownTime: Long = 0L
    private var lastCameraTouchEventTime: Long = 0L
    private var cameraTouchX: Float = 900f
    private var cameraTouchY: Float = 360f

    // Isolated M-B PC-Mode Right-Click Camera Orbit Drag state (SOURCE_MOUSE + TOOL_TYPE_MOUSE, pointerId = 2)
    private val mbCameraMouseLock = Any()
    @Volatile
    var isMbMouseCameraDragActive: Boolean = false
        private set
    private var mbCameraMouseDownTime: Long = 0L
    private var lastMbCameraMouseEventTime: Long = 0L
    private var mbCameraMouseX: Float = 960f
    private var mbCameraMouseY: Float = 360f
    private val mbCameraPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = MB_CAMERA_MOUSE_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val mbCameraPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )

    // Isolated M-C Authentic Virtual Mouse state (SOURCE_MOUSE + TOOL_TYPE_MOUSE, pointerId = 3)
    private val mcMouseLock = Any()
    private val mcStateMachine = McMouseStateMachine()
    private val mcPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = McCursorProtocol.MC_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val mcPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )

    // Pre-allocated 1-pointer and 2-pointer structs eliminate per-click / per-move GC churn.
    // pointerId = 0 -> Camera swipe / hover pointer (Mode A & MC hover)
    // pointerId = 1 -> Left/Right/Middle mouse click pointer
    private val singlePointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = CAMERA_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val singlePointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )
    private val dualPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = CAMERA_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        },
        MotionEvent.PointerProperties().apply {
            id = CLICK_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val dualPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        },
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )
    private val virtualTouchDispatcher: VirtualTouchMotionDispatcher

    init {
        exemptHiddenApis()
        setDisplayIdMethod = runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.getOrNull()
        setActionButtonMethod = runCatching {
            MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.recoverCatching {
            MotionEvent::class.java.getDeclaredMethod("setActionButton", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.getOrNull()
        virtualTouchDispatcher = VirtualTouchMotionDispatcher(setDisplayIdMethod)
        ensureInjector()
    }

    override fun injectKeyEvent(keyCode: Int, action: Int, metaState: Int): Boolean {
        val isDown = action == KeyEvent.ACTION_DOWN

        // Primary path: Genuine virtual USB HID keyboard via Linux /dev/uinput
        // (only active while the floating overlay is running in Play Mode so Android's
        // on-screen soft keyboard is never blocked when the overlay is stopped or editing).
        if (uinputKeyboard.isEnabled()) {
            val uinputScanCode = KeyEventMetadata.resolveUinputScanCode(keyCode)
            if (uinputScanCode > 0 && uinputKeyboard.injectKey(uinputScanCode, isDown)) {
                lastErrorMessage = null
                return true
            }
        }

        // Seamless fallback: InputManager.injectInputEvent(..., INJECT_INPUT_EVENT_MODE_ASYNC)
        // with physical keyboard deviceId, SOURCE_KEYBOARD, EVDEV scanCode, and tracked metaState.
        val event = keyEventFactory.build(
            keyCode = keyCode,
            action = action,
            metaState = metaState,
            nowMs = SystemClock.uptimeMillis()
        )
        applyDefaultDisplayId(event)
        return injectEventWithRetry(event)
    }

    override fun setCameraPointerActive(active: Boolean, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        return synchronized(mouseLock) {
            val safeX = if (x.isFinite()) x else camX
            val safeY = if (y.isFinite()) y else camY
            if (active) {
                camX = safeX
                camY = safeY
                hasHoveredOnce = true
                if (cameraPointerActive) {
                    return@synchronized true
                }
                cameraPointerActive = true
                if (activeButtonState == 0) {
                    // Pointer 0 starts a fresh stream
                    streamDownTime = now
                    val ok = dispatchSinglePointerLocked(
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_DOWN,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = streamDownTime,
                        eventTime = now,
                        vScroll = 0f,
                        pressure = 1f
                    )
                    if (!ok) {
                        cameraPointerActive = false
                        streamDownTime = 0L
                    }
                    ok
                } else {
                    // Pointer 1 (LMB/RMB) is already held: join with ACTION_POINTER_DOWN (index 0, count = 2)
                    val dt = if (streamDownTime > 0L) streamDownTime else now.also { streamDownTime = it }
                    val pointerDownAction = MotionEvent.ACTION_POINTER_DOWN or
                        (CAMERA_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    val ok = dispatchDualPointerLocked(
                        action = pointerDownAction,
                        buttonState = activeButtonState,
                        actionButton = 0,
                        downTime = dt,
                        eventTime = now
                    )
                    if (!ok) {
                        cameraPointerActive = false
                    }
                    ok
                }
            } else {
                if (!cameraPointerActive) {
                    return@synchronized true
                }
                camX = safeX
                camY = safeY
                val dt = if (streamDownTime > 0L) streamDownTime else now
                if (activeButtonState != 0) {
                    // Pointer 1 (LMB/RMB) is still held: lift ONLY pointer 0 via ACTION_POINTER_UP (count = 2)
                    val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                        (CAMERA_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    val ok = dispatchDualPointerLocked(
                        action = pointerUpAction,
                        buttonState = activeButtonState,
                        actionButton = 0,
                        downTime = dt,
                        eventTime = now
                    )
                    cameraPointerActive = false
                    ok
                } else {
                    // Pointer 0 was the sole active pointer: end stream cleanly
                    val ok = dispatchSinglePointerLocked(
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_UP,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = dt,
                        eventTime = now,
                        vScroll = 0f,
                        pressure = 0f
                    )
                    cameraPointerActive = false
                    streamDownTime = 0L
                    ok
                }
            }
        }
    }

    override fun setMbMouseCameraDragActive(active: Boolean, anchorX: Float, anchorY: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        return synchronized(mbCameraMouseLock) {
            val safeAnchorX = if (anchorX.isFinite()) anchorX else mbCameraMouseX
            val safeAnchorY = if (anchorY.isFinite()) anchorY else mbCameraMouseY
            if (active) {
                if (isMbMouseCameraDragActive) {
                    return@synchronized true
                }
                val dt = maxOf(now, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = dt
                mbCameraMouseX = safeAnchorX
                mbCameraMouseY = safeAnchorY
                mbCameraMouseDownTime = dt
                isMbMouseCameraDragActive = true
                val downOk = dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_DOWN,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = mbCameraMouseDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                val pressOk = if (downOk) {
                    dispatchMbCameraMouseLocked(
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = MotionEvent.BUTTON_SECONDARY,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = mbCameraMouseDownTime,
                        eventTime = dt,
                        pressure = 1f
                    )
                } else {
                    false
                }
                if (!downOk || !pressOk) {
                    if (downOk) {
                        dispatchMbCameraMouseLocked(
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = mbCameraMouseX,
                            y = mbCameraMouseY,
                            downTime = mbCameraMouseDownTime,
                            eventTime = maxOf(dt + 1L, SystemClock.uptimeMillis()),
                            pressure = 0f
                        )
                    }
                    isMbMouseCameraDragActive = false
                    mbCameraMouseDownTime = 0L
                    false
                } else {
                    true
                }
            } else {
                if (!isMbMouseCameraDragActive) {
                    return@synchronized true
                }
                val dt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val upTime = maxOf(now, dt + 1L, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = upTime
                val relOk = dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_BUTTON_RELEASE,
                    buttonState = 0,
                    actionButton = MotionEvent.BUTTON_SECONDARY,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = dt,
                    eventTime = upTime,
                    pressure = 0f
                )
                val upOk = dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_UP,
                    buttonState = 0,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = dt,
                    eventTime = upTime,
                    pressure = 0f
                )
                isMbMouseCameraDragActive = false
                mbCameraMouseDownTime = 0L
                relOk || upOk
            }
        }
    }

    override fun injectMbMouseCameraDragDelta(
        dx: Float,
        dy: Float,
        anchorX: Float,
        anchorY: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Boolean {
        if (!dx.isFinite() || !dy.isFinite()) return false
        if (dx == 0f && dy == 0f) return true
        val now = SystemClock.uptimeMillis()
        return synchronized(mbCameraMouseLock) {
            val safeMinX = minOf(minX, maxX)
            val safeMaxX = maxOf(minX, maxX)
            val safeMinY = minOf(minY, maxY)
            val safeMaxY = maxOf(minY, maxY)
            val safeAnchorX = anchorX.coerceIn(safeMinX, safeMaxX)
            val safeAnchorY = anchorY.coerceIn(safeMinY, safeMaxY)

            if (!isMbMouseCameraDragActive) {
                val dt = maxOf(now, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = dt
                mbCameraMouseX = safeAnchorX
                mbCameraMouseY = safeAnchorY
                mbCameraMouseDownTime = dt
                isMbMouseCameraDragActive = true
                val downOk = dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_DOWN,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = mbCameraMouseDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                val pressOk = if (downOk) {
                    dispatchMbCameraMouseLocked(
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = MotionEvent.BUTTON_SECONDARY,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = mbCameraMouseDownTime,
                        eventTime = dt,
                        pressure = 1f
                    )
                } else {
                    false
                }
                if (!downOk || !pressOk) {
                    if (downOk) {
                        dispatchMbCameraMouseLocked(
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = mbCameraMouseX,
                            y = mbCameraMouseY,
                            downTime = mbCameraMouseDownTime,
                            eventTime = maxOf(dt + 1L, SystemClock.uptimeMillis()),
                            pressure = 0f
                        )
                    }
                    isMbMouseCameraDragActive = false
                    mbCameraMouseDownTime = 0L
                    return@synchronized false
                }
            }

            val candidateX = mbCameraMouseX + dx
            val candidateY = mbCameraMouseY + dy
            val atAnchor = kotlin.math.abs(mbCameraMouseX - safeAnchorX) < 0.5f &&
                kotlin.math.abs(mbCameraMouseY - safeAnchorY) < 0.5f
            val hitBoundary = !atAnchor && (
                candidateX < safeMinX || candidateX > safeMaxX ||
                    candidateY < safeMinY || candidateY > safeMaxY
                )

            if (hitBoundary) {
                val prevDt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val upTime = maxOf(now, prevDt + 1L, lastMbCameraMouseEventTime)
                dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_BUTTON_RELEASE,
                    buttonState = 0,
                    actionButton = MotionEvent.BUTTON_SECONDARY,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = prevDt,
                    eventTime = upTime,
                    pressure = 0f
                )
                dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_UP,
                    buttonState = 0,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = prevDt,
                    eventTime = upTime,
                    pressure = 0f
                )

                SystemClock.sleep(MB_EDGE_RECENTER_PAUSE_MS)

                val reDownTime = maxOf(SystemClock.uptimeMillis(), upTime + MB_EDGE_RECENTER_PAUSE_MS)
                mbCameraMouseDownTime = reDownTime
                mbCameraMouseX = safeAnchorX
                mbCameraMouseY = safeAnchorY
                val reDownOk = dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_DOWN,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = reDownTime,
                    eventTime = reDownTime,
                    pressure = 1f
                )
                val rePressOk = if (reDownOk) {
                    dispatchMbCameraMouseLocked(
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = MotionEvent.BUTTON_SECONDARY,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = reDownTime,
                        eventTime = reDownTime,
                        pressure = 1f
                    )
                } else {
                    false
                }
                if (!reDownOk || !rePressOk) {
                    if (reDownOk) {
                        dispatchMbCameraMouseLocked(
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = mbCameraMouseX,
                            y = mbCameraMouseY,
                            downTime = reDownTime,
                            eventTime = maxOf(reDownTime + 1L, SystemClock.uptimeMillis()),
                            pressure = 0f
                        )
                    }
                    lastMbCameraMouseEventTime = reDownTime
                    isMbMouseCameraDragActive = false
                    mbCameraMouseDownTime = 0L
                    return@synchronized false
                }

                val moveTime = maxOf(SystemClock.uptimeMillis(), reDownTime + 1L)
                lastMbCameraMouseEventTime = moveTime
                mbCameraMouseX = (safeAnchorX + dx).coerceIn(safeMinX, safeMaxX)
                mbCameraMouseY = (safeAnchorY + dy).coerceIn(safeMinY, safeMaxY)
                dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_MOVE,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = reDownTime,
                    eventTime = moveTime,
                    relX = dx,
                    relY = dy,
                    pressure = 1f
                )
            } else {
                mbCameraMouseX = candidateX.coerceIn(safeMinX, safeMaxX)
                mbCameraMouseY = candidateY.coerceIn(safeMinY, safeMaxY)
                val dt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val evTime = maxOf(now, dt + 1L, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = evTime
                dispatchMbCameraMouseLocked(
                    action = MotionEvent.ACTION_MOVE,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = dt,
                    eventTime = evTime,
                    relX = dx,
                    relY = dy,
                    pressure = 1f
                )
            }
        }
    }

    override fun setCameraTouchDragActive(active: Boolean, anchorX: Float, anchorY: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        return synchronized(cameraTouchLock) {
            val safeAnchorX = if (anchorX.isFinite()) anchorX else cameraTouchX
            val safeAnchorY = if (anchorY.isFinite()) anchorY else cameraTouchY
            if (active) {
                if (isCameraTouchActive) {
                    return@synchronized true
                }
                val dt = maxOf(now, lastCameraTouchEventTime)
                lastCameraTouchEventTime = dt
                cameraTouchX = safeAnchorX
                cameraTouchY = safeAnchorY
                cameraTouchDownTime = dt
                isCameraTouchActive = true
                val ok = dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_DOWN,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = cameraTouchDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                if (!ok) {
                    isCameraTouchActive = false
                    cameraTouchDownTime = 0L
                }
                ok
            } else {
                if (!isCameraTouchActive) {
                    return@synchronized true
                }
                val dt = if (cameraTouchDownTime > 0L) cameraTouchDownTime else now
                val evTime = maxOf(now, dt, lastCameraTouchEventTime)
                lastCameraTouchEventTime = evTime
                val ok = dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_UP,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = dt,
                    eventTime = evTime,
                    pressure = 0f
                )
                isCameraTouchActive = false
                cameraTouchDownTime = 0L
                ok
            }
        }
    }

    override fun injectCameraTouchDragDelta(
        dx: Float,
        dy: Float,
        anchorX: Float,
        anchorY: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Boolean {
        if (!dx.isFinite() || !dy.isFinite()) return false
        if (dx == 0f && dy == 0f) return true
        val now = SystemClock.uptimeMillis()
        return synchronized(cameraTouchLock) {
            val safeMinX = minOf(minX, maxX)
            val safeMaxX = maxOf(minX, maxX)
            val safeMinY = minOf(minY, maxY)
            val safeMaxY = maxOf(minY, maxY)
            val safeAnchorX = anchorX.coerceIn(safeMinX, safeMaxX)
            val safeAnchorY = anchorY.coerceIn(safeMinY, safeMaxY)

            if (!isCameraTouchActive) {
                val dt = maxOf(now, lastCameraTouchEventTime)
                lastCameraTouchEventTime = dt
                cameraTouchX = safeAnchorX
                cameraTouchY = safeAnchorY
                cameraTouchDownTime = dt
                isCameraTouchActive = true
                val downOk = dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_DOWN,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = cameraTouchDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                if (!downOk) {
                    isCameraTouchActive = false
                    cameraTouchDownTime = 0L
                    return@synchronized false
                }
            }

            val candidateX = cameraTouchX + dx
            val candidateY = cameraTouchY + dy
            val atAnchor = kotlin.math.abs(cameraTouchX - safeAnchorX) < 0.5f &&
                kotlin.math.abs(cameraTouchY - safeAnchorY) < 0.5f
            val hitBoundary = !atAnchor && (
                candidateX < safeMinX || candidateX > safeMaxX ||
                    candidateY < safeMinY || candidateY > safeMaxY
                )

            if (hitBoundary) {
                // Seamlessly lift (ACTION_UP), pause briefly (10ms), reset to anchor, and resume
                // with ACTION_DOWN -> ACTION_MOVE for smooth infinite 360-degree camera rotation.
                val prevDt = if (cameraTouchDownTime > 0L) cameraTouchDownTime else now
                val upTime = maxOf(now, prevDt, lastCameraTouchEventTime)
                dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_UP,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = prevDt,
                    eventTime = upTime,
                    pressure = 0f
                )

                SystemClock.sleep(EDGE_RECENTER_PAUSE_MS)

                val reDownTime = maxOf(SystemClock.uptimeMillis(), upTime + EDGE_RECENTER_PAUSE_MS)
                cameraTouchDownTime = reDownTime
                cameraTouchX = safeAnchorX
                cameraTouchY = safeAnchorY
                val reDownOk = dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_DOWN,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = reDownTime,
                    eventTime = reDownTime,
                    pressure = 1f
                )
                if (!reDownOk) {
                    lastCameraTouchEventTime = reDownTime
                    isCameraTouchActive = false
                    cameraTouchDownTime = 0L
                    return@synchronized false
                }

                val moveTime = maxOf(SystemClock.uptimeMillis(), reDownTime + 1L)
                lastCameraTouchEventTime = moveTime
                cameraTouchX = (safeAnchorX + dx).coerceIn(safeMinX, safeMaxX)
                cameraTouchY = (safeAnchorY + dy).coerceIn(safeMinY, safeMaxY)
                dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_MOVE,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = reDownTime,
                    eventTime = moveTime,
                    pressure = 1f
                )
            } else {
                cameraTouchX = candidateX.coerceIn(safeMinX, safeMaxX)
                cameraTouchY = candidateY.coerceIn(safeMinY, safeMaxY)
                val dt = if (cameraTouchDownTime > 0L) cameraTouchDownTime else now
                val evTime = maxOf(now, dt + 1L, lastCameraTouchEventTime)
                lastCameraTouchEventTime = evTime
                dispatchCameraTouchLocked(
                    action = MotionEvent.ACTION_MOVE,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = dt,
                    eventTime = evTime,
                    pressure = 1f
                )
            }
        }
    }

    override fun injectMouseButton(button: Int, action: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val mouseOk = synchronized(mouseLock) {
            val safeX = if (x.isFinite()) x else clickX
            val safeY = if (y.isFinite()) y else clickY
            if (action == MotionEvent.ACTION_DOWN) {
                val prevState = activeButtonState
                if ((prevState and button) != 0 && streamDownTime > 0L) {
                    return@synchronized true
                }
                val newState = prevState or button
                activeButtonState = newState
                if (prevState == 0) {
                    clickX = safeX
                    clickY = safeY
                    if (cameraPointerActive) {
                        // Pointer 0 (camera swipe) is active -> inject pointer 1 via ACTION_POINTER_DOWN
                        // with pointerCount = 2 so pointer 0 is NEVER cancelled or reset!
                        val dt = if (streamDownTime > 0L) streamDownTime else now.also { streamDownTime = it }
                        val pointerDownAction = MotionEvent.ACTION_POINTER_DOWN or
                            (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        val downOk = dispatchDualPointerLocked(
                            action = pointerDownAction,
                            buttonState = newState,
                            actionButton = 0,
                            downTime = dt,
                            eventTime = now
                        )
                        val pressOk = if (downOk) {
                            dispatchDualPointerLocked(
                                action = MotionEvent.ACTION_BUTTON_PRESS,
                                buttonState = newState,
                                actionButton = button,
                                downTime = dt,
                                eventTime = now
                            )
                        } else {
                            false
                        }
                        if (!downOk || !pressOk) {
                            if (downOk) {
                                val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                                    (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                                dispatchDualPointerLocked(
                                    action = pointerUpAction,
                                    buttonState = 0,
                                    actionButton = 0,
                                    downTime = dt,
                                    eventTime = now
                                )
                            }
                            activeButtonState = 0
                            false
                        } else {
                            true
                        }
                    } else {
                        // Unified Roblox/Blox Fruits-compatible pure SOURCE_MOUSE sequence on CLICK_POINTER_ID:
                        // 1. Fresh ACTION_HOVER_MOVE (locks internal pointer to exact raw cursor coords)
                        // 2. ACTION_DOWN (consistent streamDownTime, buttonState = newState)
                        // 3. ACTION_BUTTON_PRESS (actionButton = button, buttonState = newState)
                        val hoverTime = nextMouseEventTime(now)
                        dispatchSinglePointerLocked(
                            pointerId = CLICK_POINTER_ID,
                            action = MotionEvent.ACTION_HOVER_MOVE,
                            buttonState = 0,
                            actionButton = 0,
                            x = clickX,
                            y = clickY,
                            downTime = hoverTime,
                            eventTime = hoverTime,
                            vScroll = 0f,
                            pressure = 0f
                        )
                        camX = clickX
                        camY = clickY
                        hasHoveredOnce = true

                        val downTime = nextMouseEventTime(hoverTime + 1L)
                        streamDownTime = downTime
                        val downOk = dispatchSinglePointerLocked(
                            pointerId = CLICK_POINTER_ID,
                            action = MotionEvent.ACTION_DOWN,
                            buttonState = newState,
                            actionButton = 0,
                            x = clickX,
                            y = clickY,
                            downTime = streamDownTime,
                            eventTime = downTime,
                            vScroll = 0f,
                            pressure = 1f
                        )
                        val pressTime = nextMouseEventTime(downTime + 1L)
                        val pressOk = if (downOk) {
                            dispatchSinglePointerLocked(
                                pointerId = CLICK_POINTER_ID,
                                action = MotionEvent.ACTION_BUTTON_PRESS,
                                buttonState = newState,
                                actionButton = button,
                                x = clickX,
                                y = clickY,
                                downTime = streamDownTime,
                                eventTime = pressTime,
                                vScroll = 0f,
                                pressure = 1f
                            )
                        } else {
                            false
                        }
                        if (!downOk || !pressOk) {
                            if (downOk) {
                                val abortTime = nextMouseEventTime(pressTime + 1L)
                                dispatchSinglePointerLocked(
                                    pointerId = CLICK_POINTER_ID,
                                    action = MotionEvent.ACTION_UP,
                                    buttonState = 0,
                                    actionButton = 0,
                                    x = clickX,
                                    y = clickY,
                                    downTime = streamDownTime,
                                    eventTime = abortTime,
                                    vScroll = 0f,
                                    pressure = 0f
                                )
                            }
                            activeButtonState = 0
                            streamDownTime = 0L
                            false
                        } else {
                            true
                        }
                    }
                } else {
                    // Secondary chord press (e.g. clicking RMB while holding LMB)
                    val dt = if (streamDownTime > 0L) streamDownTime else now
                    if (cameraPointerActive) {
                        dispatchDualPointerLocked(
                            action = MotionEvent.ACTION_BUTTON_PRESS,
                            buttonState = newState,
                            actionButton = button,
                            downTime = dt,
                            eventTime = now
                        )
                    } else {
                        dispatchSinglePointerLocked(
                            pointerId = CLICK_POINTER_ID,
                            action = MotionEvent.ACTION_BUTTON_PRESS,
                            buttonState = newState,
                            actionButton = button,
                            x = clickX,
                            y = clickY,
                            downTime = dt,
                            eventTime = now,
                            vScroll = 0f,
                            pressure = 1f
                        )
                    }
                }
            } else {
                // Release: ACTION_BUTTON_RELEASE carries POST-release buttonState
                val buttonWasHeld = (activeButtonState and button) != 0
                val newState = activeButtonState and button.inv()
                activeButtonState = newState
                val dt = if (streamDownTime > 0L) streamDownTime else now
                if (!buttonWasHeld) {
                    if (newState == 0 && !cameraPointerActive) streamDownTime = 0L
                    return@synchronized true
                }
                if (cameraPointerActive) {
                    // Pointer 0 (camera swipe) is active -> lift ONLY pointer 1 via ACTION_POINTER_UP
                    // with pointerCount = 2 so the camera swipe keeps running smoothly!
                    val relOk = dispatchDualPointerLocked(
                        action = MotionEvent.ACTION_BUTTON_RELEASE,
                        buttonState = newState,
                        actionButton = button,
                        downTime = dt,
                        eventTime = now
                    )
                    if (newState == 0) {
                        val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                            (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        val upOk = dispatchDualPointerLocked(
                            action = pointerUpAction,
                            buttonState = 0,
                            actionButton = 0,
                            downTime = dt,
                            eventTime = now
                        )
                        relOk || upOk
                    } else {
                        relOk
                    }
                } else {
                    // 5. ACTION_BUTTON_RELEASE (post-release buttonState, actionButton = button)
                    // 6. ACTION_UP (buttonState = 0, same streamDownTime)
                    // 7. ACTION_HOVER_MOVE (returns cursor cleanly to hover state at exact click coords)
                    val relEvTime = nextMouseEventTime(dt + 1L)
                    val relOk = dispatchSinglePointerLocked(
                        pointerId = CLICK_POINTER_ID,
                        action = MotionEvent.ACTION_BUTTON_RELEASE,
                        buttonState = newState,
                        actionButton = button,
                        x = clickX,
                        y = clickY,
                        downTime = dt,
                        eventTime = relEvTime,
                        vScroll = 0f,
                        pressure = if (newState != 0) 1f else 0f
                    )
                    if (newState == 0) {
                        val upEvTime = nextMouseEventTime(relEvTime + 1L)
                        val upOk = dispatchSinglePointerLocked(
                            pointerId = CLICK_POINTER_ID,
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = clickX,
                            y = clickY,
                            downTime = dt,
                            eventTime = upEvTime,
                            vScroll = 0f,
                            pressure = 0f
                        )
                        val hoverEvTime = nextMouseEventTime(upEvTime + 1L)
                        dispatchSinglePointerLocked(
                            pointerId = CLICK_POINTER_ID,
                            action = MotionEvent.ACTION_HOVER_MOVE,
                            buttonState = 0,
                            actionButton = 0,
                            x = clickX,
                            y = clickY,
                            downTime = hoverEvTime,
                            eventTime = hoverEvTime,
                            vScroll = 0f,
                            pressure = 0f
                        )
                        camX = clickX
                        camY = clickY
                        streamDownTime = 0L
                        hasHoveredOnce = true
                        relOk || upOk
                    } else {
                        relOk
                    }
                }
            }
        }

        if (mouseOk) return true

        // NEVER fall back to SOURCE_TOUCHSCREEN / TOOL_TYPE_FINGER for mouse buttons:
        // injecting a finger event forces Minecraft PE back into Touch Controls mode and breaks camera lock.
        return false
    }

    override fun injectMouseMove(
        x: Float,
        y: Float,
        dx: Float,
        dy: Float,
        buttonState: Int,
        sendRelative: Boolean
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        return synchronized(mouseLock) {
            val safeX = if (x.isFinite()) x else camX
            val safeY = if (y.isFinite()) y else camY
            val hasButtonHeld = activeButtonState != 0
            val dt = if (streamDownTime > 0L) streamDownTime else now
            if (!hasHoveredOnce) {
                dispatchSinglePointerLocked(
                    pointerId = CAMERA_POINTER_ID,
                    action = MotionEvent.ACTION_HOVER_ENTER,
                    buttonState = 0,
                    actionButton = 0,
                    x = safeX,
                    y = safeY,
                    downTime = now,
                    eventTime = now,
                    vScroll = 0f,
                    pressure = 0f
                )
            }
            hasHoveredOnce = true

            val moveOk = when {
                cameraPointerActive && hasButtonHeld -> {
                    // Simultaneous camera pan (pointer 0) + LMB/RMB hold (pointer 1):
                    // update pointer 0 continuously while keeping pointer 1 alive & pressed.
                    camX = safeX
                    camY = safeY
                    dispatchDualPointerLocked(
                        action = MotionEvent.ACTION_MOVE,
                        buttonState = activeButtonState,
                        actionButton = 0,
                        downTime = dt,
                        eventTime = now,
                        camRelX = dx,
                        camRelY = dy
                    )
                }
                cameraPointerActive -> {
                    // Active camera pan on pointer 0 alone
                    camX = safeX
                    camY = safeY
                    dispatchSinglePointerLocked(
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_MOVE,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = dt,
                        eventTime = now,
                        vScroll = 0f,
                        relX = dx,
                        relY = dy,
                        pressure = 1f
                    )
                }
                hasButtonHeld -> {
                    // Mouse button held without camera pointer (e.g. Blox Fruits RMB camera drag or Visible Cursor LMB drag)
                    clickX = safeX.coerceAtLeast(0f)
                    clickY = safeY.coerceAtLeast(0f)
                    camX = clickX
                    camY = clickY
                    val moveEvTime = nextMouseEventTime(dt + 1L)
                    dispatchSinglePointerLocked(
                        pointerId = CLICK_POINTER_ID,
                        action = MotionEvent.ACTION_MOVE,
                        buttonState = activeButtonState,
                        actionButton = 0,
                        x = clickX,
                        y = clickY,
                        downTime = dt,
                        eventTime = moveEvTime,
                        vScroll = 0f,
                        relX = dx,
                        relY = dy,
                        pressure = 1f
                    )
                }
                else -> {
                    // Pure hover movement (Visible Cursor Mode or idle pointer)
                    camX = safeX
                    camY = safeY
                    clickX = safeX
                    clickY = safeY
                    dispatchSinglePointerLocked(
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_HOVER_MOVE,
                        buttonState = 0,
                        actionButton = 0,
                        x = safeX,
                        y = safeY,
                        downTime = now,
                        eventTime = now,
                        vScroll = 0f,
                        relX = dx,
                        relY = dy,
                        pressure = 0f
                    )
                }
            }

            // Always emit SOURCE_MOUSE_RELATIVE (pure TOOL_TYPE_MOUSE on pointerId = 0)
            // so 3D Pointer Capture camera look rotates smoothly with zero boundary clamping
            // even while pointer 1 holds LMB/RMB simultaneously.
            val relOk = if (sendRelative && (dx != 0f || dy != 0f)) {
                dispatchRelativeMouseMotionLocked(
                    buttonState = activeButtonState,
                    dx = dx,
                    dy = dy,
                    downTime = dt,
                    eventTime = now
                )
            } else {
                false
            }
            moveOk || relOk
        }
    }

    override fun injectMouseScroll(x: Float, y: Float, vScroll: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        return synchronized(mouseLock) {
            dispatchSinglePointerLocked(
                pointerId = CAMERA_POINTER_ID,
                action = MotionEvent.ACTION_SCROLL,
                buttonState = activeButtonState,
                actionButton = 0,
                x = x,
                y = y,
                downTime = now,
                eventTime = now,
                vScroll = vScroll,
                pressure = if (activeButtonState != 0) 1f else 0f
            )
        }
    }

    override fun injectTouchEvent(action: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        return when (action) {
            MotionEvent.ACTION_DOWN -> virtualTouchDispatcher.down(VIRTUAL_TOUCH_POINTER_ID, x, y, now) {
                injectEventWithRetry(it)
            }
            MotionEvent.ACTION_MOVE -> virtualTouchDispatcher.move(VIRTUAL_TOUCH_POINTER_ID, x, y, now) {
                injectEventWithRetry(it)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                virtualTouchDispatcher.up(VIRTUAL_TOUCH_POINTER_ID, x, y, now) {
                    injectEventWithRetry(it)
                }
            }
            else -> false
        }
    }

    override fun injectMbTouchDown(pointerId: Int, x: Float, y: Float): Boolean {
        val safeSlot = if (pointerId in KeyEventMetadata.MB_PRIMARY_POINTER_ID..KeyEventMetadata.MB_POOL_MAX_POINTER_ID) {
            pointerId
        } else {
            KeyEventMetadata.MB_PRIMARY_POINTER_ID
        }
        return virtualTouchDispatcher.down(safeSlot, x, y, SystemClock.uptimeMillis()) {
            injectEventWithRetry(it)
        }
    }

    override fun injectMbTouchMove(pointerId: Int, x: Float, y: Float): Boolean {
        val safeSlot = if (pointerId in KeyEventMetadata.MB_PRIMARY_POINTER_ID..KeyEventMetadata.MB_POOL_MAX_POINTER_ID) {
            pointerId
        } else {
            KeyEventMetadata.MB_PRIMARY_POINTER_ID
        }
        return virtualTouchDispatcher.move(safeSlot, x, y, SystemClock.uptimeMillis()) {
            injectEventWithRetry(it)
        }
    }

    override fun injectMbTouchUp(pointerId: Int, x: Float, y: Float): Boolean {
        val safeSlot = if (pointerId in KeyEventMetadata.MB_PRIMARY_POINTER_ID..KeyEventMetadata.MB_POOL_MAX_POINTER_ID) {
            pointerId
        } else {
            KeyEventMetadata.MB_PRIMARY_POINTER_ID
        }
        return virtualTouchDispatcher.up(safeSlot, x, y, SystemClock.uptimeMillis()) {
            injectEventWithRetry(it)
        }
    }

    override fun releaseMbPointers(): Boolean {
        return virtualTouchDispatcher.releaseMbPointers(SystemClock.uptimeMillis()) {
            injectEventWithRetry(it)
        }
    }

    override fun setVirtualKeyboardEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            keyEventFactory.clear()
        }
        return uinputKeyboard.setEnabled(enabled)
    }

    override fun releaseAllInputs() {
        runCatching { uinputKeyboard.releaseAllKeys() }
        keyEventFactory.clear()
        val now = SystemClock.uptimeMillis()
        synchronized(mouseLock) {
            val heldButtons = activeButtonState
            val dt = if (streamDownTime > 0L) streamDownTime else now
            if (heldButtons != 0) {
                for (btn in MOUSE_BUTTON_MASKS) {
                    if ((heldButtons and btn) != 0) {
                        val nextState = activeButtonState and btn.inv()
                        activeButtonState = nextState
                        runCatching {
                            if (cameraPointerActive) {
                                dispatchDualPointerLocked(
                                    action = MotionEvent.ACTION_BUTTON_RELEASE,
                                    buttonState = nextState,
                                    actionButton = btn,
                                    downTime = dt,
                                    eventTime = now
                                )
                            } else {
                                dispatchSinglePointerLocked(
                                    pointerId = CLICK_POINTER_ID,
                                    action = MotionEvent.ACTION_BUTTON_RELEASE,
                                    buttonState = nextState,
                                    actionButton = btn,
                                    x = clickX,
                                    y = clickY,
                                    downTime = dt,
                                    eventTime = now,
                                    vScroll = 0f,
                                    pressure = if (nextState != 0) 1f else 0f
                                )
                            }
                        }
                    }
                }
                runCatching {
                    if (cameraPointerActive) {
                        val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                            (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        dispatchDualPointerLocked(
                            action = pointerUpAction,
                            buttonState = 0,
                            actionButton = 0,
                            downTime = dt,
                            eventTime = now
                        )
                    } else {
                        dispatchSinglePointerLocked(
                            pointerId = CLICK_POINTER_ID,
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = clickX,
                            y = clickY,
                            downTime = dt,
                            eventTime = maxOf(now, dt + 1L),
                            vScroll = 0f,
                            pressure = 0f
                        )
                    }
                }
            }
            if (cameraPointerActive) {
                runCatching {
                    dispatchSinglePointerLocked(
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_UP,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = dt,
                        eventTime = now,
                        vScroll = 0f,
                        pressure = 0f
                    )
                }
            }
            activeButtonState = 0
            cameraPointerActive = false
            streamDownTime = 0L
        }
        synchronized(mbCameraMouseLock) {
            if (isMbMouseCameraDragActive) {
                val dt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val upTime = maxOf(now, dt + 1L, lastMbCameraMouseEventTime)
                runCatching {
                    dispatchMbCameraMouseLocked(
                        action = MotionEvent.ACTION_BUTTON_RELEASE,
                        buttonState = 0,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = dt,
                        eventTime = upTime,
                        pressure = 0f
                    )
                }
                runCatching {
                    dispatchMbCameraMouseLocked(
                        action = MotionEvent.ACTION_UP,
                        buttonState = 0,
                        actionButton = 0,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = dt,
                        eventTime = upTime,
                        pressure = 0f
                    )
                }
            }
            isMbMouseCameraDragActive = false
            mbCameraMouseDownTime = 0L
        }
        synchronized(cameraTouchLock) {
            isCameraTouchActive = false
            cameraTouchDownTime = 0L
        }
        runCatching {
            virtualTouchDispatcher.releaseAllPointers(now) { injectEventWithRetry(it) }
        }
        runCatching {
            mcMouseReset()
        }
    }

    // ==================== ISOLATED M-C AUTHENTIC MOUSE CURSOR (pointerId = 3) ====================

    override fun mcMouseMove(x: Float, y: Float, dx: Float, dy: Float): Boolean {
        return synchronized(mcMouseLock) {
            val specs = mcStateMachine.planMove(x, y, dx, dy, SystemClock.uptimeMillis())
            var allOk = specs.isNotEmpty()
            for (spec in specs) {
                if (!dispatchMcSpecLocked(spec)) {
                    allOk = false
                }
            }
            allOk
        }
    }

    override fun mcMouseButton(button: Int, pressed: Boolean, x: Float, y: Float): Boolean {
        return synchronized(mcMouseLock) {
            val specs = mcStateMachine.planButton(button, pressed, x, y, SystemClock.uptimeMillis())
            if (specs.isEmpty()) return true
            var allOk = true
            for (spec in specs) {
                val ok = dispatchMcSpecLocked(spec)
                if (!ok) {
                    allOk = false
                    if (pressed && (spec.action == MotionEvent.ACTION_DOWN || spec.action == MotionEvent.ACTION_BUTTON_PRESS)) {
                        mcStateMachine.rollbackLastFailedDown()
                        break
                    }
                }
            }
            allOk
        }
    }

    override fun mcMouseScroll(x: Float, y: Float, vScroll: Float): Boolean {
        return synchronized(mcMouseLock) {
            val spec = mcStateMachine.planScroll(x, y, vScroll, SystemClock.uptimeMillis()) ?: return false
            dispatchMcSpecLocked(spec)
        }
    }

    override fun mcMouseReset() {
        synchronized(mcMouseLock) {
            val specs = mcStateMachine.planReset(SystemClock.uptimeMillis())
            for (spec in specs) {
                runCatching { dispatchMcSpecLocked(spec) }
            }
        }
    }

    private fun dispatchMcSpecLocked(spec: McMouseEventSpec): Boolean {
        val prop = mcPointerProps[0]
        prop.id = spec.pointerId
        prop.toolType = spec.toolType

        val coords = mcPointerCoords[0]
        coords.clear()
        coords.x = spec.x
        coords.y = spec.y
        coords.pressure = spec.pressure
        coords.size = 0f
        if (spec.relX != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, spec.relX)
        if (spec.relY != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, spec.relY)
        if (spec.vScroll != 0f) coords.setAxisValue(MotionEvent.AXIS_VSCROLL, spec.vScroll)

        val event = MotionEvent.obtain(
            spec.downTime,
            spec.eventTime,
            spec.action,
            1,
            mcPointerProps,
            mcPointerCoords,
            0,
            spec.buttonState,
            1f,
            1f,
            McCursorProtocol.MC_DEVICE_ID,
            0,
            spec.source,
            0
        )
        applyDefaultDisplayId(event)
        if (spec.actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, spec.actionButton) }
        }
        return try {
            injectEventWithRetry(event)
        } finally {
            event.recycle()
        }
    }

    override fun getInjectorStatus(): String {
        val handle = ensureInjector()
        val uinputReady = uinputKeyboard.isActive()
        return when {
            uinputReady && handle != null -> "uinput USB HID + ${handle.channelName}"
            uinputReady -> "uinput USB HID"
            handle != null -> {
                if (uinputKeyboard.isEnabled()) {
                    "${handle.channelName} (uinput fallback)"
                } else {
                    "${handle.channelName} (IME-safe)"
                }
            }
            else -> "Unavailable (${lastErrorMessage ?: uinputKeyboard.lastError ?: "no reflection handle"})"
        }
    }

    override fun getLastError(): String? = lastErrorMessage

    override fun ping(): Boolean = ensureInjector() != null || uinputKeyboard.isActive()

    override fun destroy() {
        runCatching { releaseAllInputs() }
        runCatching { uinputKeyboard.destroy() }
        keyEventFactory.clear()
        synchronized(injectorLock) {
            injectorHandle = null
        }
        exitProcess(0)
    }

    // ==================== PURE HARDWARE MOUSE EVENT BUILDERS ====================

    private fun dispatchSinglePointerLocked(
        pointerId: Int,
        action: Int,
        buttonState: Int,
        actionButton: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        vScroll: Float,
        relX: Float = 0f,
        relY: Float = 0f,
        pressure: Float = if (buttonState != 0) 1f else 0f
    ): Boolean {
        val prop = singlePointerProps[0]
        prop.id = pointerId
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coords = singlePointerCoords[0]
        coords.clear()
        coords.x = x
        coords.y = y
        coords.pressure = pressure
        coords.size = 0f
        if (relX != 0f) {
            coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, relX)
        }
        if (relY != 0f) {
            coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, relY)
        }
        if (vScroll != 0f) {
            coords.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
        }

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            singlePointerProps,
            singlePointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        applyDefaultDisplayId(event)
        if (actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, actionButton) }
        }
        return try {
            injectEventWithRetry(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchDualPointerLocked(
        action: Int,
        buttonState: Int,
        actionButton: Int,
        downTime: Long,
        eventTime: Long,
        camRelX: Float = 0f,
        camRelY: Float = 0f
    ): Boolean {
        // Index 0 -> Camera pointer (pointerId = 0)
        dualPointerProps[CAMERA_POINTER_INDEX].id = CAMERA_POINTER_ID
        dualPointerProps[CAMERA_POINTER_INDEX].toolType = MotionEvent.TOOL_TYPE_MOUSE
        val c0 = dualPointerCoords[CAMERA_POINTER_INDEX]
        c0.clear()
        c0.x = camX
        c0.y = camY
        c0.pressure = 1f
        c0.size = 0f
        if (camRelX != 0f) c0.setAxisValue(MotionEvent.AXIS_RELATIVE_X, camRelX)
        if (camRelY != 0f) c0.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, camRelY)

        // Index 1 -> Mouse click pointer (pointerId = 1)
        dualPointerProps[CLICK_POINTER_INDEX].id = CLICK_POINTER_ID
        dualPointerProps[CLICK_POINTER_INDEX].toolType = MotionEvent.TOOL_TYPE_MOUSE
        val c1 = dualPointerCoords[CLICK_POINTER_INDEX]
        c1.clear()
        c1.x = clickX
        c1.y = clickY
        c1.pressure = if (buttonState != 0) 1f else 0f
        c1.size = 0f

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            2,
            dualPointerProps,
            dualPointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        applyDefaultDisplayId(event)
        if (actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, actionButton) }
        }
        return try {
            injectEventWithRetry(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchRelativeMouseMotionLocked(
        buttonState: Int,
        dx: Float,
        dy: Float,
        downTime: Long,
        eventTime: Long
    ): Boolean {
        val prop = singlePointerProps[0]
        prop.id = CAMERA_POINTER_ID
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coords = singlePointerCoords[0]
        coords.clear()
        coords.x = dx
        coords.y = dy
        coords.pressure = if (buttonState != 0 || cameraPointerActive) 1f else 0f
        coords.size = 0f
        coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, dx)
        coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, dy)

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            MotionEvent.ACTION_MOVE,
            1,
            singlePointerProps,
            singlePointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE_RELATIVE,
            0
        )
        applyDefaultDisplayId(event)
        return try {
            injectEventWithRetry(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchMbCameraMouseLocked(
        action: Int,
        buttonState: Int,
        actionButton: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        relX: Float = 0f,
        relY: Float = 0f,
        pressure: Float = if (buttonState != 0) 1f else 0f
    ): Boolean {
        val prop = mbCameraPointerProps[0]
        prop.id = MB_CAMERA_MOUSE_POINTER_ID
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coords = mbCameraPointerCoords[0]
        coords.clear()
        coords.x = x
        coords.y = y
        coords.pressure = pressure
        coords.size = 0f
        if (relX != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, relX)
        if (relY != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, relY)

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            mbCameraPointerProps,
            mbCameraPointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        applyDefaultDisplayId(event)
        if (actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, actionButton) }
        }
        return try {
            injectEventWithRetry(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchCameraTouchLocked(
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        @Suppress("UNUSED_PARAMETER") pressure: Float
    ): Boolean {
        return when (action) {
            MotionEvent.ACTION_DOWN -> virtualTouchDispatcher.down(CAMERA_TOUCH_POINTER_ID, x, y, eventTime) {
                injectEventWithRetry(it)
            }
            MotionEvent.ACTION_MOVE -> virtualTouchDispatcher.move(CAMERA_TOUCH_POINTER_ID, x, y, eventTime) {
                injectEventWithRetry(it)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> virtualTouchDispatcher.up(
                CAMERA_TOUCH_POINTER_ID,
                x,
                y,
                maxOf(eventTime, downTime + 1L)
            ) {
                injectEventWithRetry(it)
            }
            else -> false
        }
    }

    private fun applyDefaultDisplayId(event: InputEvent) {
        runCatching {
            setDisplayIdMethod?.invoke(event, Display.DEFAULT_DISPLAY)
        }
    }

    // ==================== ANDROID 10–16 REFLECTION INJECTION ====================

    private fun injectEventWithRetry(event: InputEvent): Boolean {
        val first = ensureInjector()
        if (first != null && invokeHandle(first, event)) {
            return true
        }
        // Re-resolve once in case InputManager binder restarted or cache went stale
        synchronized(injectorLock) {
            injectorHandle = null
        }
        val second = ensureInjector() ?: return false
        return invokeHandle(second, event)
    }

    private fun invokeHandle(handle: InjectorHandle, event: InputEvent): Boolean {
        return try {
            val result = if (handle.argCount == 3) {
                // Passing INVALID_UID (-1) targets the focused window instead of root UID 0
                handle.method.invoke(handle.target, event, INJECT_INPUT_EVENT_MODE_ASYNC, INVALID_UID)
            } else {
                handle.method.invoke(handle.target, event, INJECT_INPUT_EVENT_MODE_ASYNC)
            }
            val ok = (result as? Boolean) ?: true
            if (ok) {
                lastErrorMessage = null
            } else {
                lastErrorMessage = "${handle.channelName} rejected event (returned false)"
            }
            ok
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            lastErrorMessage = "${handle.channelName}: ${cause.javaClass.simpleName}: ${cause.message}"
            false
        }
    }

    private fun ensureInjector(): InjectorHandle? {
        injectorHandle?.let { return it }
        synchronized(injectorLock) {
            injectorHandle?.let { return it }
            val resolved = resolveInjector()
            injectorHandle = resolved
            return resolved
        }
    }

    private fun resolveInjector(): InjectorHandle? {
        val errors = mutableListOf<String>()

        // Strategy 1 (Android 14–16 primary): InputManagerGlobal.getInstance()
        runCatching {
            val imgClass = Class.forName("android.hardware.input.InputManagerGlobal")
            val getInstance = imgClass.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val instance = getInstance.invoke(null)
            if (instance != null) {
                // 1a. Direct injectInputEvent(InputEvent, int) on InputManagerGlobal
                findInjectMethod(instance, "InputManagerGlobal")?.let { return it }

                // 1b. Internal IInputManager proxy field (e.g. mIm) inside InputManagerGlobal
                val imProxy = extractIInputManagerProxy(instance)
                if (imProxy != null) {
                    findInjectMethod(imProxy, "InputManagerGlobal.IInputManager")?.let { return it }
                }
            }
        }.onFailure { e ->
            errors += "IMG: ${(e.cause ?: e).javaClass.simpleName}"
        }

        // Strategy 2 (Universal Android 10–16): ServiceManager.getService("input") -> IInputManager
        runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getDeclaredMethod("getService", String::class.java).apply {
                isAccessible = true
            }
            val binder = getService.invoke(null, "input") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
                val asInterface = stubClass.getDeclaredMethod("asInterface", IBinder::class.java).apply {
                    isAccessible = true
                }
                val iInputManager = asInterface.invoke(null, binder)
                if (iInputManager != null) {
                    findInjectMethod(iInputManager, "ServiceManager(IInputManager)")?.let { return it }
                }
            }
        }.onFailure { e ->
            errors += "SM: ${(e.cause ?: e).javaClass.simpleName}"
        }

        // Strategy 3 (Android 7–13): InputManager.getInstance()
        runCatching {
            val imClass = Class.forName("android.hardware.input.InputManager")
            val getInstance = imClass.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val instance = getInstance.invoke(null)
            if (instance != null) {
                findInjectMethod(instance, "InputManager")?.let { return it }
            }
        }.onFailure { e ->
            errors += "IM: ${(e.cause ?: e).javaClass.simpleName}"
        }

        lastErrorMessage = "No injector found (${errors.joinToString("; ")})"
        return null
    }

    private fun extractIInputManagerProxy(inputManagerGlobal: Any): Any? {
        // Try standard field name "mIm" first
        runCatching {
            val field = inputManagerGlobal.javaClass.getDeclaredField("mIm")
            field.isAccessible = true
            field.get(inputManagerGlobal)?.let { return it }
        }
        // Fallback: scan declared fields for any IInputManager reference
        for (field in inputManagerGlobal.javaClass.declaredFields) {
            if (field.type.name.contains("IInputManager")) {
                runCatching {
                    field.isAccessible = true
                    field.get(inputManagerGlobal)?.let { return it }
                }
            }
        }
        return null
    }

    private fun findInjectMethod(target: Any, label: String): InjectorHandle? {
        val allMethods = (target.javaClass.methods.toList() + target.javaClass.declaredMethods.toList())
            .distinctBy { "${it.name}:${it.parameterTypes.joinToString(",") { p -> p.name }}" }

        // Prefer 2-arg injectInputEvent(InputEvent, int) — standard across Android 10–16
        val twoArg = allMethods.firstOrNull { m ->
            m.name == "injectInputEvent" &&
                m.parameterTypes.size == 2 &&
                InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType
        }
        if (twoArg != null) {
            twoArg.isAccessible = true
            return InjectorHandle(target, twoArg, 2, "$label.injectInputEvent")
        }

        // Fallback: 3-arg injectInputEventToTarget(InputEvent, int, int)
        val threeArg = allMethods.firstOrNull { m ->
            (m.name == "injectInputEventToTarget" || m.name == "injectInputEvent") &&
                m.parameterTypes.size == 3 &&
                InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                m.parameterTypes[2] == Int::class.javaPrimitiveType
        }
        if (threeArg != null) {
            threeArg.isAccessible = true
            return InjectorHandle(target, threeArg, 3, "$label.${threeArg.name}")
        }

        return null
    }

    /**
     * Lifts hidden-API reflection restrictions inside this Shizuku shell/root process using
     * meta-reflection (Class.getDeclaredMethod on VMRuntime), preventing NoSuchMethodException
     * on Android 14–16 dark-grey / blocked APIs.
     */
    private fun exemptHiddenApis() {
        runCatching {
            val classArrayType = arrayOf<Class<*>>()::class.java
            val stringArrayType = arrayOf<String>()::class.java
            val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                "getDeclaredMethod",
                String::class.java,
                classArrayType
            )
            val vmRuntimeClass = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val getRuntime = getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", null) as Method
            val setHiddenApiExemptions = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "setHiddenApiExemptions",
                arrayOf<Class<*>>(stringArrayType)
            ) as Method
            val vmRuntime = getRuntime.invoke(null)
            setHiddenApiExemptions.invoke(vmRuntime, arrayOf("L"))
        }
    }

    // Scan code & source resolution delegated to shared KeyEventMetadata for Tier 1 + Tier 2 parity.

    companion object {
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val INVALID_UID = -1
        private const val MOUSE_DEVICE_ID = 0
        private const val CAMERA_POINTER_ID = 0
        private const val CLICK_POINTER_ID = 1
        private const val CAMERA_POINTER_INDEX = 0
        private const val CLICK_POINTER_INDEX = 1
        private const val MB_CAMERA_MOUSE_POINTER_ID = KeyEventMetadata.MB_CAMERA_MOUSE_POINTER_ID
        private const val CAMERA_TOUCH_POINTER_ID = KeyEventMetadata.CAMERA_TOUCH_POINTER_ID
        private const val VIRTUAL_TOUCH_POINTER_ID = KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID
        private const val EDGE_RECENTER_PAUSE_MS = 10L
        private const val MB_EDGE_RECENTER_PAUSE_MS = 8L
        private val MOUSE_BUTTON_MASKS = intArrayOf(
            MotionEvent.BUTTON_PRIMARY,
            MotionEvent.BUTTON_SECONDARY,
            MotionEvent.BUTTON_TERTIARY
        )
    }
}
