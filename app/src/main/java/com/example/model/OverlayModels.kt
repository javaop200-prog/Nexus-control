package com.example.model

import android.view.KeyEvent
import com.squareup.moshi.JsonClass
import java.util.UUID

enum class ControlType {
    BUTTON,
    MACRO,
    JOYSTICK,
    DRAWER
}

enum class MacroExecutionMode {
    SIMULTANEOUS,
    SEQUENTIAL
}

enum class DrawerOrientation {
    VERTICAL,
    HORIZONTAL
}

enum class JoystickShape {
    SQUARE,
    ROUND;

    /**
     * Computes normalized joystick X/Y axis values in [-1f, 1f] and effective magnitude:
     * - [SQUARE]: independent axial clamping (`coerceIn(-1f, 1f)`) so diagonal corner drags
     *   output full X and Y simultaneously, with Chebyshev magnitude `max(|x|, |y|)`.
     * - [ROUND]: radial distance clamping inside the circle, with Euclidean magnitude `hypot(x, y)`.
     */
    fun computeAxes(dx: Float, dy: Float, halfExtent: Float): JoystickAxisSample {
        val safeExtent = halfExtent.coerceAtLeast(1f)
        return when (this) {
            SQUARE -> {
                val nx = (dx / safeExtent).coerceIn(-1f, 1f)
                val ny = (dy / safeExtent).coerceIn(-1f, 1f)
                JoystickAxisSample(
                    normX = nx,
                    normY = ny,
                    magnitude = maxOf(kotlin.math.abs(nx), kotlin.math.abs(ny))
                )
            }
            ROUND -> {
                val dist = kotlin.math.hypot(dx, dy)
                val clamped = dist.coerceAtMost(safeExtent)
                val scale = if (dist > 0.001f) clamped / dist else 0f
                val nx = ((dx * scale) / safeExtent).coerceIn(-1f, 1f)
                val ny = ((dy * scale) / safeExtent).coerceIn(-1f, 1f)
                JoystickAxisSample(
                    normX = nx,
                    normY = ny,
                    magnitude = kotlin.math.hypot(nx, ny)
                )
            }
        }
    }
}

data class JoystickAxisSample(
    val normX: Float,
    val normY: Float,
    val magnitude: Float
)

enum class InputBackendPreference {
    AUTO,
    SHIZUKU,
    ACCESSIBILITY
}

object MouseKeyCodes {
    const val KEY_NONE = 0
    const val MOUSE_LMB = -1001
    const val MOUSE_RMB = -1002
    const val MOUSE_MMB = -1003
    const val MOUSE_SCROLL_UP = -1004
    const val MOUSE_SCROLL_DOWN = -1005
    const val TOGGLE_VIRTUAL_CURSOR = -1006

    fun isMouseAction(code: Int): Boolean = code in MOUSE_SCROLL_DOWN..MOUSE_LMB
}

@JsonClass(generateAdapter = true)
data class MacroSlot(
    val keyCode: Int = KeyEvent.KEYCODE_SPACE,
    val delayMs: Int = 0,
    val useCustomDelay: Boolean = false
)

@JsonClass(generateAdapter = true)
data class OverlayControl(
    val id: String = UUID.randomUUID().toString(),
    val type: ControlType = ControlType.BUTTON,
    val name: String = "Key",
    val keyCode: Int = KeyEvent.KEYCODE_SPACE,
    val extraKeyCodes: List<Int> = emptyList(),
    val macroSlots: List<MacroSlot> = emptyList(),
    val macroExecutionMode: MacroExecutionMode = MacroExecutionMode.SIMULTANEOUS,
    val simultaneousMode: Boolean? = null,
    val macroDelayMs: Int = 0,
    val xExpression: String = "120",
    val yExpression: String = "120",
    val widthDp: Float = 56f,
    val heightDp: Float = 56f,
    val opacity: Int = 85,
    val bgArgb: String = "#4D000000",
    val strokeArgb: String = "#FFFFFFFF",
    val swipeable: Boolean = false,
    val isToggle: Boolean = false,
    val cornerRadiusDp: Float = 8f,
    val autoSprint: Boolean = true,
    val sprintKeyCode: Int = KeyEvent.KEYCODE_CTRL_LEFT,
    val deadzone: Float = 0.22f,
    val joystickShape: JoystickShape = JoystickShape.SQUARE,
    val drawerOrientation: DrawerOrientation = DrawerOrientation.VERTICAL,
    val children: List<OverlayControl> = emptyList()
) {
    /**
     * Resolves whether this macro fires in zero-latency simultaneous mode.
     * Falls back to [macroExecutionMode] for backward compatibility with older saved profiles
     * that did not store `simultaneousMode`.
     */
    fun isSimultaneousMode(): Boolean =
        simultaneousMode ?: (macroExecutionMode == MacroExecutionMode.SIMULTANEOUS)

    fun effectiveMacroExecutionMode(): MacroExecutionMode =
        if (isSimultaneousMode()) MacroExecutionMode.SIMULTANEOUS else MacroExecutionMode.SEQUENTIAL

    fun effectiveMacroDelayMs(): Int =
        if (isSimultaneousMode()) 0 else macroDelayMs.coerceIn(0, MAX_MACRO_DELAY_MS)

    /**
     * Resolves the active macro key-mapping slots for this control, strictly capped at
     * [MAX_MACRO_SLOTS] (4) slots with delays clamped to 0..[MAX_MACRO_DELAY_MS] (500ms).
     * When [isSimultaneousMode] is true, all delays resolve to `0ms`.
     * When sequential, slots without [MacroSlot.useCustomDelay] inherit [macroDelayMs]
     * (falling back to any non-zero slot delay on legacy profiles).
     */
    fun effectiveMacroSlots(): List<MacroSlot> {
        val simultaneous = isSimultaneousMode()
        val globalDelay = effectiveMacroDelayMs()
        if (macroSlots.isNotEmpty()) {
            return macroSlots
                .take(MAX_MACRO_SLOTS)
                .mapIndexed { idx, slot ->
                    val resolvedDelay = when {
                        simultaneous || idx == 0 -> 0
                        slot.useCustomDelay -> slot.delayMs.coerceIn(0, MAX_MACRO_DELAY_MS)
                        globalDelay > 0 -> globalDelay
                        else -> slot.delayMs.coerceIn(0, MAX_MACRO_DELAY_MS)
                    }
                    slot.copy(delayMs = resolvedDelay)
                }
        }
        val fallbackCodes = buildList {
            if (keyCode != MouseKeyCodes.KEY_NONE) add(keyCode)
            extraKeyCodes.forEach { if (it != MouseKeyCodes.KEY_NONE) add(it) }
        }.take(MAX_MACRO_SLOTS)
        return fallbackCodes.mapIndexed { idx, code ->
            MacroSlot(
                keyCode = code,
                delayMs = if (simultaneous || idx == 0) 0 else globalDelay
            )
        }
    }

    fun isMacroEnabled(): Boolean =
        type == ControlType.MACRO || macroSlots.size > 1 || extraKeyCodes.isNotEmpty()

    companion object {
        const val MAX_MACRO_SLOTS = 4
        const val MAX_MACRO_DELAY_MS = 500
    }
}

@JsonClass(generateAdapter = true)
data class ControlProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val isBuiltIn: Boolean = false,
    val schemaVersion: Int = 1,
    val updatedAt: Long = System.currentTimeMillis(),
    val controls: List<OverlayControl> = emptyList()
)

enum class CursorMode {
    CAMERA,
    VISIBLE
}

enum class CameraLookMode(
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    NATIVE_MOUSE(
        displayName = "Native Mouse Mode (Classic)",
        shortLabel = "Mode A: Mouse",
        description = "Smooth relative mouse & pointer-capture camera look for native keyboard/mouse games (Minecraft)"
    ),
    TOUCH_DRAG(
        displayName = "Universal Touch-Drag Mode",
        shortLabel = "Mode B: Touch",
        description = "Anti-fluctuation right-half virtual touch-drag for touch-based 3D games (Roblox)"
    )
}

enum class OverlayInputMode(
    val badgeLabel: String,
    val displayName: String,
    val cursorMode: CursorMode,
    val cameraLookMode: CameraLookMode?
) {
    MODE_A_NATIVE_MOUSE(
        badgeLabel = "M-A",
        displayName = "Native Mouse Mode",
        cursorMode = CursorMode.CAMERA,
        cameraLookMode = CameraLookMode.NATIVE_MOUSE
    ),
    MODE_B_TOUCH_DRAG(
        badgeLabel = "M-B",
        displayName = "Universal Touch-Drag Mode",
        cursorMode = CursorMode.CAMERA,
        cameraLookMode = CameraLookMode.TOUCH_DRAG
    ),
    MODE_C_VIRTUAL_MOUSE(
        badgeLabel = "M-C",
        displayName = "Normal Virtual Mouse Mode",
        cursorMode = CursorMode.VISIBLE,
        cameraLookMode = null
    );

    fun next(): OverlayInputMode = when (this) {
        MODE_A_NATIVE_MOUSE -> MODE_B_TOUCH_DRAG
        MODE_B_TOUCH_DRAG -> MODE_C_VIRTUAL_MOUSE
        MODE_C_VIRTUAL_MOUSE -> MODE_A_NATIVE_MOUSE
    }
}

enum class AppTheme(
    val displayName: String,
    val subtitle: String
) {
    MONOCHROME(
        displayName = "Black & White",
        subtitle = "Default matte obsidian & crisp monochrome"
    ),
    NEON_GREEN(
        displayName = "Neon Green",
        subtitle = "Emerald glow & deep forest obsidian"
    ),
    CRIMSON_ORANGE(
        displayName = "Crimson Orange",
        subtitle = "Blazing coral-orange gradient & ember dark"
    ),
    CYBER_PURPLE(
        displayName = "Cyber Purple",
        subtitle = "Electric magenta-violet glow & void dark"
    ),
    ARCTIC_CYAN(
        displayName = "Arctic Cyan",
        subtitle = "Glacial cyan glow & deep abyssal slate"
    )
}

data class OverlaySettings(
    val activeProfileId: String = "default",
    val appTheme: AppTheme = AppTheme.MONOCHROME,
    val cameraSensitivity: Float = 1.0f,
    val sensitivityXMultiplier: Float = 1.0f,
    val sensitivityYMultiplier: Float = 1.0f,
    val virtualCursorEnabled: Boolean = false,
    val cursorMode: CursorMode = CursorMode.CAMERA,
    val cameraLookMode: CameraLookMode = CameraLookMode.NATIVE_MOUSE,
    val virtualCursorSpeed: Float = 1.0f,
    val virtualCursorSizeDp: Float = 24f,
    val mouseAccelerationEnabled: Boolean = true,
    val mouseAccelerationStrength: Float = 1.0f,
    val cameraSmoothing: Float = 0.45f,
    val lmbCpsUnlimited: Boolean = true,
    val lmbMaxCps: Int = 20,
    val rmbCpsUnlimited: Boolean = true,
    val rmbMaxCps: Int = 20,
    val swipeThresholdDp: Float = 12f,
    val gridSnapEnabled: Boolean = true,
    val gridSnapSizeDp: Int = 8,
    val preferredBackend: InputBackendPreference = InputBackendPreference.AUTO,
    val savedLaunchPackages: List<String> = emptyList()
) {
    fun resolveOverlayInputMode(): OverlayInputMode = when {
        cursorMode == CursorMode.VISIBLE -> OverlayInputMode.MODE_C_VIRTUAL_MOUSE
        cameraLookMode == CameraLookMode.TOUCH_DRAG -> OverlayInputMode.MODE_B_TOUCH_DRAG
        else -> OverlayInputMode.MODE_A_NATIVE_MOUSE
    }

    /**
     * Resolves the runtime input routing policy cleanly isolating:
     *  - Minecraft Native Mouse (Mode A): untouched relative mouse look (`NATIVE_MOUSE`).
     *  - Universal PC-Mode Camera Orbit (Mode B): strictly `SOURCE_MOUSE` / `TOOL_TYPE_MOUSE`
     *    right-click orbit drag (zero `SOURCE_TOUCHSCREEN` / `TOOL_TYPE_FINGER` injection).
     *  - Normal Cursor (Mode C) & Keyboard Mode (`!virtualCursorEnabled`): suppresses background
     *    touch-drag injection while routing pointer events cleanly via `SOURCE_MOUSE`.
     */
    fun resolveInputRoutingPolicy(
        isEditMode: Boolean = false,
        isHudVisible: Boolean = true
    ): OverlayInputRoutingPolicy {
        val cursorActive = !isEditMode && isHudVisible && virtualCursorEnabled
        val isCameraActive = cursorActive && cursorMode == CursorMode.CAMERA
        val minecraftNativeMouse = isCameraActive && cameraLookMode == CameraLookMode.NATIVE_MOUSE
        val universalMbMouseOrbit = isCameraActive && cameraLookMode == CameraLookMode.TOUCH_DRAG
        return OverlayInputRoutingPolicy(
            isMinecraftNativeMouseActive = minecraftNativeMouse,
            universalTouchDragEnabled = universalMbMouseOrbit,
            suppressBackgroundTouchDrag = true,
            suppressMouseEventsForTouchCamera = false,
            useSourceMousePointers = true
        )
    }

    companion object {
        const val MIN_MOUSE_CPS = 1
        const val MAX_MOUSE_CPS = 50
    }
}

data class OverlayInputRoutingPolicy(
    val isMinecraftNativeMouseActive: Boolean,
    val universalTouchDragEnabled: Boolean,
    val suppressBackgroundTouchDrag: Boolean,
    val suppressMouseEventsForTouchCamera: Boolean,
    val useSourceMousePointers: Boolean
)
