package com.example.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Hardware-accelerated 120Hz spring-physics press feedback modifier.
 * Animates GPU RenderNode scale (`graphicsLayer`) without triggering layout passes.
 */
@Composable
fun Modifier.springPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.95f
): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "spring_press_scale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

private val PillShape = RoundedCornerShape(50)
private val CardShape18 = RoundedCornerShape(18.dp)
private val ActionButtonShape14 = RoundedCornerShape(14.dp)
private val IconBoxShape10 = RoundedCornerShape(10.dp)

@Composable
fun monoSliderColors(): SliderColors {
    val c = NexusTheme.colors
    return SliderDefaults.colors(
        thumbColor = c.sliderThumb,
        activeTrackColor = c.sliderActiveTrack,
        inactiveTrackColor = c.sliderInactiveTrack,
        activeTickColor = c.accentBright.copy(alpha = 0.55f),
        inactiveTickColor = c.surfaceHighest,
        disabledThumbColor = c.textMuted,
        disabledActiveTrackColor = c.surfaceHighest,
        disabledInactiveTrackColor = c.border
    )
}

@Composable
fun monoSwitchColors(): SwitchColors {
    val c = NexusTheme.colors
    return SwitchDefaults.colors(
        checkedThumbColor = c.switchCheckedThumb,
        checkedTrackColor = c.switchCheckedTrack,
        checkedBorderColor = c.switchCheckedBorder,
        uncheckedThumbColor = c.switchUncheckedThumb,
        uncheckedTrackColor = c.switchUncheckedTrack,
        uncheckedBorderColor = c.border
    )
}

@Composable
fun monoTextFieldColors(): TextFieldColors {
    val c = NexusTheme.colors
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = c.accent.copy(alpha = 0.78f),
        unfocusedBorderColor = c.border,
        focusedContainerColor = c.obsidianVoid,
        unfocusedContainerColor = c.obsidianVoid,
        focusedTextColor = c.textPrimary,
        unfocusedTextColor = c.textPrimary,
        focusedLabelColor = c.accentBright,
        unfocusedLabelColor = c.textSecondary,
        focusedPlaceholderColor = c.textMuted,
        unfocusedPlaceholderColor = c.textMuted,
        cursorColor = c.accent
    )
}

/**
 * Rounded pill-shaped tab / category chip.
 * Selected: tinted translucent fill with glowing border, soft outer shadow, and accent text.
 * Unselected: dark transparent fill with thin tinted outline and muted text.
 */
@Composable
fun MonoPillTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tag: String? = null
) {
    val c = NexusTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pillShape = PillShape
    val glowMod = if (selected) {
        Modifier.shadow(
            elevation = if (c.isMonochrome) 10.dp else 12.dp,
            shape = pillShape,
            ambientColor = c.activePillGlow,
            spotColor = c.activePillGlow
        )
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .springPressScale(interactionSource, pressedScale = 0.94f)
            .then(glowMod)
            .minimumInteractiveComponentSize()
            .heightIn(min = 40.dp)
            .clip(pillShape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .let { if (tag != null) it.testTag(tag) else it },
        shape = pillShape,
        color = if (selected) c.activePillFill else c.inactivePillFill,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) c.activePillBorder else c.inactivePillBorder
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) c.activePillText else c.inactivePillText,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) c.activePillText else c.inactivePillText,
                maxLines = 1
            )
        }
    }
}

/**
 * Pill-shaped status badge (e.g. "Active", "Shizuku Ready", "Standby") with optional theme glow.
 */
@Composable
fun MonoStatusBadge(
    text: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    showDot: Boolean = true,
    useSecondaryAccent: Boolean = false
) {
    val c = NexusTheme.colors
    val pillShape = PillShape
    val fill = when {
        active && useSecondaryAccent -> c.badgeSecondaryFill
        active -> c.badgeActiveFill
        else -> c.badgeInactiveFill
    }
    val borderColor = when {
        active && useSecondaryAccent -> c.badgeSecondaryBorder
        active -> c.badgeActiveBorder
        else -> c.badgeInactiveBorder
    }
    val textColor = when {
        active && useSecondaryAccent -> c.badgeSecondaryText
        active -> c.badgeActiveText
        else -> c.badgeInactiveText
    }
    val dotColor = when {
        active && useSecondaryAccent -> c.badgeSecondaryDot
        active -> c.badgeActiveDot
        else -> c.badgeInactiveDot
    }
    val glowModifier = if (active && !c.isMonochrome) {
        Modifier.shadow(
            elevation = 8.dp,
            shape = pillShape,
            ambientColor = dotColor.copy(alpha = 0.45f),
            spotColor = dotColor.copy(alpha = 0.45f)
        )
    } else {
        Modifier
    }

    Surface(
        modifier = modifier.then(glowModifier),
        shape = pillShape,
        color = fill,
        border = BorderStroke(
            width = 1.dp,
            color = borderColor
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Minimal circular dark icon button (48dp touch target) for top headers and quick controls.
 */
@Composable
fun MonoCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 44.dp,
    tag: String? = null
) {
    val c = NexusTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val glowMod = if (active) {
        Modifier.shadow(
            elevation = 8.dp,
            shape = CircleShape,
            ambientColor = c.activePillGlow,
            spotColor = c.activePillGlow
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .springPressScale(interactionSource, pressedScale = 0.90f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .let { if (tag != null) it.testTag(tag) else it },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .size(size)
                .then(glowMod),
            shape = CircleShape,
            color = if (active) c.activePillFill else c.surfaceElevated,
            border = BorderStroke(
                width = 1.dp,
                color = if (active) c.activePillBorder else c.border
            )
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = when {
                        active -> c.activePillText
                        !c.isMonochrome -> c.iconBoxTint
                        else -> c.accentBright
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Sleek rounded card container (18dp radius, tinted surface fill, 1dp tinted border).
 */
@Composable
fun MonoSectionCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val c = NexusTheme.colors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape18,
        colors = CardDefaults.cardColors(containerColor = c.surface),
        border = BorderStroke(1.dp, c.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = IconBoxShape10,
                        color = c.iconBoxFill,
                        border = BorderStroke(1.dp, c.iconBoxBorder)
                    ) {
                        Box(
                            modifier = Modifier.size(34.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = c.iconBoxTint,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = c.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
            content()
        }
    }
}

/**
 * Primary button (crisp white surface in Monochrome; vivid horizontal gradient with soft outer glow
 * in colored themes) or elevated outlined action button.
 */
@Composable
fun MonoActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = true,
    enabled: Boolean = true,
    tag: String? = null
) {
    val c = NexusTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val shape = ActionButtonShape14
    if (primary) {
        if (c.isMonochrome) {
            Button(
                onClick = onClick,
                enabled = enabled,
                interactionSource = interactionSource,
                modifier = modifier
                    .heightIn(min = 48.dp)
                    .springPressScale(interactionSource, pressedScale = 0.96f)
                    .let { if (tag != null) it.testTag(tag) else it },
                shape = shape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.primaryButtonStart,
                    contentColor = c.primaryButtonText,
                    disabledContainerColor = c.surfaceHighest,
                    disabledContentColor = c.textMuted
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            val gradientBrush = remember(enabled, c.primaryButtonStart, c.primaryButtonEnd, c.surfaceHighest) {
                Brush.horizontalGradient(
                    colors = if (enabled) {
                        listOf(c.primaryButtonStart, c.primaryButtonEnd)
                    } else {
                        listOf(c.surfaceHighest, c.surfaceHighest)
                    }
                )
            }
            val contentColor = if (enabled) c.primaryButtonText else c.textMuted
            val glowMod = if (enabled) {
                Modifier.shadow(
                    elevation = 12.dp,
                    shape = shape,
                    ambientColor = c.primaryButtonGlow,
                    spotColor = c.primaryButtonGlow
                )
            } else {
                Modifier
            }
            Box(
                modifier = modifier
                    .heightIn(min = 48.dp)
                    .springPressScale(interactionSource, pressedScale = 0.96f)
                    .then(glowMod)
                    .clip(shape)
                    .background(brush = gradientBrush, shape = shape)
                    .clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = onClick
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .let { if (tag != null) it.testTag(tag) else it },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (icon != null) {
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = text,
                        color = contentColor,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = modifier
                .heightIn(min = 48.dp)
                .springPressScale(interactionSource, pressedScale = 0.96f)
                .let { if (tag != null) it.testTag(tag) else it },
            shape = shape,
            border = BorderStroke(1.dp, if (c.isMonochrome) c.borderSubtle else c.border),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = c.surfaceElevated,
                contentColor = c.textPrimary,
                disabledContainerColor = c.surface,
                disabledContentColor = c.textMuted
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (c.isMonochrome) c.textPrimary else c.iconBoxTint,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 120Hz hardware-accelerated slider with frame-paced spring smoothing and debounced persistence.
 *
 * - During active finger drags, updates local in-memory state + optional [onLiveChange] callback
 *   instantaneously at display refresh rate with ZERO disk/DataStore blocking.
 * - Commits persistence via [onValueChangeFinished] ONLY when the user releases the thumb.
 * - Uses GPU-accelerated [graphicsLayer] tactile feedback and accessible touch target heights.
 */
@Composable
fun MonoSmoothSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    compact: Boolean = false,
    enabled: Boolean = true,
    colors: SliderColors = monoSliderColors(),
    onLiveChange: ((Float) -> Unit)? = null
) {
    val clampedExternal = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()

    var isActivelyDragging by remember { mutableStateOf(false) }
    var localValue by remember { mutableFloatStateOf(clampedExternal) }

    LaunchedEffect(clampedExternal, isActivelyDragging, enabled) {
        if (!enabled) {
            isActivelyDragging = false
            localValue = clampedExternal
        } else if (!isActivelyDragging) {
            localValue = clampedExternal
        }
    }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            if ((interaction is DragInteraction.Cancel || interaction is PressInteraction.Cancel) && isActivelyDragging) {
                val committed = localValue.coerceIn(valueRange.start, valueRange.endInclusive)
                isActivelyDragging = false
                onValueChangeFinished(committed)
            }
        }
    }

    val animatedValue by animateFloatAsState(
        targetValue = localValue,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "mono_smooth_slider_value"
    )

    val activeScale by animateFloatAsState(
        targetValue = if (enabled && (isActivelyDragging || isDragged || isPressed)) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "mono_smooth_slider_scale"
    )

    val renderedValue = if (isActivelyDragging || isDragged) localValue else animatedValue

    Slider(
        value = renderedValue.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = { next ->
            if (!enabled) return@Slider
            val clamped = next.coerceIn(valueRange.start, valueRange.endInclusive)
            isActivelyDragging = true
            localValue = clamped
            onLiveChange?.invoke(clamped)
        },
        onValueChangeFinished = {
            if (!enabled) return@Slider
            val committed = localValue.coerceIn(valueRange.start, valueRange.endInclusive)
            isActivelyDragging = false
            onValueChangeFinished(committed)
        },
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = if (compact) 40.dp else 48.dp)
            .graphicsLayer {
                scaleY = activeScale
            },
        colors = colors
    )
}

@Composable
fun MonoLabeledSlider(
    label: String,
    valueFormatter: (Float) -> String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    modifier: Modifier = Modifier,
    onLiveChange: ((Float) -> Unit)? = null,
    onValueChangeFinished: (Float) -> Unit
) {
    val clampedExternal = value.coerceIn(range.start, range.endInclusive)
    var isDragging by remember { mutableStateOf(false) }
    var liveValue by remember { mutableFloatStateOf(clampedExternal) }

    LaunchedEffect(clampedExternal, isDragging) {
        if (!isDragging) {
            liveValue = clampedExternal
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MonoOffWhite)
            Text(
                text = valueFormatter(liveValue),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDragging) MonoWhite else MonoOffWhite
            )
        }
        Spacer(Modifier.height(2.dp))
        MonoSmoothSlider(
            value = clampedExternal,
            valueRange = range,
            onLiveChange = { next ->
                isDragging = true
                liveValue = next
                onLiveChange?.invoke(next)
            },
            onValueChangeFinished = { committed ->
                isDragging = false
                liveValue = committed
                onValueChangeFinished(committed)
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag),
            colors = monoSliderColors()
        )
    }
}

@Composable
fun MonoSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (checked) MonoWhite else TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MonoWhite)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = monoSwitchColors()
        )
    }
}
