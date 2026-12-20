package com.example.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import com.example.util.PermissionGuards
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Non-root AccessibilityService fallback when Shizuku is inactive.
 * Handles screen-level gesture taps/drags for virtual cursor clicks & continuous camera panning
 * (using API 26+ continued strokes with seamless boundary re-centering), and maps system
 * navigation keys cleanly without root.
 */
class ControlAccessibilityService : AccessibilityService() {

    private val gestureInFlight = AtomicBoolean(false)

    @Volatile
    private var gestureStartedAtMs: Long = 0L

    private val cameraDragLock = Any()
    private var cameraDragDesiredActive: Boolean = false
    private var cameraInFlight: Boolean = false
    private var inFlightWillContinue: Boolean = false
    private var activeCameraStroke: GestureDescription.StrokeDescription? = null
    private var camCurX: Float = 0f
    private var camCurY: Float = 0f
    private var camAnchorX: Float = 0f
    private var camAnchorY: Float = 0f
    private var camMinX: Float = 1f
    private var camMaxX: Float = 100f
    private var camMinY: Float = 1f
    private var camMaxY: Float = 100f
    private val cameraMainHandler = Handler(Looper.getMainLooper())
    private var pendingCamDx: Float = 0f
    private var pendingCamDy: Float = 0f
    private var pendingStopUp: Boolean = false
    private var recenteringLiftInFlight: Boolean = false
    private var recenterPausePending: Boolean = false
    private var cameraLastDispatchAtMs: Long = 0L
    private val reusableCameraPath = Path()

    private val gestureCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            gestureInFlight.set(false)
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            gestureInFlight.set(false)
        }
    }

    private val cameraGestureCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            var scheduleRecenterResume = false
            synchronized(cameraDragLock) {
                cameraInFlight = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && inFlightWillContinue) {
                    activeCameraStroke = runCatching { gestureDescription?.getStroke(0) }.getOrNull()
                } else {
                    activeCameraStroke = null
                }
                inFlightWillContinue = false
                if (recenteringLiftInFlight) {
                    recenteringLiftInFlight = false
                    if (cameraDragDesiredActive && !pendingStopUp) {
                        recenterPausePending = true
                        scheduleRecenterResume = true
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    drainCameraDragLocked()
                }
            }
            if (scheduleRecenterResume) {
                cameraMainHandler.postDelayed({
                    synchronized(cameraDragLock) {
                        recenterPausePending = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            drainCameraDragLocked()
                        }
                    }
                }, CAMERA_RECENTER_PAUSE_MS)
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            cameraMainHandler.removeCallbacksAndMessages(null)
            synchronized(cameraDragLock) {
                cameraInFlight = false
                inFlightWillContinue = false
                recenteringLiftInFlight = false
                recenterPausePending = false
                activeCameraStroke = null
                pendingStopUp = false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        gestureInFlight.set(false)
        resetCameraDragStateLocked()
        if (instance === this) {
            instance = null
            _isConnected.value = false
        }
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally lightweight: only acts as an on-demand input fallback bridge.
    }

    override fun onInterrupt() {
        gestureInFlight.set(false)
        resetCameraDragStateLocked()
    }

    override fun onDestroy() {
        gestureInFlight.set(false)
        resetCameraDragStateLocked()
        if (instance === this) {
            instance = null
            _isConnected.value = false
        }
        super.onDestroy()
    }

    private fun resetCameraDragStateLocked() {
        cameraMainHandler.removeCallbacksAndMessages(null)
        synchronized(cameraDragLock) {
            cameraDragDesiredActive = false
            cameraInFlight = false
            inFlightWillContinue = false
            recenteringLiftInFlight = false
            recenterPausePending = false
            activeCameraStroke = null
            pendingCamDx = 0f
            pendingCamDy = 0f
            pendingStopUp = false
        }
    }

    private fun clampToDisplay(x: Float, y: Float): Pair<Float, Float>? {
        if (!x.isFinite() || !y.isFinite()) return null
        return try {
            val dm = resources?.displayMetrics ?: return null
            val maxX = (dm.widthPixels - 1).coerceAtLeast(1).toFloat()
            val maxY = (dm.heightPixels - 1).coerceAtLeast(1).toFloat()
            x.coerceIn(1f, maxX) to y.coerceIn(1f, maxY)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Display metrics unavailable: ${e.message}")
            null
        } catch (e: NullPointerException) {
            Log.w(TAG, "Display metrics null: ${e.message}")
            null
        }
    }

    private fun clampBoundsToDisplay(
        anchorX: Float,
        anchorY: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Boolean {
        val dm = resources?.displayMetrics ?: return false
        val dispMaxX = (dm.widthPixels - 2).coerceAtLeast(2).toFloat()
        val dispMaxY = (dm.heightPixels - 2).coerceAtLeast(2).toFloat()
        val sMinX = minOf(minX, maxX).coerceIn(1f, dispMaxX)
        val sMaxX = maxOf(minX, maxX).coerceIn(sMinX, dispMaxX)
        val sMinY = minOf(minY, maxY).coerceIn(1f, dispMaxY)
        val sMaxY = maxOf(minY, maxY).coerceIn(sMinY, dispMaxY)
        if (!anchorX.isFinite() || !anchorY.isFinite()) return false
        camMinX = sMinX
        camMaxX = sMaxX
        camMinY = sMinY
        camMaxY = sMaxY
        camAnchorX = anchorX.coerceIn(sMinX, sMaxX)
        camAnchorY = anchorY.coerceIn(sMinY, sMaxY)
        return true
    }

    private fun tryAcquireGestureSlot(): Boolean {
        synchronized(cameraDragLock) {
            if (cameraInFlight || activeCameraStroke != null) return false
        }
        val now = SystemClock.uptimeMillis()
        if (gestureInFlight.compareAndSet(false, true)) {
            gestureStartedAtMs = now
            return true
        }
        // Recover automatically if an OEM framework dropped the GestureResultCallback
        if (now - gestureStartedAtMs > GESTURE_STALE_TIMEOUT_MS) {
            gestureStartedAtMs = now
            return true
        }
        return false
    }

    /**
     * Begins a continuous virtual touch-drag stream (ACTION_DOWN held at the designated right-half
     * camera anchor point) when Camera Cursor Mode becomes active.
     */
    fun startCameraTouchDrag(
        anchorX: Float,
        anchorY: Float,
        minX: Float = 1f,
        maxX: Float = Float.NaN,
        minY: Float = 1f,
        maxY: Float = Float.NaN
    ): Boolean {
        val (safeMaxX, safeMaxY) = try {
            val dm = resources?.displayMetrics ?: return false
            val rx = if (maxX.isFinite()) maxX else (dm.widthPixels - 2).coerceAtLeast(2).toFloat()
            val ry = if (maxY.isFinite()) maxY else (dm.heightPixels - 2).coerceAtLeast(2).toFloat()
            rx to ry
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Display metrics unavailable in startCameraTouchDrag: ${e.message}")
            return false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Display metrics null in startCameraTouchDrag: ${e.message}")
            return false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            synchronized(cameraDragLock) {
                if (!clampBoundsToDisplay(anchorX, anchorY, minX, safeMaxX, minY, safeMaxY)) return false
                cameraDragDesiredActive = true
                camCurX = camAnchorX
                camCurY = camAnchorY
            }
            return true
        }
        synchronized(cameraDragLock) {
            if (!clampBoundsToDisplay(anchorX, anchorY, minX, safeMaxX, minY, safeMaxY)) return false
            cameraDragDesiredActive = true
            pendingStopUp = false
            return drainCameraDragLocked()
        }
    }

    /**
     * Continues the active camera touch-drag stream with relative deltas, seamlessly lifting
     * (ACTION_UP) and re-centering (ACTION_DOWN) at the anchor if approaching a screen boundary.
     */
    fun moveCameraTouchDrag(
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

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val (sx, sy) = synchronized(cameraDragLock) {
                if (!clampBoundsToDisplay(anchorX, anchorY, minX, maxX, minY, maxY)) return false
                cameraDragDesiredActive = true
                camAnchorX to camAnchorY
            }
            val nextX = (sx + dx).coerceIn(minOf(minX, maxX), maxOf(minX, maxX))
            val nextY = (sy + dy).coerceIn(minOf(minY, maxY), maxOf(minY, maxY))
            return dispatchDrag(sx, sy, nextX, nextY, 24L)
        }

        synchronized(cameraDragLock) {
            if (!clampBoundsToDisplay(anchorX, anchorY, minX, maxX, minY, maxY)) return false
            cameraDragDesiredActive = true
            pendingStopUp = false
            pendingCamDx += dx
            pendingCamDy += dy
            return drainCameraDragLocked()
        }
    }

    /**
     * Cleanly terminates the continuous Camera Cursor virtual touch-drag stream with ACTION_UP.
     */
    fun stopCameraTouchDrag(): Boolean {
        synchronized(cameraDragLock) {
            cameraDragDesiredActive = false
            pendingCamDx = 0f
            pendingCamDy = 0f
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                return true
            }
            if (cameraInFlight) {
                pendingStopUp = true
                return true
            }
            pendingStopUp = activeCameraStroke != null
            return drainCameraDragLocked()
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun drainCameraDragLocked(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (cameraInFlight) {
            if (now - cameraLastDispatchAtMs > CAMERA_GESTURE_STALE_MS) {
                cameraInFlight = false
                inFlightWillContinue = false
                activeCameraStroke = null
            } else {
                return true
            }
        }

        val currentStroke = activeCameraStroke

        // 1. Clean ACTION_UP termination when toggling off Camera Cursor Mode
        if (pendingStopUp || !cameraDragDesiredActive) {
            pendingStopUp = false
            recenteringLiftInFlight = false
            recenterPausePending = false
            cameraMainHandler.removeCallbacksAndMessages(null)
            if (currentStroke == null) {
                return true
            }
            val upPath = reusableCameraPath.apply {
                reset()
                moveTo(camCurX, camCurY)
            }
            val endStroke = runCatching {
                currentStroke.continueStroke(upPath, 0L, 10L, false)
            }.getOrNull()
            if (endStroke == null) {
                activeCameraStroke = null
                return false
            }
            val gesture = GestureDescription.Builder().addStroke(endStroke).build()
            inFlightWillContinue = false
            cameraInFlight = true
            cameraLastDispatchAtMs = now
            val ok = runCatching {
                dispatchGesture(gesture, cameraGestureCallback, null)
            }.getOrDefault(false)
            if (!ok) {
                cameraInFlight = false
                activeCameraStroke = null
            }
            return ok
        }

        if (recenterPausePending) {
            return true
        }

        // 2. Initial ACTION_DOWN at the designated right-half camera anchor point
        if (currentStroke == null) {
            camCurX = camAnchorX
            camCurY = camAnchorY
            val downPath = reusableCameraPath.apply {
                reset()
                moveTo(camCurX, camCurY)
            }
            val startStroke = GestureDescription.StrokeDescription(downPath, 0L, 10L, true)
            val gesture = GestureDescription.Builder().addStroke(startStroke).build()
            inFlightWillContinue = true
            cameraInFlight = true
            cameraLastDispatchAtMs = now
            val ok = runCatching {
                dispatchGesture(gesture, cameraGestureCallback, null)
            }.getOrDefault(false)
            if (!ok) {
                cameraInFlight = false
                inFlightWillContinue = false
            }
            return ok
        }

        // 3. Dispatch pending delta along the active continued stroke (or lift & re-center near edges)
        val dx = pendingCamDx
        val dy = pendingCamDy
        if (abs(dx) < 0.05f && abs(dy) < 0.05f) {
            pendingCamDx = 0f
            pendingCamDy = 0f
            return true
        }

        val candX = camCurX + dx
        val candY = camCurY + dy
        val atAnchor = abs(camCurX - camAnchorX) < 0.5f && abs(camCurY - camAnchorY) < 0.5f
        val hitBoundary = !atAnchor && (
            candX < camMinX || candX > camMaxX ||
                candY < camMinY || candY > camMaxY
            )

        if (hitBoundary) {
            // Leave pendingCamDx/Dy intact so after ACTION_UP + 10ms pause + fresh ACTION_DOWN
            // at anchor, the full movement delta is smoothly applied from the re-centered anchor.
            val liftPath = reusableCameraPath.apply {
                reset()
                moveTo(camCurX, camCurY)
            }
            val endStroke = runCatching {
                currentStroke.continueStroke(liftPath, 0L, 8L, false)
            }.getOrNull()
            if (endStroke == null) {
                activeCameraStroke = null
                return false
            }
            val gesture = GestureDescription.Builder().addStroke(endStroke).build()
            inFlightWillContinue = false
            recenteringLiftInFlight = true
            cameraInFlight = true
            cameraLastDispatchAtMs = now
            val ok = runCatching {
                dispatchGesture(gesture, cameraGestureCallback, null)
            }.getOrDefault(false)
            if (!ok) {
                recenteringLiftInFlight = false
                cameraInFlight = false
                activeCameraStroke = null
            }
            return ok
        }

        pendingCamDx = 0f
        pendingCamDy = 0f
        val nextX = candX.coerceIn(camMinX, camMaxX)
        val nextY = candY.coerceIn(camMinY, camMaxY)
        val movePath = reusableCameraPath.apply {
            reset()
            moveTo(camCurX, camCurY)
            lineTo(nextX, nextY)
        }
        val nextStroke = runCatching {
            currentStroke.continueStroke(movePath, 0L, 14L, true)
        }.getOrNull()
        if (nextStroke == null) {
            activeCameraStroke = null
            return false
        }
        val prevX = camCurX
        val prevY = camCurY
        camCurX = nextX
        camCurY = nextY
        val gesture = GestureDescription.Builder().addStroke(nextStroke).build()
        inFlightWillContinue = true
        cameraInFlight = true
        cameraLastDispatchAtMs = now
        val ok = runCatching {
            dispatchGesture(gesture, cameraGestureCallback, null)
        }.getOrDefault(false)
        if (!ok) {
            camCurX = prevX
            camCurY = prevY
            cameraInFlight = false
            inFlightWillContinue = false
            activeCameraStroke = null
        }
        return ok
    }

    fun dispatchTapAt(x: Float, y: Float, durationMs: Long = 25L): Boolean {
        val (safeX, safeY) = clampToDisplay(x, y) ?: return false
        if (!tryAcquireGestureSlot()) return false
        val ok = try {
            val path = Path().apply { moveTo(safeX, safeY) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(10L, 120L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, gestureCallback, null)
        } catch (e: SecurityException) {
            Log.w(TAG, "Accessibility tap denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Accessibility tap invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Accessibility tap hit null state: ${e.message}")
            false
        }
        if (!ok) {
            gestureInFlight.set(false)
        }
        return ok
    }

    fun dispatchDrag(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long = 60L): Boolean {
        val (sx, sy) = clampToDisplay(startX, startY) ?: return false
        val (ex, ey) = clampToDisplay(endX, endY) ?: return false
        if (!tryAcquireGestureSlot()) return false
        val ok = try {
            val path = Path().apply {
                moveTo(sx, sy)
                lineTo(ex, ey)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(16L, 200L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, gestureCallback, null)
        } catch (e: SecurityException) {
            Log.w(TAG, "Accessibility drag denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Accessibility drag invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Accessibility drag hit null state: ${e.message}")
            false
        }
        if (!ok) {
            gestureInFlight.set(false)
        }
        return ok
    }

    fun dispatchFallbackKey(keyCode: Int, isDown: Boolean): Boolean {
        if (!isDown) return true
        return try {
            when (keyCode) {
                KeyEvent.KEYCODE_ESCAPE -> performGlobalAction(GLOBAL_ACTION_BACK)
                KeyEvent.KEYCODE_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
                else -> false
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Accessibility global action denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Accessibility global action invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Accessibility global action hit null state: ${e.message}")
            false
        }
    }

    companion object {
        private const val TAG = "ControlA11yService"
        private const val GESTURE_STALE_TIMEOUT_MS = 180L
        private const val CAMERA_GESTURE_STALE_MS = 220L
        private const val CAMERA_RECENTER_PAUSE_MS = 10L

        @Volatile
        var instance: ControlAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isEnabledInSettings(context: Context?): Boolean {
            return PermissionGuards.safeIsAccessibilityEnabledInSettings(
                context,
                ControlAccessibilityService::class.java
            )
        }
    }
}
