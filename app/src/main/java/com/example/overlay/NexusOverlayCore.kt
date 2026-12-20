package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import com.example.input.MonitorMotionTracker
import kotlin.math.roundToInt

/**
 * Layer 3: Always-on-top, non-focusable, pass-through virtual cursor overlay for Mode C (`M-C`).
 *
 * - Strictly mounted with `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN |
 *   FLAG_LAYOUT_NO_LIMITS` and `PixelFormat.TRANSLUCENT` so it NEVER steals keyboard focus or
 *   blocks finger touches / injected touchscreen clicks.
 * - Arrow tip sits pixel-exact at `(0, 0)` of the `ImageView`, so `translationX`/`translationY`
 *   places the hotspot directly on `(cursorX, cursorY)`.
 * - All view mutations execute strictly on `Handler(Looper.getMainLooper())`.
 * - Recovers cleanly if a previous re-attach left a detached container reference.
 */
class NexusCursorOverlay(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var containerView: FrameLayout? = null
    private var cursorImageView: ImageView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var cursorBitmap: Bitmap? = null

    private var screenWidthPx: Int = 1920
    private var screenHeightPx: Int = 1080
    private var cursorSizeDp: Float = 24f

    @Volatile
    private var pendingX: Float = 960f

    @Volatile
    private var pendingY: Float = 540f

    @Volatile
    private var pendingVisible: Boolean = false

    @Volatile
    private var isDestroyed: Boolean = false

    @Volatile
    private var postScheduled: Boolean = false

    private val applyFrameRunnable = Runnable {
        postScheduled = false
        applyFrameNow()
    }

    private fun applyFrameNow() {
        if (isDestroyed) return
        val container = containerView ?: return
        val img = cursorImageView ?: return
        val targetVis = if (pendingVisible) View.VISIBLE else View.GONE
        if (container.visibility != targetVis) {
            container.visibility = targetVis
        }
        if (img.visibility != targetVis) {
            img.visibility = targetVis
        }
        if (pendingVisible) {
            val maxX = (screenWidthPx - 1).coerceAtLeast(1).toFloat()
            val maxY = (screenHeightPx - 1).coerceAtLeast(1).toFloat()
            img.alpha = 1f
            img.translationX = pendingX.coerceIn(0f, maxX)
            img.translationY = pendingY.coerceIn(0f, maxY)
        }
    }

    fun attachIfNeeded(screenW: Int, screenH: Int, cursorSizeDp: Float) {
        if (isDestroyed) return
        screenWidthPx = screenW.coerceAtLeast(1)
        screenHeightPx = screenH.coerceAtLeast(1)
        this.cursorSizeDp = cursorSizeDp.coerceIn(14f, 64f)

        val existing = containerView
        if (existing != null) {
            if (existing.isAttachedToWindow) {
                updateSizeInternal(this.cursorSizeDp)
                return
            }
            clearDetachedState()
        }

        val sizePx = dpToCursorPx(this.cursorSizeDp)
        val bmp = buildCrispArrowBitmap(sizePx)
        cursorBitmap = bmp

        val img = ImageView(context).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_XY
            alpha = 1f
            visibility = if (pendingVisible) View.VISIBLE else View.GONE
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            isEnabled = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.TOP or Gravity.START)
        }

        val container = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            alpha = 1f
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = if (pendingVisible) View.VISIBLE else View.GONE
            addView(img)
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            title = "NexusMC_Cursor"
        }

        val added = runCatching {
            windowManager.addView(container, params)
            true
        }.getOrDefault(false)

        if (added) {
            containerView = container
            cursorImageView = img
            windowParams = params
            if (Looper.myLooper() == Looper.getMainLooper()) {
                applyFrameNow()
            } else {
                scheduleMainUpdate()
            }
        } else {
            cursorBitmap = null
            bmp.recycle()
        }
    }

    fun show(x: Float, y: Float, sizeDp: Float, screenW: Int, screenH: Int) {
        if (isDestroyed) return
        screenWidthPx = screenW.coerceAtLeast(1)
        screenHeightPx = screenH.coerceAtLeast(1)
        pendingX = x.coerceIn(0f, (screenWidthPx - 1).coerceAtLeast(1).toFloat())
        pendingY = y.coerceIn(0f, (screenHeightPx - 1).coerceAtLeast(1).toFloat())
        pendingVisible = true
        if (Looper.myLooper() == Looper.getMainLooper()) {
            attachIfNeeded(screenWidthPx, screenHeightPx, sizeDp)
            applyFrameNow()
        } else {
            mainHandler.post {
                if (!isDestroyed) {
                    attachIfNeeded(screenWidthPx, screenHeightPx, sizeDp)
                    applyFrameNow()
                }
            }
        }
    }

    fun hide() {
        if (isDestroyed) return
        pendingVisible = false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyFrameNow()
        } else {
            scheduleMainUpdate()
        }
    }

    fun updatePosition(x: Float, y: Float) {
        if (isDestroyed) return
        pendingX = x.coerceIn(0f, (screenWidthPx - 1).coerceAtLeast(1).toFloat())
        pendingY = y.coerceIn(0f, (screenHeightPx - 1).coerceAtLeast(1).toFloat())
        scheduleMainUpdate()
    }

    fun onScreenDimensionsChanged(screenW: Int, screenH: Int) {
        if (isDestroyed) return
        screenWidthPx = screenW.coerceAtLeast(1)
        screenHeightPx = screenH.coerceAtLeast(1)
        pendingX = pendingX.coerceIn(0f, (screenWidthPx - 1).coerceAtLeast(1).toFloat())
        pendingY = pendingY.coerceIn(0f, (screenHeightPx - 1).coerceAtLeast(1).toFloat())
        scheduleMainUpdate()
    }

    fun ensureOnTop() {
        if (isDestroyed) return
        val container = containerView ?: return
        val params = windowParams ?: return
        if (container.isAttachedToWindow) {
            runCatching { windowManager.removeViewImmediate(container) }
                .onFailure { runCatching { windowManager.removeView(container) } }
        }
        val reAdded = runCatching {
            windowManager.addView(container, params)
            true
        }.getOrDefault(false)
        if (!reAdded) {
            clearDetachedState()
        } else {
            applyFrameNow()
        }
    }

    fun destroy() {
        isDestroyed = true
        pendingVisible = false
        mainHandler.removeCallbacks(applyFrameRunnable)
        postScheduled = false
        val container = containerView
        containerView = null
        cursorImageView = null
        windowParams = null
        if (container != null) {
            runCatching { windowManager.removeViewImmediate(container) }
                .onFailure { runCatching { windowManager.removeView(container) } }
        }
        cursorBitmap?.recycle()
        cursorBitmap = null
    }

    private fun clearDetachedState() {
        containerView = null
        cursorImageView = null
        windowParams = null
        cursorBitmap?.recycle()
        cursorBitmap = null
    }

    private fun scheduleMainUpdate() {
        if (postScheduled || isDestroyed) return
        postScheduled = true
        mainHandler.post(applyFrameRunnable)
    }

    private fun updateSizeInternal(sizeDp: Float) {
        val img = cursorImageView ?: return
        val sizePx = dpToCursorPx(sizeDp)
        val oldBmp = cursorBitmap
        val newBmp = buildCrispArrowBitmap(sizePx)
        cursorBitmap = newBmp
        img.setImageBitmap(newBmp)
        val lp = img.layoutParams as? FrameLayout.LayoutParams
        if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
            lp.width = sizePx
            lp.height = sizePx
            img.layoutParams = lp
        }
        oldBmp?.recycle()
    }

    private fun dpToCursorPx(sizeDp: Float): Int {
        return (sizeDp.coerceIn(14f, 64f) * density).roundToInt().coerceAtLeast(24)
    }

    /**
     * Draws a crisp white pointer arrow with black border and tip anchored at `(0, 0)` so
     * `translationX`/`translationY` places the click hotspot exactly under `(cursorX, cursorY)`.
     */
    private fun buildCrispArrowBitmap(sizePx: Int): Bitmap {
        val w = sizePx.coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val scale = w / 28f

        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 21.0f * scale)
            lineTo(5.6f * scale, 16.0f * scale)
            lineTo(9.8f * scale, 24.4f * scale)
            lineTo(13.0f * scale, 22.8f * scale)
            lineTo(8.8f * scale, 14.5f * scale)
            lineTo(16.2f * scale, 14.5f * scale)
            close()
        }

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.0f * scale
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(120, 0, 0, 0)
        }
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.9f * scale
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.BLACK
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }

        canvas.drawPath(path, shadowPaint)
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, outlinePaint)
        return bmp
    }
}

/**
 * Layer 1 Tier C fallback surface restored from early Neon commit `e8bb1e8` (`McTouchInputSurfaceView`).
 *
 * Mounted ONLY when both Tier A (`/dev/input`) and Tier B (`IInputManager.monitorGestureInput`)
 * fail to initialize (`CORE_INIT: tier=C_NEEDED`).
 * - Always keeps `FLAG_NOT_FOCUSABLE` (NO `requestPointerCapture()`, so keyboard focus is never stolen).
 * - Filters out Nexus injected pointer IDs (`20`, `21`, `11`, `12`, `13`).
 * - Supports temporary pass-through (`FLAG_NOT_TOUCHABLE`) during injected clicks so taps hit the
 *   game window underneath cleanly.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class NexusTierCFallbackSurface(
    context: Context,
    private val onMouseDelta: (dx: Int, dy: Int) -> Unit,
    private val onMouseButton: (button: Int, isDown: Boolean) -> Unit
) : View(context) {

    private var hasLastPos = false
    private var lastX = 0f
    private var lastY = 0f
    private var accumX = 0f
    private var accumY = 0f
    private var lastButtonState = 0

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        setBackgroundColor(Color.TRANSPARENT)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (handlePhysicalMouse(event)) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (handlePhysicalMouse(event)) return true
        return false
    }

    private fun handlePhysicalMouse(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        for (i in 0 until event.pointerCount) {
            if (MonitorMotionTracker.isInjectedNexusPointerId(event.getPointerId(i))) {
                return false
            }
        }
        val relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        val relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        val dx: Float
        val dy: Float
        if (relX != 0f || relY != 0f) {
            dx = relX
            dy = relY
            lastX = event.x
            lastY = event.y
            hasLastPos = true
        } else if (hasLastPos) {
            dx = event.x - lastX
            dy = event.y - lastY
            lastX = event.x
            lastY = event.y
        } else {
            dx = 0f
            dy = 0f
            lastX = event.x
            lastY = event.y
            hasLastPos = true
        }

        if (dx.isFinite() && dy.isFinite() && (dx != 0f || dy != 0f)) {
            accumX += dx
            accumY += dy
            val ix = accumX.toInt()
            val iy = accumY.toInt()
            if (ix != 0 || iy != 0) {
                accumX -= ix
                accumY -= iy
                onMouseDelta(ix, iy)
            }
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                if (event.actionButton == MotionEvent.BUTTON_PRIMARY ||
                    event.actionButton == MotionEvent.BUTTON_SECONDARY
                ) {
                    onMouseButton(event.actionButton, true)
                }
                lastButtonState = event.buttonState
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                if (event.actionButton == MotionEvent.BUTTON_PRIMARY ||
                    event.actionButton == MotionEvent.BUTTON_SECONDARY
                ) {
                    onMouseButton(event.actionButton, false)
                }
                lastButtonState = event.buttonState
            }
            else -> {
                val btnState = event.buttonState
                val prevP = (lastButtonState and MotionEvent.BUTTON_PRIMARY) != 0
                val nextP = (btnState and MotionEvent.BUTTON_PRIMARY) != 0
                if (prevP != nextP) onMouseButton(MotionEvent.BUTTON_PRIMARY, nextP)
                val prevS = (lastButtonState and MotionEvent.BUTTON_SECONDARY) != 0
                val nextS = (btnState and MotionEvent.BUTTON_SECONDARY) != 0
                if (prevS != nextS) onMouseButton(MotionEvent.BUTTON_SECONDARY, nextS)
                lastButtonState = btnState
            }
        }
        return true
    }

    companion object {
        fun buildWindowParams(passThrough: Boolean): WindowManager.LayoutParams {
            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            if (passThrough) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                title = "NexusMC_TierCFallback"
            }
        }
    }
}
