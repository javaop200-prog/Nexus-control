package com.example.ui.hud

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import com.example.ui.theme.EditToolbarBg
import com.example.ui.theme.MintCyan
import com.example.ui.theme.MintCyanContainer
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.StatusCrimson
import com.example.ui.theme.TacticalAzure
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.springPressScale
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Draggable circular floating toggle ball anchored cleanly to screen edges
 * for quick Edit Mode, Toolbar visibility, HUD hide/show, Virtual Cursor, and Stop actions.
 */
@Composable
fun FloatingToggleBall(
    screenWidthPx: Float,
    screenHeightPx: Float,
    isEditMode: Boolean,
    isToolbarVisible: Boolean,
    isHudVisible: Boolean,
    isVirtualCursorEnabled: Boolean,
    isGridSnapEnabled: Boolean,
    onToggleEditMode: () -> Unit,
    onToggleToolbar: () -> Unit,
    onToggleHudVisible: () -> Unit,
    onToggleVirtualCursor: () -> Unit,
    onToggleGridSnap: () -> Unit,
    onStopOrExit: () -> Unit,
    exitLabel: String = "Stop Overlay"
) {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val ballSizePx = with(density) { 46.dp.toPx() }
    val marginPx = with(density) { 10.dp.toPx() }
    val menuWidthPx = with(density) { 196.dp.toPx() }

    val posXAnim = remember { Animatable(marginPx) }
    var posY by remember { mutableFloatStateOf(with(density) { 64.dp.toPx() }) }
    var menuOpen by remember { mutableStateOf(false) }
    var ballPressed by remember { mutableStateOf(false) }

    val ballScale by animateFloatAsState(
        targetValue = if (ballPressed) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "floating_ball_scale"
    )

    val maxX = (screenWidthPx - ballSizePx - marginPx).coerceAtLeast(marginPx)
    val maxY = (screenHeightPx - ballSizePx - marginPx).coerceAtLeast(marginPx)
    val clampedX = posXAnim.value.coerceIn(marginPx, maxX)
    val clampedY = posY.coerceIn(marginPx, maxY)
    val onRightSide = clampedX > screenWidthPx * 0.5f

    Box(
        modifier = Modifier.offset {
            IntOffset(
                x = if (menuOpen && onRightSide) {
                    (clampedX - menuWidthPx).coerceAtLeast(marginPx).roundToInt()
                } else {
                    clampedX.roundToInt()
                },
                y = clampedY.roundToInt()
            )
        }
    ) {
        Column(
            horizontalAlignment = if (onRightSide) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                modifier = Modifier
                    .size(46.dp)
                    .graphicsLayer {
                        scaleX = ballScale
                        scaleY = ballScale
                    }
                    .pointerInput(screenWidthPx, screenHeightPx) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            ballPressed = true
                            val pointerId = down.id
                            var totalDx = 0f
                            var totalDy = 0f
                            var dragged = false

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
                                    if (!dragged && hypot(totalDx, totalDy) > touchSlop) {
                                        dragged = true
                                        menuOpen = false
                                    }
                                    if (dragged) {
                                        change.consume()
                                        val nextX = (posXAnim.value + delta.x).coerceIn(marginPx, maxX)
                                        coroutineScope.launch { posXAnim.snapTo(nextX) }
                                        posY = (posY + delta.y).coerceIn(marginPx, maxY)
                                    }
                                }
                            }
                            ballPressed = false

                            if (dragged) {
                                // Spring-snap ball neatly to nearest left or right screen edge at 120Hz
                                val targetEdgeX = if (posXAnim.value + ballSizePx / 2f < screenWidthPx / 2f) {
                                    marginPx
                                } else {
                                    maxX
                                }
                                coroutineScope.launch {
                                    posXAnim.animateTo(
                                        targetValue = targetEdgeX,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            } else {
                                menuOpen = !menuOpen
                            }
                        }
                    }
                    .testTag("floating_toggle_ball"),
                shape = CircleShape,
                color = if (isEditMode) MintCyanContainer else EditToolbarBg,
                border = BorderStroke(
                    width = 1.8.dp,
                    color = when {
                        isEditMode -> MintCyan
                        !isHudVisible -> Color(0x888E8E93)
                        isVirtualCursorEnabled -> TacticalAzure
                        else -> MintCyan.copy(alpha = 0.75f)
                    }
                ),
                shadowElevation = 6.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isEditMode) Icons.Filled.Edit else Icons.Filled.Tune,
                        contentDescription = "Nexus Control quick menu",
                        tint = if (isEditMode) MintCyan else TextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = menuOpen,
                enter = fadeIn() + scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ),
                exit = fadeOut() + scaleOut(targetScale = 0.94f)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EditToolbarBg,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    shadowElevation = 8.dp
                ) {
                    Column(
                        modifier = Modifier.padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        QuickMenuItem(
                            icon = Icons.Filled.Edit,
                            label = if (isEditMode) "Play Mode" else "Edit Mode",
                            active = isEditMode,
                            tag = "ball_toggle_edit",
                            onClick = {
                                menuOpen = false
                                onToggleEditMode()
                            }
                        )
                        if (isEditMode) {
                            QuickMenuItem(
                                icon = if (isToolbarVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                label = if (isToolbarVisible) "Hide Toolbar" else "Show Toolbar",
                                active = isToolbarVisible,
                                tag = "ball_toggle_toolbar",
                                onClick = {
                                    menuOpen = false
                                    onToggleToolbar()
                                }
                            )
                            QuickMenuItem(
                                icon = Icons.Filled.GridOn,
                                label = if (isGridSnapEnabled) "Grid Snap: ON" else "Grid Snap: OFF",
                                active = isGridSnapEnabled,
                                tag = "ball_toggle_snap",
                                onClick = {
                                    onToggleGridSnap()
                                }
                            )
                        }
                        QuickMenuItem(
                            icon = if (isHudVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            label = if (isHudVisible) "Hide HUD" else "Show HUD",
                            active = !isHudVisible,
                            tag = "ball_toggle_hud",
                            onClick = {
                                menuOpen = false
                                onToggleHudVisible()
                            }
                        )
                        QuickMenuItem(
                            icon = Icons.Filled.Mouse,
                            label = if (isVirtualCursorEnabled) "Cursor: ON" else "Cursor: OFF",
                            active = isVirtualCursorEnabled,
                            accent = TacticalAzure,
                            tag = "ball_toggle_cursor",
                            onClick = {
                                onToggleVirtualCursor()
                            }
                        )
                        QuickMenuItem(
                            icon = Icons.Filled.PowerSettingsNew,
                            label = exitLabel,
                            active = false,
                            accent = StatusCrimson,
                            tag = "ball_stop_overlay",
                            onClick = {
                                menuOpen = false
                                onStopOrExit()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickMenuItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accent: Color = MintCyan,
    tag: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .width(184.dp)
            .springPressScale(interactionSource, pressedScale = 0.96f)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .testTag(tag),
        shape = RoundedCornerShape(8.dp),
        color = if (active) accent.copy(alpha = 0.2f) else ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, if (active) accent else Color.Transparent)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = label, tint = if (active || accent == StatusCrimson) accent else TextPrimary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 12.sp,
                color = if (active || accent == StatusCrimson) accent else TextPrimary
            )
        }
    }
}
