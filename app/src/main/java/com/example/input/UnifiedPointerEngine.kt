package com.example.input

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import java.util.LinkedHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pure, JVM-testable active pointer table that builds a SINGLE combined multi-touch
 * [MotionEvent] (`SOURCE_TOUCHSCREEN`, `TOOL_TYPE_FINGER`, `pressure = 1.0f`, `size = 0.1f`,
 * `buttonState = 0`) across all concurrent virtual fingers:
 *  - IDs `0..15`: Keyboard/WASD/Mapped LMB-RMB controls
 *  - ID `20` ([POINTER_ID_CAMERA]): M-A Camera Look
 *  - ID `21` ([POINTER_ID_CURSOR]): M-C Virtual Cursor clicks & drags
 */
class UnifiedPointerTable {

    private data class ActivePointer(
        val id: Int,
        var x: Float,
        var y: Float
    )

    private val activePointers = LinkedHashMap<Int, ActivePointer>(8)
    private val propScratch = Array(MAX_CONCURRENT_POINTERS) {
        MotionEvent.PointerProperties().apply {
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }
    private val coordScratch = Array(MAX_CONCURRENT_POINTERS) {
        MotionEvent.PointerCoords().apply {
            pressure = ACTIVE_TOUCH_PRESSURE
            size = ACTIVE_TOUCH_SIZE
        }
    }

    private var streamDownTimeMs: Long = 0L
    private var lastEventTimeMs: Long = 0L

    fun activeCount(): Int = activePointers.size

    fun isActive(pointerId: Int): Boolean = activePointers.containsKey(pointerId)

    fun currentPosition(pointerId: Int): Pair<Float, Float>? {
        val ptr = activePointers[pointerId] ?: return null
        return ptr.x to ptr.y
    }

    fun down(pointerId: Int, x: Float, y: Float, nowMs: Long): MotionEvent? {
        if (!isValidPointerId(pointerId) || !x.isFinite() || !y.isFinite()) return null
        val existing = activePointers[pointerId]
        if (existing != null) {
            existing.x = x
            existing.y = y
            val evTime = nextEventTime(nowMs)
            return buildCombinedEvent(MotionEvent.ACTION_MOVE, streamDownTimeMs, evTime)
        }
        if (activePointers.size >= MAX_CONCURRENT_POINTERS) return null

        val evTime = nextEventTime(nowMs)
        val isFirst = activePointers.isEmpty()
        if (isFirst) {
            streamDownTimeMs = evTime
        }
        activePointers[pointerId] = ActivePointer(pointerId, x, y)
        val action = if (isFirst) {
            MotionEvent.ACTION_DOWN
        } else {
            val newIndex = activePointers.size - 1
            MotionEvent.ACTION_POINTER_DOWN or (newIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        }
        return buildCombinedEvent(action, streamDownTimeMs, evTime)
    }

    fun move(pointerId: Int, x: Float, y: Float, nowMs: Long): MotionEvent? {
        if (!isValidPointerId(pointerId) || !x.isFinite() || !y.isFinite()) return null
        val existing = activePointers[pointerId] ?: return null
        existing.x = x
        existing.y = y
        val evTime = nextEventTime(nowMs)
        return buildCombinedEvent(MotionEvent.ACTION_MOVE, streamDownTimeMs, evTime)
    }

    fun up(pointerId: Int, x: Float, y: Float, nowMs: Long): MotionEvent? {
        val existing = activePointers[pointerId] ?: return null
        if (x.isFinite()) existing.x = x
        if (y.isFinite()) existing.y = y

        val evTime = nextEventTime(nowMs)
        val dt = if (streamDownTimeMs > 0L) streamDownTimeMs else evTime
        val total = activePointers.size
        val event = if (total == 1) {
            buildCombinedEvent(MotionEvent.ACTION_UP, dt, evTime)
        } else {
            val liftingIndex = indexOfPointer(pointerId)
            val action = MotionEvent.ACTION_POINTER_UP or
                (liftingIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            buildCombinedEvent(action, dt, evTime)
        }

        activePointers.remove(pointerId)
        if (activePointers.isEmpty()) {
            streamDownTimeMs = 0L
        }
        return event
    }

    fun releaseAll(nowMs: Long): List<MotionEvent> {
        if (activePointers.isEmpty()) return emptyList()
        val ids = activePointers.keys.toList()
        val events = ArrayList<MotionEvent>(ids.size)
        for (i in ids.lastIndex downTo 0) {
            val id = ids[i]
            val ptr = activePointers[id] ?: continue
            up(id, ptr.x, ptr.y, nowMs + (ids.lastIndex - i))?.let { events.add(it) }
        }
        return events
    }

    private fun indexOfPointer(pointerId: Int): Int {
        var idx = 0
        for (id in activePointers.keys) {
            if (id == pointerId) return idx
            idx++
        }
        return 0
    }

    private fun nextEventTime(nowMs: Long): Long {
        val safeNow = nowMs.coerceAtLeast(1L)
        val next = maxOf(safeNow, streamDownTimeMs, lastEventTimeMs + 1L)
        lastEventTimeMs = next
        return next
    }

    private fun buildCombinedEvent(action: Int, downTime: Long, eventTime: Long): MotionEvent {
        var i = 0
        for (ptr in activePointers.values) {
            val prop = propScratch[i]
            prop.id = ptr.id
            prop.toolType = MotionEvent.TOOL_TYPE_FINGER

            val coord = coordScratch[i]
            coord.clear()
            coord.x = ptr.x
            coord.y = ptr.y
            coord.pressure = ACTIVE_TOUCH_PRESSURE
            coord.size = ACTIVE_TOUCH_SIZE
            i++
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            i,
            propScratch,
            coordScratch,
            0,
            0, // buttonState = 0
            1f,
            1f,
            TOUCH_DEVICE_ID,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0
        )
    }

    companion object {
        const val MAX_STANDARD_POINTER_ID = 15
        const val POINTER_ID_CAMERA = 20
        const val POINTER_ID_CURSOR = 21
        const val MAX_CONCURRENT_POINTERS = 18
        const val ACTIVE_TOUCH_PRESSURE = 1.0f
        const val ACTIVE_TOUCH_SIZE = 0.1f
        const val MIN_CLICK_HOLD_MS = 40L
        private const val TOUCH_DEVICE_ID = 0

        fun isValidPointerId(pointerId: Int): Boolean {
            return (pointerId in 0..MAX_STANDARD_POINTER_ID) ||
                pointerId == POINTER_ID_CAMERA ||
                pointerId == POINTER_ID_CURSOR
        }
    }
}

/**
 * Thread-safe multi-touch injection engine running on a dedicated high-priority [HandlerThread].
 * Routes all touchscreen interactions (`0..15`, `20`, `21`) through ONE synchronized [UnifiedPointerTable]
 * and injects every combined [MotionEvent] asynchronously via [ShizukuBridge.injectBinderInputEvent].
 */
class UnifiedPointerEngine(
    private val shizukuBridge: ShizukuBridge
) {
    private val pointerThread = HandlerThread(
        "v2-unified-pointer",
        Process.THREAD_PRIORITY_URGENT_DISPLAY
    ).apply { start() }

    private val handler = Handler(pointerThread.looper)
    private val table = UnifiedPointerTable()

    // Tracked exclusively on pointerThread
    private val downUptimeMs = HashMap<Int, Long>(8)
    private val pendingReleaseRunnables = HashMap<Int, Runnable>(8)
    private var lastHoverTimeMs: Long = 0L

    private val cameraIdleReleaseRunnable = Runnable {
        releaseCameraOnThread()
    }

    private val hoverProp = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val hoverCoord = arrayOf(
        MotionEvent.PointerCoords().apply {
            pressure = 0f
            size = 0f
        }
    )

    fun setPointer(
        pointerId: Int,
        x: Float,
        y: Float,
        pressed: Boolean,
        minHoldMs: Long = UnifiedPointerTable.MIN_CLICK_HOLD_MS,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        handler.post {
            val ok = if (pressed) {
                downOnThread(pointerId, x, y)
            } else {
                upOnThread(pointerId, x, y, minHoldMs)
            }
            onResult?.invoke(ok)
        }
    }

    fun down(pointerId: Int, x: Float, y: Float) {
        handler.post { downOnThread(pointerId, x, y) }
    }

    fun move(pointerId: Int, x: Float, y: Float) {
        handler.post { moveOnThread(pointerId, x, y) }
    }

    fun up(
        pointerId: Int,
        x: Float,
        y: Float,
        minHoldMs: Long = UnifiedPointerTable.MIN_CLICK_HOLD_MS
    ) {
        handler.post { upOnThread(pointerId, x, y, minHoldMs) }
    }

    fun tap(pointerId: Int, x: Float, y: Float, holdMs: Long = 45L) {
        val safeHold = holdMs.coerceAtLeast(UnifiedPointerTable.MIN_CLICK_HOLD_MS)
        handler.post {
            downOnThread(pointerId, x, y)
            upOnThread(pointerId, x, y, minHoldMs = safeHold)
        }
    }

    fun applyCameraDelta(
        dx: Float,
        dy: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        anchorResolver: ((Float, Float, Float, Float, Float, Float) -> Pair<Float, Float>)? = null
    ) {
        if (!dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) return
        handler.post {
            applyCameraDeltaOnThread(dx, dy, screenWidthPx, screenHeightPx, anchorResolver)
        }
    }

    fun releaseCamera() {
        handler.post { releaseCameraOnThread() }
    }

    fun dispatchMouseHover(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        handler.post {
            if (table.isActive(UnifiedPointerTable.POINTER_ID_CURSOR)) return@post
            val now = SystemClock.uptimeMillis()
            if (now - lastHoverTimeMs < HOVER_THROTTLE_MS) return@post
            lastHoverTimeMs = now

            hoverCoord[0].clear()
            hoverCoord[0].x = x
            hoverCoord[0].y = y
            hoverCoord[0].pressure = 0f
            hoverCoord[0].size = 0f

            val event = MotionEvent.obtain(
                now,
                now,
                MotionEvent.ACTION_HOVER_MOVE,
                1,
                hoverProp,
                hoverCoord,
                0,
                0, // buttonState = 0
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_MOUSE,
                0
            )
            try {
                shizukuBridge.injectBinderInputEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    fun releaseAll() {
        handler.post { releaseAllOnThread() }
    }

    fun releaseAllAndAwait(timeoutMs: Long = 150L) {
        if (Looper.myLooper() == pointerThread.looper) {
            releaseAllOnThread()
            return
        }
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                releaseAllOnThread()
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            runCatching { latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS) }
        }
    }

    fun shutdown() {
        handler.post {
            releaseAllOnThread()
            pointerThread.quitSafely()
        }
    }

    private fun downOnThread(pointerId: Int, x: Float, y: Float): Boolean {
        pendingReleaseRunnables.remove(pointerId)?.let {
            handler.removeCallbacks(it)
            // Flush prior delayed release at its own position before starting a fresh tap.
            val prevPos = table.currentPosition(pointerId)
            upNowOnThread(pointerId, prevPos?.first ?: x, prevPos?.second ?: y)
        }
        val now = SystemClock.uptimeMillis()
        val ev = table.down(pointerId, x, y, now) ?: return false
        return try {
            val ok = shizukuBridge.injectBinderInputEvent(ev)
            if (ok) {
                downUptimeMs.putIfAbsent(pointerId, now)
            } else {
                // Keep state synced if first inject failed
                table.up(pointerId, x, y, now)?.recycle()
            }
            ok
        } finally {
            ev.recycle()
        }
    }

    private fun moveOnThread(pointerId: Int, x: Float, y: Float) {
        val ev = table.move(pointerId, x, y, SystemClock.uptimeMillis()) ?: return
        try {
            shizukuBridge.injectBinderInputEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun upOnThread(pointerId: Int, x: Float, y: Float, minHoldMs: Long): Boolean {
        val downAt = downUptimeMs[pointerId]
        val now = SystemClock.uptimeMillis()
        val elapsed = if (downAt != null) now - downAt else minHoldMs
        if (minHoldMs > 0L && table.isActive(pointerId) && downAt != null && elapsed in 0L until minHoldMs) {
            val remaining = minHoldMs - elapsed
            pendingReleaseRunnables.remove(pointerId)?.let { handler.removeCallbacks(it) }
            val delayed = Runnable {
                pendingReleaseRunnables.remove(pointerId)
                val pos = table.currentPosition(pointerId)
                upNowOnThread(pointerId, pos?.first ?: x, pos?.second ?: y)
            }
            pendingReleaseRunnables[pointerId] = delayed
            handler.postDelayed(delayed, remaining)
            return true
        } else {
            pendingReleaseRunnables.remove(pointerId)?.let { handler.removeCallbacks(it) }
            return upNowOnThread(pointerId, x, y)
        }
    }

    private fun upNowOnThread(pointerId: Int, x: Float, y: Float): Boolean {
        downUptimeMs.remove(pointerId)
        val ev = table.up(pointerId, x, y, SystemClock.uptimeMillis()) ?: return false
        return try {
            shizukuBridge.injectBinderInputEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun applyCameraDeltaOnThread(
        dx: Float,
        dy: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        anchorResolver: ((Float, Float, Float, Float, Float, Float) -> Pair<Float, Float>)?
    ) {
        val bounds = computeCameraBounds(screenWidthPx, screenHeightPx)
        val anchor = anchorResolver?.invoke(
            bounds.anchorX,
            bounds.anchorY,
            bounds.minX,
            bounds.maxX,
            bounds.minY,
            bounds.maxY
        ) ?: (bounds.anchorX to bounds.anchorY)
        val ax = anchor.first.coerceIn(bounds.minX, bounds.maxX)
        val ay = anchor.second.coerceIn(bounds.minY, bounds.maxY)

        if (!table.isActive(UnifiedPointerTable.POINTER_ID_CAMERA)) {
            downOnThread(UnifiedPointerTable.POINTER_ID_CAMERA, ax, ay)
        }

        val current = table.currentPosition(UnifiedPointerTable.POINTER_ID_CAMERA) ?: (ax to ay)
        val candidateX = current.first + dx
        val candidateY = current.second + dy
        val atAnchor = kotlin.math.abs(current.first - ax) < 0.5f &&
            kotlin.math.abs(current.second - ay) < 0.5f
        val hitEdge = !atAnchor && (
            candidateX < bounds.minX || candidateX > bounds.maxX ||
                candidateY < bounds.minY || candidateY > bounds.maxY
            )

        if (hitEdge) {
            upNowOnThread(UnifiedPointerTable.POINTER_ID_CAMERA, current.first, current.second)
            downOnThread(UnifiedPointerTable.POINTER_ID_CAMERA, ax, ay)
            moveOnThread(
                UnifiedPointerTable.POINTER_ID_CAMERA,
                (ax + dx).coerceIn(bounds.minX, bounds.maxX),
                (ay + dy).coerceIn(bounds.minY, bounds.maxY)
            )
        } else {
            moveOnThread(
                UnifiedPointerTable.POINTER_ID_CAMERA,
                candidateX.coerceIn(bounds.minX, bounds.maxX),
                candidateY.coerceIn(bounds.minY, bounds.maxY)
            )
        }

        handler.removeCallbacks(cameraIdleReleaseRunnable)
        handler.postDelayed(cameraIdleReleaseRunnable, CAMERA_IDLE_RELEASE_MS)
    }

    private fun releaseCameraOnThread() {
        handler.removeCallbacks(cameraIdleReleaseRunnable)
        val pos = table.currentPosition(UnifiedPointerTable.POINTER_ID_CAMERA) ?: return
        upNowOnThread(UnifiedPointerTable.POINTER_ID_CAMERA, pos.first, pos.second)
    }

    private fun releaseAllOnThread() {
        handler.removeCallbacks(cameraIdleReleaseRunnable)
        for (runnable in pendingReleaseRunnables.values) {
            handler.removeCallbacks(runnable)
        }
        pendingReleaseRunnables.clear()
        downUptimeMs.clear()
        val events = table.releaseAll(SystemClock.uptimeMillis())
        for (ev in events) {
            try {
                shizukuBridge.injectBinderInputEvent(ev)
            } finally {
                ev.recycle()
            }
        }
    }

    data class CameraZoneBounds(
        val anchorX: Float,
        val anchorY: Float,
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float
    )

    companion object {
        private const val EDGE_MARGIN_PX = 80f
        private const val CAMERA_ANCHOR_X_FRACTION = 0.68f
        private const val CAMERA_ANCHOR_Y_FRACTION = 0.35f
        private const val CAMERA_IDLE_RELEASE_MS = 200L
        private const val HOVER_THROTTLE_MS = 16L

        fun computeCameraBounds(screenWidthPx: Int, screenHeightPx: Int): CameraZoneBounds {
            val w = screenWidthPx.coerceAtLeast(200).toFloat()
            val h = screenHeightPx.coerceAtLeast(200).toFloat()
            val minX = minOf(EDGE_MARGIN_PX, w * 0.25f)
            val maxX = (w - EDGE_MARGIN_PX).coerceAtLeast(minX + 1f)
            val minY = minOf(EDGE_MARGIN_PX, h * 0.25f)
            val maxY = (h - EDGE_MARGIN_PX).coerceAtLeast(minY + 1f)
            val anchorX = (w * CAMERA_ANCHOR_X_FRACTION).coerceIn(minX, maxX)
            val anchorY = (h * CAMERA_ANCHOR_Y_FRACTION).coerceIn(minY, maxY)
            return CameraZoneBounds(anchorX, anchorY, minX, maxX, minY, maxY)
        }
    }
}
