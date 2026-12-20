package com.example.input

import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.lang.reflect.Method

/**
 * Pure, JVM-testable slot state & multi-pointer MotionEvent planner for virtual touchscreen injection.
 *
 * Key invariants:
 *  - Strictly reserves pointer IDs `0` and `1` for Mode A (`NATIVE_MOUSE`) and NEVER allocates
 *    or dispatches them through the virtual touchscreen table.
 *  - Reserves pointer ID `3` for Mode C (`MC_MOUSE_POINTER_ID`).
 *  - Guarantees strictly monotonic `uptimeMillis()` timestamps (`eventTime >= lastEventTime` and
 *    `eventTime >= downTime`, with `ACTION_UP` guaranteed `>= downTime + 1` when lifting).
 */
class VirtualPointerTable {

    data class ActivePointer(
        val pointerId: Int,
        var x: Float,
        var y: Float,
        var pressure: Float = 1f
    )

    data class PointerSnapshot(
        val pointerId: Int,
        val x: Float,
        val y: Float,
        val pressure: Float
    )

    data class DispatchPlan(
        val downTime: Long,
        val eventTime: Long,
        val action: Int,
        val pointerCount: Int,
        val pointers: List<PointerSnapshot>
    )

    private val active = ArrayList<ActivePointer>(MAX_POINTERS)
    private var streamDownTime: Long = 0L
    private var lastEventTime: Long = 0L

    fun activeCount(): Int = active.size

    fun isActive(pointerId: Int): Boolean = indexOfPointer(pointerId) >= 0

    fun activePointerIds(): List<Int> = active.map { it.pointerId }

    fun currentStreamDownTime(): Long = streamDownTime

    fun isSlotForbidden(pointerId: Int): Boolean {
        if (pointerId == RESERVED_MA_CAMERA_ID ||
            pointerId == RESERVED_MA_CLICK_ID ||
            pointerId == RESERVED_MC_MOUSE_ID
        ) {
            return true
        }
        if (pointerId in 0 until MAX_POINTERS) return false
        return pointerId != POINTER_ID_CAMERA && pointerId != POINTER_ID_VIRTUAL_CURSOR
    }

    fun down(pointerId: Int, x: Float, y: Float, nowMs: Long): DispatchPlan? {
        if (isSlotForbidden(pointerId) || !x.isFinite() || !y.isFinite()) return null
        val existingIdx = indexOfPointer(pointerId)
        if (existingIdx >= 0) {
            return move(pointerId, x, y, nowMs)
        }
        if (active.size >= MAX_POINTERS) return null

        val evTime = monotonicEventTime(nowMs)
        if (active.isEmpty()) {
            streamDownTime = evTime
            active.add(ActivePointer(pointerId = pointerId, x = x, y = y, pressure = 1f))
            return DispatchPlan(
                downTime = streamDownTime,
                eventTime = evTime,
                action = MotionEvent.ACTION_DOWN,
                pointerCount = 1,
                pointers = listOf(PointerSnapshot(pointerId, x, y, 1f))
            )
        }

        // Insert in ascending pointerId order to keep active indices deterministic.
        var insertIdx = active.size
        for (i in active.indices) {
            if (active[i].pointerId > pointerId) {
                insertIdx = i
                break
            }
        }
        active.add(insertIdx, ActivePointer(pointerId = pointerId, x = x, y = y, pressure = 1f))
        val action = MotionEvent.ACTION_POINTER_DOWN or
            (insertIdx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        return DispatchPlan(
            downTime = streamDownTime,
            eventTime = evTime,
            action = action,
            pointerCount = active.size,
            pointers = active.map { PointerSnapshot(it.pointerId, it.x, it.y, 1f) }
        )
    }

    fun move(pointerId: Int, x: Float, y: Float, nowMs: Long): DispatchPlan? {
        if (isSlotForbidden(pointerId) || !x.isFinite() || !y.isFinite()) return null
        val idx = indexOfPointer(pointerId)
        if (idx < 0) return null

        val entry = active[idx]
        entry.x = x
        entry.y = y
        entry.pressure = 1f

        val evTime = maxOf(monotonicEventTime(nowMs), streamDownTime + 1L).also {
            lastEventTime = it
        }
        return DispatchPlan(
            downTime = streamDownTime,
            eventTime = evTime,
            action = MotionEvent.ACTION_MOVE,
            pointerCount = active.size,
            pointers = active.map { PointerSnapshot(it.pointerId, it.x, it.y, 1f) }
        )
    }

    fun up(pointerId: Int, x: Float, y: Float, nowMs: Long): DispatchPlan? {
        if (isSlotForbidden(pointerId)) return null
        val idx = indexOfPointer(pointerId)
        if (idx < 0) return null

        val entry = active[idx]
        if (x.isFinite()) entry.x = x
        if (y.isFinite()) entry.y = y

        val dt = if (streamDownTime > 0L) streamDownTime else nowMs
        val evTime = maxOf(monotonicEventTime(nowMs), dt + 1L).also {
            lastEventTime = it
        }

        if (active.size == 1) {
            val snap = listOf(PointerSnapshot(entry.pointerId, entry.x, entry.y, 0f))
            active.clear()
            streamDownTime = 0L
            return DispatchPlan(
                downTime = dt,
                eventTime = evTime,
                action = MotionEvent.ACTION_UP,
                pointerCount = 1,
                pointers = snap
            )
        }

        val action = MotionEvent.ACTION_POINTER_UP or
            (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val snap = ArrayList<PointerSnapshot>(active.size)
        for (i in active.indices) {
            val p = active[i]
            snap.add(
                PointerSnapshot(
                    pointerId = p.pointerId,
                    x = p.x,
                    y = p.y,
                    pressure = if (i == idx) 0f else 1f
                )
            )
        }
        active.removeAt(idx)
        return DispatchPlan(
            downTime = dt,
            eventTime = evTime,
            action = action,
            pointerCount = snap.size,
            pointers = snap
        )
    }

    /**
     * Flushes all active pointers within `[minPointerId..maxPointerId]` in safe multi-touch order
     * (`ACTION_POINTER_UP` while `count > 1`, final `ACTION_UP` when `count == 1`).
     */
    fun flushRange(minPointerId: Int, maxPointerId: Int, nowMs: Long): List<DispatchPlan> {
        if (active.isEmpty()) return emptyList()
        val idsToLift = ArrayList<Int>(active.size)
        for (i in active.lastIndex downTo 0) {
            val id = active[i].pointerId
            if (id in minPointerId..maxPointerId) {
                idsToLift.add(id)
            }
        }
        if (idsToLift.isEmpty()) return emptyList()
        val plans = ArrayList<DispatchPlan>(idsToLift.size)
        var t = nowMs
        for (i in idsToLift.indices) {
            val id = idsToLift[i]
            val idx = indexOfPointer(id)
            if (idx >= 0) {
                val p = active[idx]
                up(id, p.x, p.y, t)?.let { plan ->
                    plans.add(plan)
                    t = plan.eventTime + 1L
                }
            }
        }
        return plans
    }

    fun flushAll(nowMs: Long): List<DispatchPlan> {
        return flushRange(0, MAX_POINTER_ID, nowMs)
    }

    fun clear() {
        active.clear()
        streamDownTime = 0L
    }

    private fun indexOfPointer(pointerId: Int): Int {
        for (i in active.indices) {
            if (active[i].pointerId == pointerId) return i
        }
        return -1
    }

    private fun monotonicEventTime(nowMs: Long): Long {
        val t = maxOf(nowMs, lastEventTime)
        lastEventTime = t
        return t
    }

    companion object {
        const val RESERVED_MA_CAMERA_ID = 0
        const val RESERVED_MA_CLICK_ID = 1
        const val RESERVED_MC_MOUSE_ID = KeyEventMetadata.MC_MOUSE_POINTER_ID
        const val VIRTUAL_TOUCH_POINTER_ID = KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID
        const val POINTER_ID_CAMERA = KeyEventMetadata.POINTER_ID_CAMERA
        const val POINTER_ID_VIRTUAL_CURSOR = KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR
        const val CAMERA_TOUCH_POINTER_ID = KeyEventMetadata.CAMERA_TOUCH_POINTER_ID
        const val MC_TOUCH_LMB_POINTER_ID = KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID
        const val MAPPED_LMB_POINTER_ID = KeyEventMetadata.MAPPED_LMB_POINTER_ID
        const val MAPPED_RMB_POINTER_ID = KeyEventMetadata.MAPPED_RMB_POINTER_ID
        const val MAPPED_MMB_POINTER_ID = KeyEventMetadata.MAPPED_MMB_POINTER_ID
        const val ACTIVE_TOUCH_PRESSURE = 1.0f
        const val ACTIVE_TOUCH_SIZE = 0.1f
        const val ACTIVE_TOUCH_MAJOR = 12f
        const val ACTIVE_TOUCH_MINOR = 12f
        const val MAX_POINTERS = 16
        const val MAX_POINTER_ID = 31
    }
}

/**
 * Zero-allocation Android [MotionEvent] builder & dispatcher backed by [VirtualPointerTable].
 * Pre-allocates `PointerProperties[]` and `PointerCoords[]` arrays for pointer counts `1..16` so
 * high-frequency 60–120Hz drags create zero per-frame garbage.
 */
class VirtualTouchMotionDispatcher(
    private val setDisplayIdMethod: Method? = null
) {
    private val lock = Any()
    private val table = VirtualPointerTable()

    private val propsByCount = Array(VirtualPointerTable.MAX_POINTERS + 1) { count ->
        Array(count) {
            MotionEvent.PointerProperties().apply {
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
    }
    private val coordsByCount = Array(VirtualPointerTable.MAX_POINTERS + 1) { count ->
        Array(count) {
            MotionEvent.PointerCoords().apply {
                pressure = VirtualPointerTable.ACTIVE_TOUCH_PRESSURE
                size = VirtualPointerTable.ACTIVE_TOUCH_SIZE
                touchMajor = VirtualPointerTable.ACTIVE_TOUCH_MAJOR
                touchMinor = VirtualPointerTable.ACTIVE_TOUCH_MINOR
            }
        }
    }

    @Volatile
    private var cachedTouchDeviceId: Int = 0

    @Volatile
    private var cachedTouchDeviceIdAtMs: Long = 0L

    private fun resolveTouchscreenDeviceId(nowMs: Long): Int {
        val lastAt = cachedTouchDeviceIdAtMs
        if (lastAt > 0L && (nowMs - lastAt) in 0L until 5_000L) {
            return cachedTouchDeviceId
        }
        val resolved = runCatching {
            val ids = InputDevice.getDeviceIds() ?: return@runCatching 0
            for (id in ids) {
                val dev = InputDevice.getDevice(id) ?: continue
                if (!dev.isVirtual && (dev.sources and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) {
                    return@runCatching id
                }
            }
            0
        }.getOrDefault(0)
        cachedTouchDeviceId = resolved
        cachedTouchDeviceIdAtMs = nowMs
        return resolved
    }

    fun isActive(pointerId: Int): Boolean = synchronized(lock) {
        table.isActive(pointerId)
    }

    fun down(
        pointerId: Int,
        x: Float,
        y: Float,
        nowMs: Long = SystemClock.uptimeMillis(),
        inject: (MotionEvent) -> Boolean
    ): Boolean = synchronized(lock) {
        val plan = table.down(pointerId, x, y, nowMs) ?: return@synchronized false
        val ok = emitPlanLocked(plan, inject)
        if (!ok) {
            // Roll back slot if initial dispatch failed so state never desyncs
            table.up(pointerId, x, y, nowMs + 1L)
        }
        ok
    }

    fun move(
        pointerId: Int,
        x: Float,
        y: Float,
        nowMs: Long = SystemClock.uptimeMillis(),
        inject: (MotionEvent) -> Boolean
    ): Boolean = synchronized(lock) {
        val plan = table.move(pointerId, x, y, nowMs) ?: return@synchronized false
        emitPlanLocked(plan, inject)
    }

    fun up(
        pointerId: Int,
        x: Float,
        y: Float,
        nowMs: Long = SystemClock.uptimeMillis(),
        inject: (MotionEvent) -> Boolean
    ): Boolean = synchronized(lock) {
        val plan = table.up(pointerId, x, y, nowMs) ?: return@synchronized true
        emitPlanLocked(plan, inject)
    }

    fun releaseAllPointers(
        nowMs: Long = SystemClock.uptimeMillis(),
        inject: (MotionEvent) -> Boolean
    ): Boolean = synchronized(lock) {
        val plans = table.flushAll(nowMs)
        var allOk = true
        for (i in plans.indices) {
            if (!emitPlanLocked(plans[i], inject)) {
                allOk = false
            }
        }
        allOk
    }

    fun clearLocalState() = synchronized(lock) {
        table.clear()
    }

    private fun emitPlanLocked(
        plan: VirtualPointerTable.DispatchPlan,
        inject: (MotionEvent) -> Boolean
    ): Boolean {
        val count = plan.pointerCount
        if (count !in 1..VirtualPointerTable.MAX_POINTERS) return false

        val props = propsByCount[count]
        val coords = coordsByCount[count]
        for (i in 0 until count) {
            val snap = plan.pointers[i]
            props[i].clear()
            props[i].id = snap.pointerId
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER
            val c = coords[i]
            c.clear()
            c.x = snap.x
            c.y = snap.y
            c.pressure = snap.pressure
            c.size = VirtualPointerTable.ACTIVE_TOUCH_SIZE
            c.touchMajor = VirtualPointerTable.ACTIVE_TOUCH_MAJOR
            c.touchMinor = VirtualPointerTable.ACTIVE_TOUCH_MINOR
        }

        val event = MotionEvent.obtain(
            plan.downTime,
            plan.eventTime,
            plan.action,
            count,
            props,
            coords,
            0, // metaState
            0, // buttonState
            1f,
            1f,
            resolveTouchscreenDeviceId(plan.eventTime),
            0, // edgeFlags
            InputDevice.SOURCE_TOUCHSCREEN,
            0  // flags
        )
        runCatching {
            setDisplayIdMethod?.invoke(event, Display.DEFAULT_DISPLAY)
        }
        return try {
            inject(event)
        } finally {
            event.recycle()
        }
    }
}
