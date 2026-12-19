package com.example.ui.hud

import android.view.KeyEvent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.input.InputDispatcher
import com.example.model.ControlType
import com.example.model.DrawerOrientation
import com.example.model.JoystickShape
import com.example.model.KeyMappingCatalog
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.OverlayControl
import com.example.model.OverlaySettings
import com.example.ui.theme.DefaultControlFill
import com.example.ui.theme.DefaultControlStroke
import com.example.ui.theme.EditModeHighlight
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MintCyan
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.TacticalAzure
import com.example.ui.theme.TextPrimary
import com.example.util.ColorUtils
import com.example.util.ExpressionEvaluator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToInt

private data class ResolvedControlLayout(
    val control: OverlayControl,
    val rectPx: Rect,
    val isDrawerChild: Boolean = false
)

private sealed interface PointerBinding {
    data class Button(
        val controlId: String,
        val keyCode: Int,
        val extraKeyCodes: List<Int>,
        val isMacro: Boolean,
        val macroSlots: List<MacroSlot>,
        val macroExecutionMode: MacroExecutionMode,
        val swipeable: Boolean,
        val isToggle: Boolean,
        val startPosition: Offset,
        val hasEnteredSwipeChain: Boolean = false
    ) : PointerBinding

    /** Finger originated on a swipeable button and slid into empty space; re-triggers on entering another swipeable button. */
    data object SwipeEmpty : PointerBinding

    data class Joystick(
        val control: OverlayControl,
        val center: Offset,
        val radiusPx: Float,
        val activeKeys: Set<Int>
    ) : PointerBinding

    data class DrawerToggle(val controlId: String) : PointerBinding
    data class BackgroundDrag(val lastPosition: Offset) : PointerBinding
}

@Composable
fun OverlayHudCanvas(
    controls: List<OverlayControl>,
    settings: OverlaySettings,
    isEditMode: Boolean,
    isHudVisible: Boolean,
    inputDispatcher: InputDispatcher,
    enableBackgroundTouchLook: Boolean,
    onCameraLookDelta: (Float, Float) -> Unit = { _, _ -> },
    onControlTappedInEdit: (OverlayControl) -> Unit,
    onControlMovedInEdit: (controlId: String, newXExpr: String, newYExpr: String) -> Unit,
    selectedControlIds: Set<String> = emptySet(),
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    val pressedControlIds = remember { mutableStateMapOf<String, Boolean>() }
    val toggledControlIds = remember { mutableStateMapOf<String, Boolean>() }
    val expandedDrawerIds = remember { mutableStateMapOf<String, Boolean>() }
    var drawerVersion by remember { mutableIntStateOf(0) }
    val joystickKnobOffsets = remember { mutableStateMapOf<String, Offset>() }

    var cursorInitialized by remember { mutableStateOf(false) }
    var cursorX by remember { mutableFloatStateOf(0f) }
    var cursorY by remember { mutableFloatStateOf(0f) }
    var draggingControlId by remember { mutableStateOf<String?>(null) }
    var draggingCoordsLabel by remember { mutableStateOf<String?>(null) }

    val latestControls by rememberUpdatedState(controls)
    val latestSettings by rememberUpdatedState(settings)
    val latestEditMode by rememberUpdatedState(isEditMode)
    val latestHudVisible by rememberUpdatedState(isHudVisible)
    val latestBgLook by rememberUpdatedState(enableBackgroundTouchLook)
    val latestOnLook by rememberUpdatedState(onCameraLookDelta)

    // Ensure no stuck keys or pointers when switching modes, leaving Play Mode, or disposing HUD
    DisposableEffect(
        isEditMode,
        isHudVisible,
        settings.virtualCursorEnabled,
        settings.cursorMode,
        settings.cameraLookMode
    ) {
        inputDispatcher.releaseAll()
        pressedControlIds.clear()
        toggledControlIds.clear()
        joystickKnobOffsets.clear()
        onDispose {
            inputDispatcher.releaseAll()
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenWidthDp = maxWidth.value
        val screenHeightDp = maxHeight.value
        val screenWidthPx = with(density) { maxWidth.toPx() }
        val screenHeightPx = with(density) { maxHeight.toPx() }

        LaunchedEffect(screenWidthPx, screenHeightPx) {
            if (screenWidthPx > 0f && screenHeightPx > 0f) {
                if (!cursorInitialized) {
                    cursorX = screenWidthPx * 0.5f
                    cursorY = screenHeightPx * 0.5f
                    cursorInitialized = true
                } else {
                    cursorX = cursorX.coerceIn(0f, screenWidthPx)
                    cursorY = cursorY.coerceIn(0f, screenHeightPx)
                }
            }
        }

        // Resolve all control rectangles dynamically from responsive math expressions
        val resolvedLayouts = remember(
            controls,
            screenWidthDp,
            screenHeightDp,
            drawerVersion,
            isEditMode
        ) {
            buildList {
                controls.forEach { ctrl ->
                    val evalCtx = ExpressionEvaluator.Context(
                        screenWidthDp = screenWidthDp,
                        screenHeightDp = screenHeightDp,
                        controlWidthDp = ctrl.widthDp,
                        controlHeightDp = ctrl.heightDp,
                        density = density.density
                    )
                    val xDp = ExpressionEvaluator.evaluateOrDefault(ctrl.xExpression, evalCtx, 40f)
                        .coerceIn(0f, (screenWidthDp - ctrl.widthDp).coerceAtLeast(0f))
                    val yDp = ExpressionEvaluator.evaluateOrDefault(ctrl.yExpression, evalCtx, 40f)
                        .coerceIn(0f, (screenHeightDp - ctrl.heightDp).coerceAtLeast(0f))

                    val leftPx = with(density) { xDp.dp.toPx() }
                    val topPx = with(density) { yDp.dp.toPx() }
                    val widthPx = with(density) { ctrl.widthDp.dp.toPx() }
                    val heightPx = with(density) { ctrl.heightDp.dp.toPx() }
                    val parentRect = Rect(leftPx, topPx, leftPx + widthPx, topPx + heightPx)

                    add(ResolvedControlLayout(ctrl, parentRect, isDrawerChild = false))

                    // Render expanded drawer children in Play Mode (or preview if expanded in Edit Mode)
                    if (ctrl.type == ControlType.DRAWER && (expandedDrawerIds[ctrl.id] == true)) {
                        val gapPx = with(density) { 4.dp.toPx() }
                        val flipUp = ctrl.drawerOrientation == DrawerOrientation.VERTICAL &&
                            (topPx + heightPx + ctrl.children.size * (heightPx + gapPx) > screenHeightPx)
                        val flipLeft = ctrl.drawerOrientation == DrawerOrientation.HORIZONTAL &&
                            (leftPx + widthPx + ctrl.children.size * (widthPx + gapPx) > screenWidthPx)

                        var cursorOffsetX = if (ctrl.drawerOrientation == DrawerOrientation.HORIZONTAL) {
                            if (flipLeft) leftPx - gapPx else leftPx + widthPx + gapPx
                        } else {
                            leftPx
                        }
                        var cursorOffsetY = if (ctrl.drawerOrientation == DrawerOrientation.VERTICAL) {
                            if (flipUp) topPx - gapPx else topPx + heightPx + gapPx
                        } else {
                            topPx
                        }

                        ctrl.children.forEach { child ->
                            val cW = with(density) { child.widthDp.dp.toPx() }
                            val cH = with(density) { child.heightDp.dp.toPx() }
                            val childLeft = if (ctrl.drawerOrientation == DrawerOrientation.HORIZONTAL && flipLeft) {
                                cursorOffsetX - cW
                            } else {
                                cursorOffsetX
                            }
                            val childTop = if (ctrl.drawerOrientation == DrawerOrientation.VERTICAL && flipUp) {
                                cursorOffsetY - cH
                            } else {
                                cursorOffsetY
                            }
                            add(
                                ResolvedControlLayout(
                                    control = child,
                                    rectPx = Rect(childLeft, childTop, childLeft + cW, childTop + cH),
                                    isDrawerChild = true
                                )
                            )
                            if (ctrl.drawerOrientation == DrawerOrientation.VERTICAL) {
                                cursorOffsetY = if (flipUp) childTop - gapPx else childTop + cH + gapPx
                            } else {
                                cursorOffsetX = if (flipLeft) childLeft - gapPx else childLeft + cW + gapPx
                            }
                        }
                    }
                }
            }
        }

        val latestLayouts by rememberUpdatedState(resolvedLayouts)

        // Subtle snap grid overlay in Edit Mode
        if (isEditMode && settings.gridSnapEnabled) {
            val stepPx = with(density) { settings.gridSnapSizeDp.dp.toPx() * 2f }.coerceAtLeast(16f)
            val gridColor = MintCyan.copy(alpha = 0.08f)
            Canvas(modifier = Modifier.fillMaxSize()) {
                var x = stepPx
                while (x < size.width) {
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += stepPx
                }
                var y = stepPx
                while (y < size.height) {
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += stepPx
                }
            }
        }

        // Play Mode unified multi-touch & swipe-to-activate layer
        if (!isEditMode && isHudVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(screenWidthPx, screenHeightPx) {
                        val activePointers = mutableMapOf<PointerId, PointerBinding>()

                        fun findHit(pos: Offset, swipeableOnly: Boolean = false): ResolvedControlLayout? {
                            val list = latestLayouts
                            for (i in list.indices.reversed()) {
                                val item = list[i]
                                if (item.rectPx.contains(pos)) {
                                    if (!swipeableOnly || ((item.control.type == ControlType.BUTTON || item.control.type == ControlType.MACRO) && item.control.swipeable)) {
                                        return item
                                    }
                                }
                            }
                            return null
                        }

                        fun updateJoystickKeys(binding: PointerBinding.Joystick, pos: Offset): PointerBinding.Joystick {
                            val dx = pos.x - binding.center.x
                            val dy = pos.y - binding.center.y
                            val sample = binding.control.joystickShape.computeAxes(dx, dy, binding.radiusPx)
                            val normX = sample.normX
                            val normY = sample.normY
                            joystickKnobOffsets[binding.control.id] = Offset(normX, normY)

                            val deadzone = binding.control.deadzone.coerceIn(0.08f, 0.5f)
                            val mag = sample.magnitude
                            val desired = mutableSetOf<Int>()
                            if (mag >= deadzone) {
                                if (normY < -deadzone * 0.7f) desired += KeyEvent.KEYCODE_W
                                if (normY > deadzone * 0.7f) desired += KeyEvent.KEYCODE_S
                                if (normX < -deadzone * 0.7f) desired += KeyEvent.KEYCODE_A
                                if (normX > deadzone * 0.7f) desired += KeyEvent.KEYCODE_D
                                if (binding.control.autoSprint && mag >= 0.86f && normY < -0.45f) {
                                    desired += binding.control.sprintKeyCode
                                }
                            }

                            // Release no-longer-active directions, press newly active directions
                            (binding.activeKeys - desired).forEach { released ->
                                inputDispatcher.sendControlAction(released, pressed = false, sourceTag = "Joystick")
                            }
                            (desired - binding.activeKeys).forEach { pressedKey ->
                                val tag = if (pressedKey == binding.control.sprintKeyCode) "Auto-Sprint" else "Joystick"
                                inputDispatcher.sendControlAction(pressedKey, pressed = true, sourceTag = tag)
                            }
                            return binding.copy(activeKeys = desired)
                        }

                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (latestEditMode || !latestHudVisible) continue

                                event.changes.forEach { change ->
                                    val pid = change.id
                                    val pos = change.position

                                    // Pointer DOWN
                                    if (change.pressed && !change.previousPressed) {
                                        val hit = findHit(pos)
                                        if (hit != null) {
                                            change.consume()
                                            when (hit.control.type) {
                                                ControlType.JOYSTICK -> {
                                                    val center = hit.rectPx.center
                                                    val radius = (minOf(hit.rectPx.width, hit.rectPx.height) * 0.45f).coerceAtLeast(16f)
                                                    val initial = PointerBinding.Joystick(hit.control, center, radius, emptySet())
                                                    pressedControlIds[hit.control.id] = true
                                                    activePointers[pid] = updateJoystickKeys(initial, pos)
                                                }
                                                ControlType.DRAWER -> {
                                                    val currentlyOpen = expandedDrawerIds[hit.control.id] == true
                                                    expandedDrawerIds[hit.control.id] = !currentlyOpen
                                                    drawerVersion++
                                                    activePointers[pid] = PointerBinding.DrawerToggle(hit.control.id)
                                                }
                                                ControlType.BUTTON, ControlType.MACRO -> {
                                                    val isMacro = hit.control.isMacroEnabled()
                                                    val slots = hit.control.effectiveMacroSlots()
                                                    val resolvedKeyCode = com.example.overlay.resolveEffectiveButtonKeyCode(hit.control)
                                                    if (hit.control.isToggle) {
                                                        val hitMode = hit.control.effectiveMacroExecutionMode()
                                                        if (isMacro && hitMode == MacroExecutionMode.SEQUENTIAL) {
                                                            inputDispatcher.startMacro(
                                                                controlId = hit.control.id,
                                                                slots = slots,
                                                                mode = hitMode,
                                                                sourceTag = "MacroTap:${hit.control.name}",
                                                                holdUntilRelease = false
                                                            )
                                                        } else {
                                                            val nowOn = !(toggledControlIds[hit.control.id] == true)
                                                            toggledControlIds[hit.control.id] = nowOn
                                                            if (isMacro) {
                                                                if (nowOn) {
                                                                    inputDispatcher.startMacro(
                                                                        controlId = hit.control.id,
                                                                        slots = slots,
                                                                        mode = hitMode,
                                                                        sourceTag = "Toggle:${hit.control.name}",
                                                                        holdUntilRelease = hitMode == MacroExecutionMode.SIMULTANEOUS
                                                                    )
                                                                } else {
                                                                    inputDispatcher.releaseMacro(
                                                                        controlId = hit.control.id,
                                                                        sourceTag = "Toggle:${hit.control.name}",
                                                                        forceCancel = true
                                                                    )
                                                                }
                                                            } else {
                                                                inputDispatcher.sendControlCombo(
                                                                    resolvedKeyCode,
                                                                    hit.control.extraKeyCodes,
                                                                    pressed = nowOn,
                                                                    sourceTag = "Toggle:${hit.control.name}"
                                                                )
                                                            }
                                                        }
                                                    } else {
                                                        pressedControlIds[hit.control.id] = true
                                                        if (isMacro) {
                                                            inputDispatcher.startMacro(
                                                                controlId = hit.control.id,
                                                                slots = slots,
                                                                mode = hit.control.effectiveMacroExecutionMode(),
                                                                sourceTag = hit.control.name
                                                            )
                                                        } else {
                                                            inputDispatcher.sendControlCombo(
                                                                resolvedKeyCode,
                                                                hit.control.extraKeyCodes,
                                                                pressed = true,
                                                                sourceTag = hit.control.name
                                                            )
                                                        }
                                                    }
                                                    activePointers[pid] = PointerBinding.Button(
                                                        controlId = hit.control.id,
                                                        keyCode = resolvedKeyCode,
                                                        extraKeyCodes = hit.control.extraKeyCodes,
                                                        isMacro = isMacro,
                                                        macroSlots = slots,
                                                        macroExecutionMode = hit.control.effectiveMacroExecutionMode(),
                                                        swipeable = hit.control.swipeable,
                                                        isToggle = hit.control.isToggle,
                                                        startPosition = pos
                                                    )
                                                }
                                            }
                                        } else if (latestSettings.virtualCursorEnabled || latestBgLook) {
                                            change.consume()
                                            activePointers[pid] = PointerBinding.BackgroundDrag(pos)
                                        }
                                    } else if (change.pressed && change.previousPressed) {
                                        // Pointer MOVE
                                        when (val binding = activePointers[pid]) {
                                            is PointerBinding.Joystick -> {
                                                change.consume()
                                                activePointers[pid] = updateJoystickKeys(binding, pos)
                                            }
                                            is PointerBinding.Button -> {
                                                change.consume()
                                                if (binding.swipeable && !binding.isToggle) {
                                                    val swipeThreshPx = with(density) { latestSettings.swipeThresholdDp.dp.toPx() }
                                                    val movedDist = hypot(pos.x - binding.startPosition.x, pos.y - binding.startPosition.y)
                                                    val curLayout = latestLayouts.firstOrNull { it.control.id == binding.controlId }
                                                    val leftOwnBounds = curLayout != null && !curLayout.rectPx.contains(pos)
                                                    if (binding.hasEnteredSwipeChain || leftOwnBounds || movedDist >= swipeThreshPx) {
                                                        val newHit = findHit(pos, swipeableOnly = true)
                                                        if (newHit?.control?.id != binding.controlId) {
                                                            // Release previous swipe button immediately (even when sliding into empty space)
                                                            pressedControlIds.remove(binding.controlId)
                                                            if (binding.isMacro) {
                                                                inputDispatcher.releaseMacro(binding.controlId, "SwipeOut")
                                                            } else {
                                                                inputDispatcher.sendControlCombo(
                                                                    binding.keyCode,
                                                                    binding.extraKeyCodes,
                                                                    pressed = false,
                                                                    sourceTag = "SwipeOut"
                                                                )
                                                            }
                                                            if (newHit != null) {
                                                                val nextIsMacro = newHit.control.isMacroEnabled()
                                                                val nextSlots = newHit.control.effectiveMacroSlots()
                                                                val nextKeyCode = com.example.overlay.resolveEffectiveButtonKeyCode(newHit.control)
                                                                val nextMode = newHit.control.effectiveMacroExecutionMode()
                                                                pressedControlIds[newHit.control.id] = true
                                                                if (nextIsMacro) {
                                                                    inputDispatcher.startMacro(
                                                                        controlId = newHit.control.id,
                                                                        slots = nextSlots,
                                                                        mode = nextMode,
                                                                        sourceTag = "Swipe:${newHit.control.name}"
                                                                    )
                                                                } else {
                                                                    inputDispatcher.sendControlCombo(
                                                                        nextKeyCode,
                                                                        newHit.control.extraKeyCodes,
                                                                        pressed = true,
                                                                        sourceTag = "Swipe:${newHit.control.name}"
                                                                    )
                                                                }
                                                                activePointers[pid] = PointerBinding.Button(
                                                                    controlId = newHit.control.id,
                                                                    keyCode = nextKeyCode,
                                                                    extraKeyCodes = newHit.control.extraKeyCodes,
                                                                    isMacro = nextIsMacro,
                                                                    macroSlots = nextSlots,
                                                                    macroExecutionMode = nextMode,
                                                                    swipeable = true,
                                                                    isToggle = false,
                                                                    startPosition = pos,
                                                                    hasEnteredSwipeChain = true
                                                                )
                                                            } else {
                                                                activePointers[pid] = PointerBinding.SwipeEmpty
                                                            }
                                                        } else if (!binding.hasEnteredSwipeChain) {
                                                            activePointers[pid] = binding.copy(hasEnteredSwipeChain = true)
                                                        }
                                                    }
                                                }
                                            }
                                            is PointerBinding.SwipeEmpty -> {
                                                change.consume()
                                                val newHit = findHit(pos, swipeableOnly = true)
                                                if (newHit != null) {
                                                    val nextIsMacro = newHit.control.isMacroEnabled()
                                                    val nextSlots = newHit.control.effectiveMacroSlots()
                                                    val nextKeyCode = com.example.overlay.resolveEffectiveButtonKeyCode(newHit.control)
                                                    val nextMode = newHit.control.effectiveMacroExecutionMode()
                                                    pressedControlIds[newHit.control.id] = true
                                                    if (nextIsMacro) {
                                                        inputDispatcher.startMacro(
                                                            controlId = newHit.control.id,
                                                            slots = nextSlots,
                                                            mode = nextMode,
                                                            sourceTag = "Swipe:${newHit.control.name}"
                                                        )
                                                    } else {
                                                        inputDispatcher.sendControlCombo(
                                                            nextKeyCode,
                                                            newHit.control.extraKeyCodes,
                                                            pressed = true,
                                                            sourceTag = "Swipe:${newHit.control.name}"
                                                        )
                                                    }
                                                    activePointers[pid] = PointerBinding.Button(
                                                        controlId = newHit.control.id,
                                                        keyCode = nextKeyCode,
                                                        extraKeyCodes = newHit.control.extraKeyCodes,
                                                        isMacro = nextIsMacro,
                                                        macroSlots = nextSlots,
                                                        macroExecutionMode = nextMode,
                                                        swipeable = true,
                                                        isToggle = false,
                                                        startPosition = pos,
                                                        hasEnteredSwipeChain = true
                                                    )
                                                }
                                            }
                                            is PointerBinding.BackgroundDrag -> {
                                                change.consume()
                                                val rawDx = pos.x - binding.lastPosition.x
                                                val rawDy = pos.y - binding.lastPosition.y
                                                if (rawDx != 0f || rawDy != 0f) {
                                                    val s = latestSettings
                                                    if (s.virtualCursorEnabled) {
                                                        val effectiveSens = (s.cameraSensitivity.coerceIn(0.1f, 5.0f) * s.virtualCursorSpeed.coerceIn(0.1f, 5.0f)).coerceIn(0.1f, 5.0f)
                                                        val dx = rawDx * effectiveSens * s.sensitivityXMultiplier
                                                        val dy = rawDy * effectiveSens * s.sensitivityYMultiplier
                                                        cursorX = (cursorX + dx).coerceIn(0f, screenWidthPx)
                                                        cursorY = (cursorY + dy).coerceIn(0f, screenHeightPx)
                                                        inputDispatcher.sendCursorMove(cursorX, cursorY, dx, dy)
                                                    } else if (latestBgLook) {
                                                        val dx = rawDx * s.cameraSensitivity.coerceIn(0.1f, 5.0f) * s.sensitivityXMultiplier
                                                        val dy = rawDy * s.cameraSensitivity.coerceIn(0.1f, 5.0f) * s.sensitivityYMultiplier
                                                        inputDispatcher.sendCameraLookDelta(dx, dy)
                                                        latestOnLook(dx, dy)
                                                    }
                                                }
                                                activePointers[pid] = PointerBinding.BackgroundDrag(pos)
                                            }
                                            is PointerBinding.DrawerToggle, null -> Unit
                                        }
                                    } else if (!change.pressed && change.previousPressed) {
                                        // Pointer UP / CANCEL
                                        when (val binding = activePointers.remove(pid)) {
                                            is PointerBinding.Joystick -> {
                                                change.consume()
                                                binding.activeKeys.forEach { k ->
                                                    inputDispatcher.sendControlAction(k, pressed = false, sourceTag = "Joystick")
                                                }
                                                pressedControlIds.remove(binding.control.id)
                                                joystickKnobOffsets.remove(binding.control.id)
                                            }
                                            is PointerBinding.Button -> {
                                                change.consume()
                                                if (!binding.isToggle) {
                                                    pressedControlIds.remove(binding.controlId)
                                                    if (binding.isMacro) {
                                                        inputDispatcher.releaseMacro(binding.controlId, "Release")
                                                    } else {
                                                        inputDispatcher.sendControlCombo(
                                                            binding.keyCode,
                                                            binding.extraKeyCodes,
                                                            pressed = false,
                                                            sourceTag = "Release"
                                                        )
                                                    }
                                                }
                                            }
                                            is PointerBinding.DrawerToggle,
                                            is PointerBinding.SwipeEmpty,
                                            is PointerBinding.BackgroundDrag -> change.consume()
                                            null -> Unit
                                        }
                                    }
                                }
                            }
                        }
                    }
            )
        }

        // Render visual controls (both Play Mode & Edit Mode) with per-control isolated recomposition
        if (isHudVisible || isEditMode) {
            resolvedLayouts.forEach { item ->
                val ctrl = item.control
                androidx.compose.runtime.key(ctrl.id) {
                    var dragOffsetX by remember(ctrl.id, ctrl.xExpression) { mutableFloatStateOf(0f) }
                    var dragOffsetY by remember(ctrl.id, ctrl.yExpression) { mutableFloatStateOf(0f) }

                    val latestItemRect by rememberUpdatedState(item.rectPx)
                    val latestCtrl by rememberUpdatedState(ctrl)
                    val latestOnTapped by rememberUpdatedState(onControlTappedInEdit)
                    val latestOnMoved by rememberUpdatedState(onControlMovedInEdit)

                    val editModifier = if (isEditMode && !item.isDrawerChild) {
                        Modifier.pointerInput(ctrl.id, screenWidthPx, screenHeightPx) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val pointerId = down.id
                                var totalDx = 0f
                                var totalDy = 0f
                                var dragging = false
                                var cancelled = false
                                var lastBadgeXDp = Int.MIN_VALUE
                                var lastBadgeYDp = Int.MIN_VALUE

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    val delta = change.positionChange()
                                    if (delta != Offset.Zero) {
                                        totalDx += delta.x
                                        totalDy += delta.y
                                        if (!dragging && hypot(totalDx, totalDy) > touchSlop) {
                                            dragging = true
                                            draggingControlId = latestCtrl.id
                                        }
                                        if (dragging) {
                                            change.consume()
                                            dragOffsetX = totalDx
                                            dragOffsetY = totalDy
                                            val rect = latestItemRect
                                            val curXDp = with(density) { (rect.left + dragOffsetX).toDp().value }.roundToInt()
                                            val curYDp = with(density) { (rect.top + dragOffsetY).toDp().value }.roundToInt()
                                            if (curXDp != lastBadgeXDp || curYDp != lastBadgeYDp) {
                                                lastBadgeXDp = curXDp
                                                lastBadgeYDp = curYDp
                                                draggingCoordsLabel = "${latestCtrl.name}  X:${curXDp}dp  Y:${curYDp}dp"
                                            }
                                        }
                                    }
                                    if (change.isConsumed && !dragging) {
                                        cancelled = true
                                    }
                                }

                                if (dragging) {
                                    val rect = latestItemRect
                                    val activeCtrl = latestCtrl
                                    val curSettings = latestSettings
                                    val finalLeftPx = (rect.left + dragOffsetX)
                                        .coerceIn(0f, (screenWidthPx - rect.width).coerceAtLeast(0f))
                                    val finalTopPx = (rect.top + dragOffsetY)
                                        .coerceIn(0f, (screenHeightPx - rect.height).coerceAtLeast(0f))

                                    var xDp = with(density) { finalLeftPx.toDp().value }
                                    var yDp = with(density) { finalTopPx.toDp().value }
                                    if (curSettings.gridSnapEnabled && curSettings.gridSnapSizeDp > 0) {
                                        val step = curSettings.gridSnapSizeDp.toFloat()
                                        xDp = round(xDp / step) * step
                                        yDp = round(yDp / step) * step
                                    }

                                    val newXExpr = ExpressionEvaluator.toResponsiveExpression(
                                        posDp = xDp,
                                        screenSpanDp = screenWidthDp,
                                        controlSpanDp = activeCtrl.widthDp,
                                        screenVar = "\$screen_width",
                                        sizeVar = "\$width"
                                    )
                                    val newYExpr = ExpressionEvaluator.toResponsiveExpression(
                                        posDp = yDp,
                                        screenSpanDp = screenHeightDp,
                                        controlSpanDp = activeCtrl.heightDp,
                                        screenVar = "\$screen_height",
                                        sizeVar = "\$height"
                                    )
                                    dragOffsetX = 0f
                                    dragOffsetY = 0f
                                    draggingControlId = null
                                    draggingCoordsLabel = null
                                    latestOnMoved(activeCtrl.id, newXExpr, newYExpr)
                                } else if (!cancelled) {
                                    dragOffsetX = 0f
                                    dragOffsetY = 0f
                                    draggingControlId = null
                                    draggingCoordsLabel = null
                                    latestOnTapped(latestCtrl)
                                } else {
                                    dragOffsetX = 0f
                                    dragOffsetY = 0f
                                    draggingControlId = null
                                    draggingCoordsLabel = null
                                }
                            }
                        }
                    } else {
                        Modifier
                    }

                    IsolatedHudControlVisual(
                        control = ctrl,
                        baseX = item.rectPx.left,
                        baseY = item.rectPx.top,
                        dragOffsetXProvider = { dragOffsetX },
                        dragOffsetYProvider = { dragOffsetY },
                        editModifier = editModifier,
                        isEditMode = isEditMode,
                        isBulkSelected = isEditMode && ctrl.id in selectedControlIds,
                        isDraggingProvider = { draggingControlId == ctrl.id },
                        isPressedProvider = { pressedControlIds[ctrl.id] == true || toggledControlIds[ctrl.id] == true },
                        isDrawerOpenProvider = { expandedDrawerIds[ctrl.id] == true },
                        joystickOffsetProvider = { joystickKnobOffsets[ctrl.id] ?: Offset.Zero }
                    )
                }
            }
        }

        // Live drag coordinate badge in Edit Mode
        val coordsLabel = draggingCoordsLabel
        if (isEditMode && coordsLabel != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
                shape = RoundedCornerShape(8.dp),
                color = ObsidianVoid.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, MintCyan)
            ) {
                Text(
                    text = coordsLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = MintCyan,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        // Virtual Mouse Cursor pointer (when enabled in Play Mode)
        if (!isEditMode && isHudVisible && settings.virtualCursorEnabled) {
            val pointerSizeDp = settings.virtualCursorSizeDp.dp
            val arrowPath = remember { Path() }
            val cursorCenterAccent = TacticalAzure
            Canvas(
                modifier = Modifier
                    .offset { IntOffset(cursorX.roundToInt(), cursorY.roundToInt()) }
                    .size(pointerSizeDp)
            ) {
                val w = size.width
                val h = size.height
                arrowPath.reset()
                arrowPath.moveTo(0f, 0f)
                arrowPath.lineTo(0f, h * 0.88f)
                arrowPath.lineTo(w * 0.28f, h * 0.64f)
                arrowPath.lineTo(w * 0.48f, h)
                arrowPath.lineTo(w * 0.64f, h * 0.92f)
                arrowPath.lineTo(w * 0.44f, h * 0.56f)
                arrowPath.lineTo(w * 0.82f, h * 0.54f)
                arrowPath.close()
                drawPath(arrowPath, color = Color.White)
                drawPath(arrowPath, color = Color.Black, style = Stroke(width = 2.5f))
                drawCircle(color = cursorCenterAccent, radius = 3.5f, center = Offset(2f, 2f))
            }
        }
    }
}

@Composable
private fun VirtualButtonView(
    control: OverlayControl,
    isPressed: Boolean,
    isDrawerOpen: Boolean,
    isEditMode: Boolean,
    isBulkSelected: Boolean,
    isDragging: Boolean
) {
    val isMacro = control.isMacroEnabled()
    val macroSlots = remember(control.id, control.macroSlots, control.keyCode, control.extraKeyCodes) {
        control.effectiveMacroSlots()
    }
    val rawBg = ColorUtils.parseArgbOrDefault(control.bgArgb, DefaultControlFill)
    val rawStroke = ColorUtils.parseArgbOrDefault(control.strokeArgb, DefaultControlStroke)

    val fillColor = when {
        isEditMode && isBulkSelected -> TacticalAzure.copy(alpha = 0.34f)
        isDragging -> (if (isMacro) StatusAmber else MintCyan).copy(alpha = 0.28f)
        isPressed -> (if (isMacro) StatusAmber else MintCyan).copy(alpha = 0.36f)
        else -> ColorUtils.applyControlOpacity(rawBg, control.opacity)
    }

    val borderColor = when {
        isEditMode && isBulkSelected -> TacticalAzure
        isEditMode -> if (isMacro) StatusAmber else EditModeHighlight
        isPressed || isDrawerOpen -> if (isMacro) StatusAmber else MintCyan
        else -> ColorUtils.applyControlOpacity(rawStroke, control.opacity.coerceAtLeast(35))
    }

    val shape = RoundedCornerShape(control.cornerRadiusDp.dp)

    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = shape,
        color = fillColor,
        border = BorderStroke(
            width = if (isEditMode && isBulkSelected) 2.4.dp else if (isEditMode || isPressed) 1.8.dp else 1.2.dp,
            color = borderColor
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (isEditMode && control.swipeable && (control.type == ControlType.BUTTON || control.type == ControlType.MACRO)) {
                Text(
                    text = "SW",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = MintCyan,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 2.dp, start = 4.dp)
                )
            }
            if (isEditMode && isBulkSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp, end = 2.dp)
                        .size(14.dp)
                        .background(TacticalAzure, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✓",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = ObsidianVoid
                    )
                }
            }
            if (isMacro && !isEditMode) {
                Text(
                    text = "M${macroSlots.size}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = StatusAmber,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp, end = 4.dp)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (control.type == ControlType.DRAWER) {
                        "${control.name}${if (isDrawerOpen) " ▴" else " ▾"}"
                    } else {
                        control.name
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary.copy(alpha = (control.opacity / 100f).coerceIn(0.35f, 1f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 3.dp)
                )
                if (isEditMode) {
                    Text(
                        text = when {
                            control.type == ControlType.DRAWER -> "${control.children.size} keys"
                            isMacro -> {
                                val modeTag = if (control.effectiveMacroExecutionMode() == MacroExecutionMode.SEQUENTIAL) {
                                    "${control.effectiveMacroDelayMs()}ms"
                                } else {
                                    "0ms·SIM"
                                }
                                "${macroSlots.size}S·$modeTag"
                            }
                            else -> KeyMappingCatalog.resolveShortLabel(control.keyCode)
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        color = if (isBulkSelected) TacticalAzure else if (isMacro) StatusAmber else MintCyan,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun VirtualJoystickView(
    control: OverlayControl,
    knobNormOffset: Offset,
    isEditMode: Boolean,
    isDragging: Boolean
) {
    val isSquare = control.joystickShape == JoystickShape.SQUARE
    val rawBg = ColorUtils.parseArgbOrDefault(control.bgArgb, Color(0x5918181A))
    val rawStroke = ColorUtils.parseArgbOrDefault(control.strokeArgb, TacticalAzure)
    val baseFill = ColorUtils.applyControlOpacity(rawBg, control.opacity)
    val ringColor = if (isEditMode) EditModeHighlight else ColorUtils.applyControlOpacity(rawStroke, control.opacity.coerceAtLeast(40))
    val effectiveMag = if (isSquare) {
        maxOf(abs(knobNormOffset.x), abs(knobNormOffset.y))
    } else {
        hypot(knobNormOffset.x, knobNormOffset.y)
    }
    val isSprinting = control.autoSprint && effectiveMag >= 0.86f && knobNormOffset.y < -0.45f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                color = if (isDragging) MintCyan.copy(alpha = 0.2f) else baseFill,
                shape = if (isSquare) RoundedCornerShape(14.dp) else CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        val sprintColor = MintCyan
        val knobBaseColor = TacticalAzure
        val strokeColor = if (isSprinting) sprintColor else ringColor
        val sprintGuideColor = sprintColor.copy(alpha = if (isSprinting) 0.5f else 0.18f)
        val knobFillColor = (if (isSprinting) sprintColor else knobBaseColor).copy(alpha = 0.62f)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = (size.minDimension / 2f) - 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val strokeWidth = if (isEditMode || isSprinting) 3.5f else 2.2f

            if (isSquare) {
                val cornerR = (radius * 0.22f).coerceIn(8f, 36f)
                val outerTopLeft = Offset(center.x - radius, center.y - radius)
                val outerSize = Size(radius * 2f, radius * 2f)
                drawRoundRect(
                    color = strokeColor,
                    topLeft = outerTopLeft,
                    size = outerSize,
                    cornerRadius = CornerRadius(cornerR, cornerR),
                    style = Stroke(width = strokeWidth)
                )

                if (control.autoSprint) {
                    val sprintHalf = radius * 0.86f
                    val sprintCorner = cornerR * 0.82f
                    drawRoundRect(
                        color = sprintGuideColor,
                        topLeft = Offset(center.x - sprintHalf, center.y - sprintHalf),
                        size = Size(sprintHalf * 2f, sprintHalf * 2f),
                        cornerRadius = CornerRadius(sprintCorner, sprintCorner),
                        style = Stroke(width = 1.5f)
                    )
                }
            } else {
                drawCircle(
                    color = strokeColor,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth)
                )

                if (control.autoSprint) {
                    drawCircle(
                        color = sprintGuideColor,
                        radius = radius * 0.86f,
                        center = center,
                        style = Stroke(width = 1.5f)
                    )
                }
            }

            // Crosshair guides
            val guideColor = Color.White.copy(alpha = 0.16f)
            drawLine(guideColor, Offset(center.x, center.y - radius * 0.65f), Offset(center.x, center.y + radius * 0.65f), strokeWidth = 1.2f, cap = StrokeCap.Round)
            drawLine(guideColor, Offset(center.x - radius * 0.65f, center.y), Offset(center.x + radius * 0.65f, center.y), strokeWidth = 1.2f, cap = StrokeCap.Round)

            // Movable analog thumb knob
            val knobRadius = radius * 0.32f
            val maxTravel = if (isSquare) {
                (radius - knobRadius - 4f).coerceAtLeast(radius * 0.54f)
            } else {
                radius * 0.6f
            }
            val knobCenter = Offset(
                x = center.x + knobNormOffset.x * maxTravel,
                y = center.y + knobNormOffset.y * maxTravel
            )
            if (isSquare) {
                val knobCorner = (knobRadius * 0.42f).coerceAtLeast(6f)
                val knobTopLeft = Offset(knobCenter.x - knobRadius, knobCenter.y - knobRadius)
                val knobSize = Size(knobRadius * 2f, knobRadius * 2f)
                drawRoundRect(
                    color = knobFillColor,
                    topLeft = knobTopLeft,
                    size = knobSize,
                    cornerRadius = CornerRadius(knobCorner, knobCorner)
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.85f),
                    topLeft = knobTopLeft,
                    size = knobSize,
                    cornerRadius = CornerRadius(knobCorner, knobCorner),
                    style = Stroke(width = 2f)
                )
            } else {
                drawCircle(
                    color = knobFillColor,
                    radius = knobRadius,
                    center = knobCenter
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.85f),
                    radius = knobRadius,
                    center = knobCenter,
                    style = Stroke(width = 2f)
                )
            }
        }

        if (isEditMode) {
            Text(
                text = if (control.autoSprint) "WASD+SPR" else "WASD",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = MintCyan
            )
        }
    }
}

@Composable
private fun IsolatedHudControlVisual(
    control: OverlayControl,
    baseX: Float,
    baseY: Float,
    dragOffsetXProvider: () -> Float,
    dragOffsetYProvider: () -> Float,
    editModifier: Modifier,
    isEditMode: Boolean,
    isBulkSelected: Boolean,
    isDraggingProvider: () -> Boolean,
    isPressedProvider: () -> Boolean,
    isDrawerOpenProvider: () -> Boolean,
    joystickOffsetProvider: () -> Offset
) {
    val isPressed = isPressedProvider()
    val isDragging = isDraggingProvider()
    val springScale by animateFloatAsState(
        targetValue = when {
            isDragging -> 1.04f
            isPressed && control.type != ControlType.JOYSTICK -> 0.92f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "hud_control_spring_scale"
    )

    Box(
        modifier = Modifier
            .offset { IntOffset(baseX.roundToInt(), baseY.roundToInt()) }
            .graphicsLayer {
                translationX = dragOffsetXProvider()
                translationY = dragOffsetYProvider()
                scaleX = springScale
                scaleY = springScale
            }
            .size(width = control.widthDp.dp, height = control.heightDp.dp)
            .then(editModifier)
            .testTag("hud_control_${control.id}")
    ) {
        when (control.type) {
            ControlType.JOYSTICK -> {
                VirtualJoystickView(
                    control = control,
                    knobNormOffset = joystickOffsetProvider(),
                    isEditMode = isEditMode,
                    isDragging = isDragging
                )
            }
            ControlType.BUTTON, ControlType.MACRO, ControlType.DRAWER -> {
                VirtualButtonView(
                    control = control,
                    isPressed = isPressed,
                    isDrawerOpen = isDrawerOpenProvider(),
                    isEditMode = isEditMode,
                    isBulkSelected = isBulkSelected,
                    isDragging = isDragging
                )
            }
        }
    }
}

