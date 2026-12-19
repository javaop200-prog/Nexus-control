package com.example.overlay

import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Zero-allocation, display-refresh-rate-ready touch delta processor for Shizuku mouse/camera look.
 *
 * Engineered to eliminate glitchy camera panning and reproduce natural native touch-screen feel:
 * 1. Digitizer Spike Rejection: drops impossible single-sample teleport jumps (> 180dp in < 12ms).
 * 2. Micro-Jitter Gate: absorbs sub-pixel capacitive tremor while preserving fractional remainder
 *    so slow precision aiming stays rock-steady without stair-stepping.
 * 3. Dynamic Mouse Touch Acceleration: resolution-independent (dp/s) S-curve acceleration where
 *    slow finger drags give high-precision micro-control and fast swipes accelerate naturally.
 * 4. Velocity-Adaptive Exponential Smoothing (1-Euro-Filter inspired): smooths slow pans cleanly
 *    while relaxing immediately toward 1:1 raw responsiveness on fast flicks for zero perceived lag.
 */
class CameraMotionProcessor(
    private val density: Float
) {
    private val invDensity = 1f / density.coerceAtLeast(0.75f)

    // Smoothed finger speed in dp/s
    private var smoothedSpeedDpPerSec = 0f

    // Sub-pixel jitter residual accumulator (in px)
    private var jitterResidX = 0f
    private var jitterResidY = 0f

    // Adaptive low-pass filter state (velocity-scaled target accumulated per frame)
    private var rawAccumX = 0f
    private var rawAccumY = 0f
    private var smoothedOutX = 0f
    private var smoothedOutY = 0f

    // Latest smoothing parameter for VSYNC frame drain
    private var lastSmoothing = 0.45f
    private var hasReceivedSamples = false

    fun reset() {
        smoothedSpeedDpPerSec = 0f
        jitterResidX = 0f
        jitterResidY = 0f
        rawAccumX = 0f
        rawAccumY = 0f
        smoothedOutX = 0f
        smoothedOutY = 0f
        hasReceivedSamples = false
    }

    /**
     * Feeds one historical or live touch delta sample into the filter + acceleration pipeline.
     *
     * @param rawDxPx Horizontal pixel delta since the previous touch sample.
     * @param rawDyPx Vertical pixel delta since the previous touch sample.
     * @param dtMs Elapsed milliseconds since the previous touch sample.
     * @param isVisibleCursorMode True for UI/inventory pointer navigation; false for 360° camera look.
     * @param accelerationEnabled Enables dynamic velocity-based touch acceleration.
     * @param accelerationStrength Strength multiplier in [0.0f .. 2.0f] (1.0f = natural native touch).
     * @param smoothingAmount Smoothing strength in [0.0f .. 1.0f] (0.0f = raw, 0.45f = balanced).
     */
    fun pushSample(
        rawDxPx: Float,
        rawDyPx: Float,
        dtMs: Float,
        isVisibleCursorMode: Boolean,
        accelerationEnabled: Boolean,
        accelerationStrength: Float,
        smoothingAmount: Float,
        isPhysicalMouse: Boolean = false
    ) {
        if (!rawDxPx.isFinite() || !rawDyPx.isFinite()) return
        if (rawDxPx == 0f && rawDyPx == 0f) return

        val clampedDtMs = dtMs.coerceIn(1.5f, 45f)
        val distPx = hypot(rawDxPx.toDouble(), rawDyPx.toDouble()).toFloat()
        val distDp = distPx * invDensity

        // 1. Digitizer spike / palm-roll glitch guard: ignore impossible single-sample touch teleports
        // (skipped for physical USB/Bluetooth mice so rapid flicks never drop samples).
        if (!isPhysicalMouse && distDp > MAX_SINGLE_SAMPLE_JUMP_DP && clampedDtMs < 14f) {
            return
        }

        // 2. Micro-jitter filter: absorb tiny capacitive oscillations when nearly stationary
        // while accumulating fractional remainder so intentional slow drags still move smoothly.
        val combinedX = rawDxPx + jitterResidX
        val combinedY = rawDyPx + jitterResidY
        val combinedDp = hypot(combinedX.toDouble(), combinedY.toDouble()).toFloat() * invDensity
        val jitterThresholdDp = if (smoothedSpeedDpPerSec < 40f) {
            if (isVisibleCursorMode) 0.32f else 0.26f
        } else {
            0.0f
        }
        if (combinedDp < jitterThresholdDp) {
            jitterResidX = combinedX * 0.65f
            jitterResidY = combinedY * 0.65f
            smoothedSpeedDpPerSec *= 0.85f
            return
        }
        jitterResidX = 0f
        jitterResidY = 0f

        // 3. Smooth instantaneous finger speed in dp/s
        val instantSpeedDpPerSec = (combinedDp / (clampedDtMs * 0.001f)).coerceIn(0f, 4500f)
        smoothedSpeedDpPerSec = if (!hasReceivedSamples) {
            hasReceivedSamples = true
            instantSpeedDpPerSec
        } else {
            // Fast rise for immediate flick response, gentler decay for smooth panning
            val velAlpha = if (instantSpeedDpPerSec > smoothedSpeedDpPerSec) 0.55f else 0.30f
            smoothedSpeedDpPerSec + (instantSpeedDpPerSec - smoothedSpeedDpPerSec) * velAlpha
        }

        // 4. Dynamic Mouse Touch Acceleration (resolution-independent smoothstep curve)
        val accelMultiplier = computeAccelerationMultiplier(
            speedDpPerSec = smoothedSpeedDpPerSec,
            enabled = accelerationEnabled,
            strength = accelerationStrength.coerceIn(0f, 2f),
            isVisibleCursorMode = isVisibleCursorMode
        )

        rawAccumX += combinedX * accelMultiplier
        rawAccumY += combinedY * accelMultiplier
        lastSmoothing = smoothingAmount.coerceIn(0f, 1f)
    }

    /**
     * Drains one VSYNC-synchronized, jitter-filtered frame delta into [out] (out[0]=dx, out[1]=dy).
     * Returns true if non-zero motion should be dispatched this frame.
     */
    fun consumeFrameDelta(out: FloatArray): Boolean {
        val pendingX = rawAccumX
        val pendingY = rawAccumY
        rawAccumX = 0f
        rawAccumY = 0f

        // Velocity-adaptive smoothing alpha:
        //  - At smoothing = 0: alpha = 1.0 (zero smoothing, raw immediate).
        //  - At slow speeds: applies full smoothing to eliminate digitizer jitter.
        //  - At fast flick speeds: smoothly opens toward 1.0 so quick turns have zero lag.
        val speedNorm = ((smoothedSpeedDpPerSec - 80f) / 720f).coerceIn(0f, 1f)
        val effectiveSmoothing = lastSmoothing * (1f - 0.72f * speedNorm)
        val alpha = (1f - effectiveSmoothing * 0.62f).coerceIn(0.32f, 1.0f)

        val emitX: Float
        val emitY: Float
        if (alpha >= 0.99f) {
            emitX = pendingX + smoothedOutX
            emitY = pendingY + smoothedOutY
            smoothedOutX = 0f
            smoothedOutY = 0f
        } else {
            val totalX = pendingX + smoothedOutX
            val totalY = pendingY + smoothedOutY
            emitX = totalX * alpha
            emitY = totalY * alpha
            smoothedOutX = totalX - emitX
            smoothedOutY = totalY - emitY

            // Snap tiny sub-pixel remainder to zero once finger settles to avoid infinite drift
            if (abs(smoothedOutX) < 0.08f && pendingX == 0f) smoothedOutX = 0f
            if (abs(smoothedOutY) < 0.08f && pendingY == 0f) smoothedOutY = 0f
        }

        // Decay velocity slightly on frames with no new touch samples
        if (pendingX == 0f && pendingY == 0f) {
            smoothedSpeedDpPerSec *= 0.72f
        }

        if (abs(emitX) < 0.04f && abs(emitY) < 0.04f) {
            out[0] = 0f
            out[1] = 0f
            return false
        }

        out[0] = emitX
        out[1] = emitY
        return true
    }

    /**
     * Flushes any residual smoothed tail cleanly when the finger lifts off the screen.
     */
    fun flushResidual(out: FloatArray): Boolean {
        val remX = rawAccumX + smoothedOutX
        val remY = rawAccumY + smoothedOutY
        reset()
        if (abs(remX) < 0.1f && abs(remY) < 0.1f) {
            out[0] = 0f
            out[1] = 0f
            return false
        }
        out[0] = remX
        out[1] = remY
        return true
    }

    fun hasPendingMotion(): Boolean {
        return abs(rawAccumX) >= 0.04f ||
            abs(rawAccumY) >= 0.04f ||
            abs(smoothedOutX) >= 0.08f ||
            abs(smoothedOutY) >= 0.08f
    }

    private fun computeAccelerationMultiplier(
        speedDpPerSec: Float,
        enabled: Boolean,
        strength: Float,
        isVisibleCursorMode: Boolean
    ): Float {
        if (!enabled || strength <= 0.01f) return 1.0f

        val precisionKnee = if (isVisibleCursorMode) 150f else 115f
        val maxRampSpeed = if (isVisibleCursorMode) 1450f else 1350f
        val maxBoost = if (isVisibleCursorMode) 1.05f else 1.85f

        return if (speedDpPerSec < precisionKnee) {
            // Precision zone: slightly softer curve on micro-movements for pinpoint aim/UI control
            val t = (speedDpPerSec / precisionKnee).coerceIn(0f, 1f)
            val smoothT = t * t * (3f - 2f * t)
            val minPrecisionScale = 1f - 0.22f * strength.coerceAtMost(1f)
            minPrecisionScale + (1f - minPrecisionScale) * smoothT
        } else {
            // Dynamic acceleration ramp: smooth Hermite S-curve up to capped fast-swipe boost
            val t = ((speedDpPerSec - precisionKnee) / (maxRampSpeed - precisionKnee)).coerceIn(0f, 1f)
            val smoothT = t * t * (3f - 2f * t)
            1.0f + maxBoost * strength * smoothT
        }
    }

    companion object {
        private const val MAX_SINGLE_SAMPLE_JUMP_DP = 180f
    }
}

/**
 * Pure, unit-testable helper that resolves a single physical mouse sample's movement delta:
 *  - Prefers [MotionEvent.AXIS_RELATIVE_X] / [MotionEvent.AXIS_RELATIVE_Y] when either is non-zero.
 *  - Falls back to `(curX - lastX, curY - lastY)` when both relative axes return `0f` and a valid
 *    prior baseline exists.
 */
internal fun computePhysicalMouseStepDelta(
    relX: Float,
    relY: Float,
    curX: Float,
    curY: Float,
    lastX: Float,
    lastY: Float,
    hasLastPosition: Boolean,
    out: FloatArray
): Boolean {
    val safeRelX = if (relX.isFinite()) relX else 0f
    val safeRelY = if (relY.isFinite()) relY else 0f
    if (safeRelX != 0f || safeRelY != 0f) {
        out[0] = safeRelX
        out[1] = safeRelY
        return true
    }
    if (hasLastPosition && curX.isFinite() && curY.isFinite() && lastX.isFinite() && lastY.isFinite()) {
        val dx = curX - lastX
        val dy = curY - lastY
        if (dx != 0f || dy != 0f) {
            out[0] = dx
            out[1] = dy
            return true
        }
    }
    out[0] = 0f
    out[1] = 0f
    return false
}

/**
 * Zero-allocation physical USB/Bluetooth mouse delta reader.
 * Captures `AXIS_RELATIVE_X` and `AXIS_RELATIVE_Y` (across all historical samples and live sample),
 * falling back to global screen-space delta `(rawX - lastRawX, rawY - lastRawY)` when relative axes
 * return `0f`.
 */
class PhysicalMouseDeltaReader {
    private var lastDeviceId: Int = Int.MIN_VALUE
    private var hasLastPosition: Boolean = false
    private var lastRawX: Float = 0f
    private var lastRawY: Float = 0f
    private var lastSampleTimeMs: Long = 0L
    private val stepBuf = FloatArray(2)

    fun reset() {
        lastDeviceId = Int.MIN_VALUE
        hasLastPosition = false
        lastRawX = 0f
        lastRawY = 0f
        lastSampleTimeMs = 0L
    }

    /**
     * Reads all historical + live samples from a physical mouse [MotionEvent] and pushes any
     * non-zero movement into [processor]. Returns `true` if any non-zero delta was recorded.
     */
    fun feedEvent(
        event: MotionEvent,
        processor: CameraMotionProcessor,
        isVisibleCursorMode: Boolean,
        accelerationEnabled: Boolean,
        accelerationStrength: Float,
        smoothingAmount: Float
    ): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_HOVER_EXIT || action == MotionEvent.ACTION_CANCEL) {
            hasLastPosition = false
            return false
        }

        val devId = event.deviceId
        if (devId != lastDeviceId) {
            lastDeviceId = devId
            hasLastPosition = false
            lastSampleTimeMs = 0L
        }

        // Convert view-local historical X/Y into global screen coordinates so cross-window
        // transitions never cause coordinate jumps when falling back to X/Y deltas.
        val rawOffsetX = event.rawX - event.x
        val rawOffsetY = event.rawY - event.y

        if (action == MotionEvent.ACTION_HOVER_ENTER) {
            lastRawX = event.rawX
            lastRawY = event.rawY
            hasLastPosition = true
            lastSampleTimeMs = event.eventTime
            val relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
            val relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
            if ((relX.isFinite() && relX != 0f) || (relY.isFinite() && relY != 0f)) {
                processor.pushSample(
                    rawDxPx = if (relX.isFinite()) relX else 0f,
                    rawDyPx = if (relY.isFinite()) relY else 0f,
                    dtMs = 8f,
                    isVisibleCursorMode = isVisibleCursorMode,
                    accelerationEnabled = accelerationEnabled,
                    accelerationStrength = accelerationStrength,
                    smoothingAmount = smoothingAmount,
                    isPhysicalMouse = true
                )
                return true
            }
            return false
        }

        var producedMotion = false
        val historySize = event.historySize
        for (h in 0 until historySize) {
            val hRelX = event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X, 0, h)
            val hRelY = event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y, 0, h)
            val hRawX = event.getHistoricalX(0, h) + rawOffsetX
            val hRawY = event.getHistoricalY(0, h) + rawOffsetY
            val hTime = event.getHistoricalEventTime(h)
            val dtMs = if (lastSampleTimeMs > 0L) (hTime - lastSampleTimeMs).coerceAtLeast(1L).toFloat() else 8f

            if (computePhysicalMouseStepDelta(
                    relX = hRelX,
                    relY = hRelY,
                    curX = hRawX,
                    curY = hRawY,
                    lastX = lastRawX,
                    lastY = lastRawY,
                    hasLastPosition = hasLastPosition,
                    out = stepBuf
                )
            ) {
                processor.pushSample(
                    rawDxPx = stepBuf[0],
                    rawDyPx = stepBuf[1],
                    dtMs = dtMs,
                    isVisibleCursorMode = isVisibleCursorMode,
                    accelerationEnabled = accelerationEnabled,
                    accelerationStrength = accelerationStrength,
                    smoothingAmount = smoothingAmount,
                    isPhysicalMouse = true
                )
                producedMotion = true
            }
            lastRawX = hRawX
            lastRawY = hRawY
            hasLastPosition = true
            lastSampleTimeMs = hTime
        }

        val relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        val relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        val curRawX = event.rawX
        val curRawY = event.rawY
        val curTime = event.eventTime
        val dtMs = if (lastSampleTimeMs > 0L) (curTime - lastSampleTimeMs).coerceAtLeast(1L).toFloat() else 8f

        if (computePhysicalMouseStepDelta(
                relX = relX,
                relY = relY,
                curX = curRawX,
                curY = curRawY,
                lastX = lastRawX,
                lastY = lastRawY,
                hasLastPosition = hasLastPosition,
                out = stepBuf
            )
        ) {
            processor.pushSample(
                rawDxPx = stepBuf[0],
                rawDyPx = stepBuf[1],
                dtMs = dtMs,
                isVisibleCursorMode = isVisibleCursorMode,
                accelerationEnabled = accelerationEnabled,
                accelerationStrength = accelerationStrength,
                smoothingAmount = smoothingAmount,
                isPhysicalMouse = true
            )
            producedMotion = true
        }
        lastRawX = curRawX
        lastRawY = curRawY
        hasLastPosition = true
        lastSampleTimeMs = curTime
        return producedMotion
    }

    companion object {
        fun isMouseSourceEvent(event: MotionEvent): Boolean {
            if (event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
            ) {
                return true
            }
            return event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
        }

        /** Real physical USB/Bluetooth mouse events carry a non-zero non-virtual InputDevice ID. */
        fun isPhysicalMouseEvent(event: MotionEvent): Boolean {
            val devId = event.deviceId
            return (devId > 0 || devId < -1) && isMouseSourceEvent(event)
        }

        /** Nexus Control's own injected virtual mouse events carry deviceId == 0. */
        fun isInjectedMouseEvent(event: MotionEvent): Boolean {
            return event.deviceId <= 0 && isMouseSourceEvent(event)
        }
    }
}

data class CameraDragZoneBounds(
    val anchorX: Float,
    val anchorY: Float,
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float
)

/**
 * Computes the right-half Virtual Touch-Drag camera zone (`[0.50W..0.98W] x [0.05H..0.95H]`),
 * the default anchor `(screenWidth * 0.75f, screenHeight * 0.50f)`, and its 10%-inset edge
 * auto-recenter boundaries.
 */
internal fun computeCameraDragBounds(
    screenWidthPx: Int,
    screenHeightPx: Int
): CameraDragZoneBounds {
    val sw = screenWidthPx.coerceAtLeast(100).toFloat()
    val sh = screenHeightPx.coerceAtLeast(100).toFloat()
    val screenMaxX = (sw - 4f).coerceAtLeast(4f)
    val screenMaxY = (sh - 4f).coerceAtLeast(4f)

    val zoneLeft = sw * 0.50f
    val zoneRight = minOf(sw * 0.98f, screenMaxX).coerceAtLeast(zoneLeft + 40f)
    val zoneTop = maxOf(4f, sh * 0.05f)
    val zoneBottom = minOf(sh * 0.95f, screenMaxY).coerceAtLeast(zoneTop + 40f)

    val insetX = (zoneRight - zoneLeft) * 0.10f
    val insetY = (zoneBottom - zoneTop) * 0.10f

    val minX = (zoneLeft + insetX).coerceIn(4f, screenMaxX)
    val maxX = (zoneRight - insetX).coerceIn(minX, screenMaxX)
    val minY = (zoneTop + insetY).coerceIn(4f, screenMaxY)
    val maxY = (zoneBottom - insetY).coerceIn(minY, screenMaxY)

    val anchorX = (sw * 0.75f).coerceIn(minX, maxX)
    val anchorY = (sh * 0.50f).coerceIn(minY, maxY)

    return CameraDragZoneBounds(
        anchorX = anchorX,
        anchorY = anchorY,
        minX = minX,
        maxX = maxX,
        minY = minY,
        maxY = maxY
    )
}

/**
 * Pure, unit-testable per-frame spike clamp & light velocity smoothing filter strictly for
 * M-B PC-mode `SOURCE_MOUSE` right-click camera orbit drag.
 *
 * Prevents sudden camera snapping (e.g., erratic top-down flips) caused by single-frame delta
 * spikes while keeping normal panning crisp and responsive at 60–120Hz.
 */
class MbCameraDeltaFilter(
    private val maxFrameDeltaPx: Float = DEFAULT_MAX_FRAME_DELTA_PX,
    private val smoothingAlpha: Float = DEFAULT_SMOOTHING_ALPHA
) {
    private var residualX = 0f
    private var residualY = 0f

    fun reset() {
        residualX = 0f
        residualY = 0f
    }

    fun filter(rawDx: Float, rawDy: Float, out: FloatArray): Boolean {
        val safeDx = if (rawDx.isFinite()) rawDx else 0f
        val safeDy = if (rawDy.isFinite()) rawDy else 0f

        val clampedDx = safeDx.coerceIn(-maxFrameDeltaPx, maxFrameDeltaPx)
        val clampedDy = safeDy.coerceIn(-maxFrameDeltaPx, maxFrameDeltaPx)

        val totalX = clampedDx + residualX
        val totalY = clampedDy + residualY

        val alpha = smoothingAlpha.coerceIn(0.25f, 1.0f)
        val emitX = (totalX * alpha).coerceIn(-maxFrameDeltaPx, maxFrameDeltaPx)
        val emitY = (totalY * alpha).coerceIn(-maxFrameDeltaPx, maxFrameDeltaPx)

        residualX = (totalX - emitX).coerceIn(-maxFrameDeltaPx, maxFrameDeltaPx)
        residualY = (totalY - emitY).coerceIn(-maxFrameDeltaPx, maxFrameDeltaPx)

        if (abs(residualX) < 0.05f && clampedDx == 0f) residualX = 0f
        if (abs(residualY) < 0.05f && clampedDy == 0f) residualY = 0f

        if (abs(emitX) < 0.05f && abs(emitY) < 0.05f) {
            out[0] = 0f
            out[1] = 0f
            return false
        }
        out[0] = emitX
        out[1] = emitY
        return true
    }

    companion object {
        const val DEFAULT_MAX_FRAME_DELTA_PX = 96f
        const val DEFAULT_SMOOTHING_ALPHA = 0.62f
    }
}

