package com.example.ui.hud

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SmartButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.DrawerOrientation
import com.example.model.KeyMappingCatalog
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MintCyan
import com.example.ui.theme.MintCyanContainer
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OnMintCyan
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusCrimson
import com.example.ui.theme.StatusCrimsonContainer
import com.example.ui.theme.TacticalAzure
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.ColorUtils
import com.example.util.ExpressionEvaluator
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun AddControlModal(
    onAddType: (ControlType) -> Unit,
    onDismiss: () -> Unit
) {
    OverlayModalFrame(title = "Add Control", maxWidthDp = 420, onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AddControlOptionRow(
                icon = Icons.Filled.SmartButton,
                title = "Button",
                subtitle = "Customizable virtual keyboard or mouse button (tap, hold, toggle, or swipeable).",
                accent = MintCyan,
                tag = "add_option_button",
                onClick = { onAddType(ControlType.BUTTON) }
            )
            AddControlOptionRow(
                icon = Icons.Filled.Bolt,
                title = "Macro Button",
                subtitle = "Place unlimited macro buttons on screen. Map up to 4 keys/mouse clicks with simultaneous or 0–500ms timed sequence.",
                accent = StatusAmber,
                tag = "add_option_macro",
                onClick = { onAddType(ControlType.MACRO) }
            )
            AddControlOptionRow(
                icon = Icons.Filled.Gamepad,
                title = "Joystick",
                subtitle = "Circular virtual analog stick mapping W, A, S, D with optional outer-edge auto-sprint.",
                accent = TacticalAzure,
                tag = "add_option_joystick",
                onClick = { onAddType(ControlType.JOYSTICK) }
            )
            AddControlOptionRow(
                icon = Icons.Filled.Layers,
                title = "Drawer",
                subtitle = "Expandable/collapsible button container for stacking PRI, SEC, or F1–F5 utility keys.",
                accent = TextSecondary,
                tag = "add_option_drawer",
                onClick = { onAddType(ControlType.DRAWER) }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("add_dialog_cancel")) {
                    Text("CANCEL", color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun AddControlOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = RoundedCornerShape(12.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
    }
}

@Composable
fun ProfilesOverlayModal(
    profiles: List<ControlProfile>,
    activeProfileId: String,
    onSelectProfile: (String) -> Unit,
    onCreateProfile: (name: String, cloneCurrent: Boolean) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var creatingNew by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var cloneCurrent by remember { mutableStateOf(true) }

    OverlayModalFrame(title = "Profiles", maxWidthDp = 460, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (creatingNew) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New profile name") },
                    placeholder = { Text("e.g. Bedwars, Crystal PvP") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_profile_name_input"),
                    colors = darkTextFieldColors()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Clone current profile controls",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary
                    )
                    Switch(
                        checked = cloneCurrent,
                        onCheckedChange = { cloneCurrent = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = OnMintCyan, checkedTrackColor = MintCyan)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    TextButton(onClick = { creatingNew = false }) {
                        Text("BACK", color = TextSecondary)
                    }
                    Button(
                        onClick = {
                            if (newName.trim().isNotEmpty()) {
                                onCreateProfile(newName.trim(), cloneCurrent)
                                newName = ""
                                creatingNew = false
                            }
                        },
                        enabled = newName.trim().isNotEmpty(),
                        modifier = Modifier.testTag("confirm_new_profile_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = MintCyan, contentColor = OnMintCyan)
                    ) {
                        Text("CREATE")
                    }
                }
            } else {
                profiles.forEach { profile ->
                    val isActive = profile.id == activeProfileId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectProfile(profile.id) }
                            .testTag("profile_row_${profile.name}"),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isActive) MintCyanContainer else ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, if (isActive) MintCyan else ObsidianBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isActive) MintCyan else TextPrimary
                                )
                                Text(
                                    text = "${profile.controls.size} controls${if (profile.isBuiltIn) " • Starter" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                            if (profiles.size > 1) {
                                IconButton(
                                    onClick = { onDeleteProfile(profile.id) },
                                    modifier = Modifier.testTag("delete_profile_${profile.name}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Delete ${profile.name}",
                                        tint = StatusCrimson
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { creatingNew = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("profiles_new_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = MintCyan, contentColor = OnMintCyan)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New profile")
                    }
                    OutlinedButton(
                        onClick = {
                            if (profiles.size > 1) onDeleteProfile(activeProfileId)
                        },
                        enabled = profiles.size > 1,
                        modifier = Modifier.testTag("profiles_delete_active_button"),
                        border = BorderStroke(1.dp, StatusCrimson.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusCrimson)
                    ) {
                        Text("Delete")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) {
                        Text("CLOSE", color = TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
fun ControlPropertiesModal(
    control: OverlayControl,
    screenWidthDp: Float,
    screenHeightDp: Float,
    isDrawerChild: Boolean = false,
    onSave: (OverlayControl) -> Unit,
    onClone: ((OverlayControl) -> Unit)? = null,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(control.id) { mutableStateOf(control.name) }
    var keyCode by remember(control.id) {
        mutableIntStateOf(if (control.type == ControlType.JOYSTICK) control.sprintKeyCode else control.keyCode)
    }
    var xExpr by remember(control.id) { mutableStateOf(control.xExpression) }
    var yExpr by remember(control.id) { mutableStateOf(control.yExpression) }
    var widthText by remember(control.id) { mutableStateOf(String.format(Locale.US, "%.1f", control.widthDp)) }
    var heightText by remember(control.id) { mutableStateOf(String.format(Locale.US, "%.1f", control.heightDp)) }
    var opacity by remember(control.id) { mutableIntStateOf(control.opacity.coerceIn(0, 100)) }
    var opacityText by remember(control.id) { mutableStateOf(control.opacity.coerceIn(0, 100).toString()) }
    var bgArgb by remember(control.id) { mutableStateOf(control.bgArgb) }
    var strokeArgb by remember(control.id) { mutableStateOf(control.strokeArgb) }
    var swipeable by remember(control.id) { mutableStateOf(control.swipeable) }
    var isToggle by remember(control.id) { mutableStateOf(control.isToggle) }
    var autoSprint by remember(control.id) { mutableStateOf(control.autoSprint) }
    var deadzone by remember(control.id) { mutableFloatStateOf(control.deadzone) }
    var joystickShape by remember(control.id) { mutableStateOf(control.joystickShape) }
    var drawerOrientation by remember(control.id) { mutableStateOf(control.drawerOrientation) }
    var drawerChildren by remember(control.id) { mutableStateOf(control.children) }

    val isMacroControl = control.type == ControlType.MACRO || control.macroSlots.size > 1 || control.extraKeyCodes.isNotEmpty()
    var simultaneousMode by remember(control.id) { mutableStateOf(control.isSimultaneousMode()) }
    var macroDelayMs by remember(control.id) {
        mutableIntStateOf(control.effectiveMacroDelayMs())
    }
    var lastSequentialDelayMs by remember(control.id) {
        mutableIntStateOf(
            if (control.macroDelayMs > 0) control.macroDelayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
            else 40
        )
    }
    var macroSlots by remember(control.id) {
        val initial = if (control.macroSlots.isNotEmpty()) {
            val legacySeqWithoutGlobal = control.simultaneousMode == null &&
                !control.isSimultaneousMode() &&
                control.macroDelayMs == 0
            control.macroSlots.take(OverlayControl.MAX_MACRO_SLOTS).mapIndexed { idx, slot ->
                val clampedDelay = if (idx == 0) 0 else slot.delayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
                slot.copy(
                    delayMs = clampedDelay,
                    useCustomDelay = if (idx == 0) false else (slot.useCustomDelay || (legacySeqWithoutGlobal && clampedDelay > 0))
                )
            }
        } else {
            val codes = buildList {
                if (control.keyCode != MouseKeyCodes.KEY_NONE) add(control.keyCode)
                control.extraKeyCodes.forEach { if (it != MouseKeyCodes.KEY_NONE) add(it) }
            }.ifEmpty { listOf(MouseKeyCodes.MOUSE_RMB) }.take(OverlayControl.MAX_MACRO_SLOTS)
            codes.map { MacroSlot(keyCode = it, delayMs = 0) }
        }
        mutableStateOf(initial)
    }

    var showKeyPicker by remember { mutableStateOf(false) }
    var editingMacroSlotIndex by remember { mutableStateOf<Int?>(null) }
    var editingChild by remember { mutableStateOf<OverlayControl?>(null) }

    val widthVal = widthText.replace(',', '.').toFloatOrNull()?.coerceIn(24f, 360f) ?: control.widthDp
    val heightVal = heightText.replace(',', '.').toFloatOrNull()?.coerceIn(24f, 360f) ?: control.heightDp
    val evalCtx = ExpressionEvaluator.Context(screenWidthDp, screenHeightDp, widthVal, heightVal)
    val xEval = ExpressionEvaluator.evaluate(xExpr, evalCtx)
    val yEval = ExpressionEvaluator.evaluate(yExpr, evalCtx)
    val density = LocalDensity.current.density.coerceAtLeast(0.5f)

    val bgPreview = ColorUtils.parseArgbOrNull(bgArgb)
    val strokePreview = ColorUtils.parseArgbOrNull(strokeArgb)

    fun buildCurrentControl(): OverlayControl {
        val resolvedGlobalDelay = if (simultaneousMode) {
            0
        } else {
            macroDelayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
        }
        val normalizedSlots = if (isMacroControl) {
            macroSlots
                .take(OverlayControl.MAX_MACRO_SLOTS)
                .mapIndexed { idx, slot ->
                    val slotDelay = when {
                        idx == 0 -> 0
                        slot.useCustomDelay -> slot.delayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
                        else -> resolvedGlobalDelay
                    }
                    slot.copy(
                        delayMs = slotDelay,
                        useCustomDelay = if (idx == 0) false else slot.useCustomDelay
                    )
                }
        } else {
            emptyList()
        }
        val resolvedPrimaryKey = if (isMacroControl) {
            normalizedSlots.firstOrNull()?.keyCode ?: keyCode
        } else {
            keyCode
        }
        val resolvedExtraKeys = if (isMacroControl) {
            normalizedSlots.drop(1).map { it.keyCode }
        } else {
            emptyList()
        }
        val resolvedMode = if (isMacroControl) {
            if (simultaneousMode) MacroExecutionMode.SIMULTANEOUS else MacroExecutionMode.SEQUENTIAL
        } else {
            control.macroExecutionMode
        }

        return control.copy(
            name = name.trim().ifEmpty { control.name },
            keyCode = resolvedPrimaryKey,
            extraKeyCodes = resolvedExtraKeys,
            macroSlots = normalizedSlots,
            macroExecutionMode = resolvedMode,
            simultaneousMode = if (isMacroControl) simultaneousMode else control.simultaneousMode,
            macroDelayMs = if (isMacroControl) resolvedGlobalDelay else control.macroDelayMs,
            sprintKeyCode = if (control.type == ControlType.JOYSTICK) keyCode else control.sprintKeyCode,
            xExpression = xExpr.trim().ifEmpty { control.xExpression },
            yExpression = yExpr.trim().ifEmpty { control.yExpression },
            widthDp = widthVal,
            heightDp = heightVal,
            opacity = opacity.coerceIn(0, 100),
            bgArgb = if (ColorUtils.isValidArgbHex(bgArgb)) bgArgb.trim() else control.bgArgb,
            strokeArgb = if (ColorUtils.isValidArgbHex(strokeArgb)) strokeArgb.trim() else control.strokeArgb,
            swipeable = swipeable,
            isToggle = isToggle,
            autoSprint = autoSprint,
            deadzone = deadzone,
            joystickShape = joystickShape,
            drawerOrientation = drawerOrientation,
            children = drawerChildren
        )
    }

    fun buildClonedControl(): OverlayControl {
        val current = buildCurrentControl()
        val clonedChildren = current.children.map { child ->
            child.copy(id = UUID.randomUUID().toString())
        }
        if (isDrawerChild) {
            return current.copy(
                id = UUID.randomUUID().toString(),
                children = clonedChildren
            )
        }
        val offsetDp = 30f / density
        val currentXDp = ExpressionEvaluator.evaluateOrDefault(current.xExpression, evalCtx, 40f)
        val currentYDp = ExpressionEvaluator.evaluateOrDefault(current.yExpression, evalCtx, 40f)
        val maxXDp = (screenWidthDp - current.widthDp).coerceAtLeast(0f)
        val maxYDp = (screenHeightDp - current.heightDp).coerceAtLeast(0f)
        val nextXDp = if (currentXDp + offsetDp <= maxXDp) {
            currentXDp + offsetDp
        } else {
            (currentXDp - offsetDp).coerceAtLeast(0f)
        }
        val nextYDp = if (currentYDp + offsetDp <= maxYDp) {
            currentYDp + offsetDp
        } else {
            (currentYDp - offsetDp).coerceAtLeast(0f)
        }
        val candidateXExpr = ExpressionEvaluator.toResponsiveExpression(
            posDp = nextXDp,
            screenSpanDp = screenWidthDp,
            controlSpanDp = current.widthDp,
            screenVar = "\$screen_width",
            sizeVar = "\$width"
        )
        val candidateYExpr = ExpressionEvaluator.toResponsiveExpression(
            posDp = nextYDp,
            screenSpanDp = screenHeightDp,
            controlSpanDp = current.heightDp,
            screenVar = "\$screen_height",
            sizeVar = "\$height"
        )
        val evalNewX = ExpressionEvaluator.evaluateOrDefault(candidateXExpr, evalCtx, nextXDp)
        val evalNewY = ExpressionEvaluator.evaluateOrDefault(candidateYExpr, evalCtx, nextYDp)
        val finalXExpr = if (kotlin.math.abs(evalNewX - currentXDp) < offsetDp * 0.5f) {
            String.format(java.util.Locale.US, "%.1f", nextXDp)
        } else {
            candidateXExpr
        }
        val finalYExpr = if (kotlin.math.abs(evalNewY - currentYDp) < offsetDp * 0.5f) {
            String.format(java.util.Locale.US, "%.1f", nextYDp)
        } else {
            candidateYExpr
        }
        return current.copy(
            id = UUID.randomUUID().toString(),
            xExpression = finalXExpr,
            yExpression = finalYExpr,
            children = clonedChildren
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        OverlayModalFrame(
            title = if (isDrawerChild) "Drawer Child properties" else "Control properties",
            maxWidthDp = 500,
            onDismiss = onDismiss
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Type badge
                    Text(
                        text = if (isMacroControl) {
                            "TYPE: MACRO BUTTON • ${macroSlots.size}/${OverlayControl.MAX_MACRO_SLOTS} SLOTS"
                        } else {
                            "TYPE: ${control.type.name}"
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = if (isMacroControl) StatusAmber else MintCyan
                    )

                    // Name
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("prop_name_input"),
                        colors = darkTextFieldColors()
                    )

                    if (isMacroControl) {
                        MacroSlotsEditorSection(
                            slots = macroSlots,
                            simultaneousMode = simultaneousMode,
                            macroDelayMs = macroDelayMs,
                            onToggleSimultaneous = { nextSimultaneous ->
                                if (nextSimultaneous) {
                                    if (macroDelayMs > 0) lastSequentialDelayMs = macroDelayMs
                                    simultaneousMode = true
                                    macroDelayMs = 0
                                } else {
                                    simultaneousMode = false
                                    macroDelayMs = lastSequentialDelayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
                                }
                            },
                            onGlobalDelayChange = { nextDelayMs ->
                                val clamped = nextDelayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
                                macroDelayMs = clamped
                                lastSequentialDelayMs = clamped
                                macroSlots = macroSlots.mapIndexed { idx, slot ->
                                    if (idx > 0 && !slot.useCustomDelay) {
                                        slot.copy(delayMs = clamped)
                                    } else {
                                        slot
                                    }
                                }
                            },
                            onEditSlotKey = { slotIndex -> editingMacroSlotIndex = slotIndex },
                            onToggleSlotCustomDelay = { slotIndex, useCustom ->
                                if (slotIndex > 0) {
                                    macroSlots = macroSlots.mapIndexed { idx, slot ->
                                        if (idx == slotIndex) {
                                            slot.copy(
                                                useCustomDelay = useCustom,
                                                delayMs = if (useCustom) {
                                                    if (slot.delayMs > 0) slot.delayMs else macroDelayMs
                                                } else {
                                                    macroDelayMs
                                                }
                                            )
                                        } else {
                                            slot
                                        }
                                    }
                                }
                            },
                            onUpdateSlotDelay = { slotIndex, newDelayMs ->
                                val clamped = newDelayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)
                                macroSlots = macroSlots.mapIndexed { idx, slot ->
                                    if (idx == slotIndex) {
                                        slot.copy(delayMs = clamped, useCustomDelay = true)
                                    } else {
                                        slot
                                    }
                                }
                            },
                            onRemoveSlot = { slotIndex ->
                                if (macroSlots.size > 1) {
                                    macroSlots = macroSlots
                                        .filterIndexed { idx, _ -> idx != slotIndex }
                                        .mapIndexed { idx, s ->
                                            if (idx == 0) s.copy(delayMs = 0, useCustomDelay = false) else s
                                        }
                                }
                            },
                            onAddSlot = {
                                if (macroSlots.size < OverlayControl.MAX_MACRO_SLOTS) {
                                    val defaultCode = when (macroSlots.size) {
                                        0 -> MouseKeyCodes.MOUSE_RMB
                                        1 -> MouseKeyCodes.MOUSE_LMB
                                        2 -> KeyEvent.KEYCODE_SHIFT_LEFT
                                        3 -> KeyEvent.KEYCODE_SPACE
                                        4 -> KeyEvent.KEYCODE_E
                                        5 -> KeyEvent.KEYCODE_Q
                                        6 -> KeyEvent.KEYCODE_F
                                        7 -> KeyEvent.KEYCODE_R
                                        8 -> KeyEvent.KEYCODE_1
                                        else -> KeyEvent.KEYCODE_2
                                    }
                                    val inheritedDelay = if (simultaneousMode) 0 else macroDelayMs
                                    macroSlots = (macroSlots + MacroSlot(keyCode = defaultCode, delayMs = inheritedDelay, useCustomDelay = false))
                                        .take(OverlayControl.MAX_MACRO_SLOTS)
                                }
                            }
                        )
                    } else {
                        // Full-width clickable Key mapping button (single-key controls)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (control.type == ControlType.JOYSTICK) "Auto-Sprint Key mapping" else "Key mapping",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showKeyPicker = true }
                                    .testTag("prop_key_mapping_button"),
                                shape = RoundedCornerShape(10.dp),
                                color = MintCyanContainer.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MintCyan)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Filled.Keyboard,
                                            contentDescription = "Key mapping",
                                            tint = MintCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = KeyMappingCatalog.resolveLabel(keyCode),
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            color = TextPrimary
                                        )
                                    }
                                    Text(
                                        text = "CHANGE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MintCyan
                                    )
                                }
                            }
                        }
                    }

                    // X expression & Y expression (hidden for drawer children which auto-stack)
                    if (!isDrawerChild) {
                        OutlinedTextField(
                            value = xExpr,
                            onValueChange = { xExpr = it },
                            label = { Text("X expression") },
                            supportingText = {
                                Text(
                                    text = xEval.fold(
                                        onSuccess = { "= ${String.format(Locale.US, "%.1f", it)} dp" },
                                        onFailure = { "Invalid: ${it.message}" }
                                    ),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = if (xEval.isSuccess) MintCyan else StatusCrimson
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prop_x_expr_input"),
                            colors = darkTextFieldColors()
                        )

                        OutlinedTextField(
                            value = yExpr,
                            onValueChange = { yExpr = it },
                            label = { Text("Y expression") },
                            supportingText = {
                                Text(
                                    text = yEval.fold(
                                        onSuccess = { "= ${String.format(Locale.US, "%.1f", it)} dp" },
                                        onFailure = { "Invalid: ${it.message}" }
                                    ),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = if (yEval.isSuccess) MintCyan else StatusCrimson
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prop_y_expr_input"),
                            colors = darkTextFieldColors()
                        )

                        // Quick variable helper chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("\$screen_width", "\$screen_height", "\$width", "\$height").forEach { token ->
                                Surface(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable {
                                            if (token.contains("height")) yExpr = "$yExpr + $token"
                                            else xExpr = "$xExpr + $token"
                                        },
                                    shape = RoundedCornerShape(6.dp),
                                    color = ObsidianSurfaceElevated,
                                    border = BorderStroke(1.dp, ObsidianBorder)
                                ) {
                                    Text(
                                        text = token,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        color = TextSecondary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Width (dp) & Height (dp) numeric + 120Hz smooth sliders
                    val parsedWidth = widthText.replace(',', '.').toFloatOrNull()?.coerceIn(24f, 240f) ?: control.widthDp.coerceIn(24f, 240f)
                    val parsedHeight = heightText.replace(',', '.').toFloatOrNull()?.coerceIn(24f, 240f) ?: control.heightDp.coerceIn(24f, 240f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = widthText,
                                onValueChange = { widthText = it },
                                label = { Text("Width (dp)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("prop_width_input"),
                                colors = darkTextFieldColors()
                            )
                            com.example.ui.theme.MonoSmoothSlider(
                                value = parsedWidth,
                                valueRange = 24f..240f,
                                compact = true,
                                onLiveChange = { widthText = it.roundToInt().toString() },
                                onValueChangeFinished = { widthText = it.roundToInt().toString() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("prop_width_slider"),
                                colors = SliderDefaults.colors(
                                    thumbColor = MintCyan,
                                    activeTrackColor = MintCyan,
                                    inactiveTrackColor = ObsidianBorder
                                )
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = heightText,
                                onValueChange = { heightText = it },
                                label = { Text("Height (dp)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("prop_height_input"),
                                colors = darkTextFieldColors()
                            )
                            com.example.ui.theme.MonoSmoothSlider(
                                value = parsedHeight,
                                valueRange = 24f..240f,
                                compact = true,
                                onLiveChange = { heightText = it.roundToInt().toString() },
                                onValueChangeFinished = { heightText = it.roundToInt().toString() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("prop_height_slider"),
                                colors = SliderDefaults.colors(
                                    thumbColor = MintCyan,
                                    activeTrackColor = MintCyan,
                                    inactiveTrackColor = ObsidianBorder
                                )
                            )
                        }
                    }

                    // Opacity (0-100) numeric + slider
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Opacity (0–100)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                            OutlinedTextField(
                                value = opacityText,
                                onValueChange = { txt ->
                                    val digits = txt.filter { it.isDigit() }.take(3)
                                    opacityText = digits
                                    digits.toIntOrNull()?.let { opacity = it.coerceIn(0, 100) }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .width(84.dp)
                                    .testTag("prop_opacity_input"),
                                colors = darkTextFieldColors()
                            )
                        }
                        com.example.ui.theme.MonoSmoothSlider(
                            value = opacity.toFloat(),
                            valueRange = 0f..100f,
                            onLiveChange = {
                                val next = it.toInt().coerceIn(0, 100)
                                opacity = next
                                opacityText = next.toString()
                            },
                            onValueChangeFinished = {
                                val next = it.toInt().coerceIn(0, 100)
                                opacity = next
                                opacityText = next.toString()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = SliderDefaults.colors(
                                thumbColor = MintCyan,
                                activeTrackColor = MintCyan,
                                inactiveTrackColor = ObsidianBorder
                            )
                        )
                    }

                    // Background ARGB
                    ArgbInputRow(
                        label = "Background ARGB",
                        value = bgArgb,
                        previewColor = bgPreview,
                        tag = "prop_bg_argb_input",
                        presets = listOf("#4D000000", "#80121212", "#661D1D1D", "#662C2C2E", "#4D3E3E42"),
                        onValueChange = { bgArgb = it }
                    )

                    // Stroke ARGB
                    ArgbInputRow(
                        label = "Stroke ARGB",
                        value = strokeArgb,
                        previewColor = strokePreview,
                        tag = "prop_stroke_argb_input",
                        presets = listOf("#FFFFFFFF", "#FFD1D1D6", "#FF9E9E9E", "#FF525257", "#00FFFFFF"),
                        onValueChange = { strokeArgb = it }
                    )

                    HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))

                    // Control-specific behavior controls
                    when (control.type) {
                        ControlType.BUTTON, ControlType.MACRO -> {
                            PropertySwitchRow(
                                label = "Swipeable (Slide-to-Activate)",
                                checked = swipeable,
                                onCheckedChange = { swipeable = it }
                            )
                            PropertySwitchRow(
                                label = "Toggle Hold Mode",
                                checked = isToggle,
                                onCheckedChange = { isToggle = it }
                            )
                        }
                        ControlType.JOYSTICK -> {
                            Text(
                                text = "Joystick Shape",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                com.example.model.JoystickShape.entries.forEach { shapeOption ->
                                    val selected = joystickShape == shapeOption
                                    val shapeLabel = if (shapeOption == com.example.model.JoystickShape.SQUARE) {
                                        "Square"
                                    } else {
                                        "Round"
                                    }
                                    val shapeTag = if (shapeOption == com.example.model.JoystickShape.SQUARE) {
                                        "prop_joystick_shape_square"
                                    } else {
                                        "prop_joystick_shape_round"
                                    }
                                    FilterChip(
                                        selected = selected,
                                        onClick = { joystickShape = shapeOption },
                                        label = { Text(shapeLabel) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag(shapeTag),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MintCyanContainer,
                                            selectedLabelColor = MintCyan
                                        )
                                    )
                                }
                            }
                            Text(
                                text = if (joystickShape == com.example.model.JoystickShape.SQUARE) {
                                    "Axial X/Y clamping — diagonal corners output full X and Y simultaneously"
                                } else {
                                    "Radial clamping — smooth circular boundary travel"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            PropertySwitchRow(
                                label = "Auto-Sprint at Outer Edge",
                                checked = autoSprint,
                                onCheckedChange = { autoSprint = it }
                            )
                            Text(
                                text = "Deadzone: ${(deadzone * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                            com.example.ui.theme.MonoSmoothSlider(
                                value = deadzone,
                                valueRange = 0.08f..0.45f,
                                onLiveChange = { deadzone = it },
                                onValueChangeFinished = { deadzone = it },
                                modifier = Modifier.fillMaxWidth(),
                                colors = SliderDefaults.colors(thumbColor = TacticalAzure, activeTrackColor = TacticalAzure)
                            )
                        }
                        ControlType.DRAWER -> {
                            Text("Drawer Stack Orientation", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DrawerOrientation.entries.forEach { orient ->
                                    val selected = drawerOrientation == orient
                                    FilterChip(
                                        selected = selected,
                                        onClick = { drawerOrientation = orient },
                                        label = { Text(orient.name) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MintCyanContainer,
                                            selectedLabelColor = MintCyan
                                        )
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Drawer Buttons (${drawerChildren.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                TextButton(
                                    onClick = {
                                        val child = OverlayControl(
                                            id = UUID.randomUUID().toString(),
                                            type = ControlType.BUTTON,
                                            name = "Key ${drawerChildren.size + 1}",
                                            keyCode = KeyEvent.KEYCODE_F1,
                                            widthDp = widthVal,
                                            heightDp = 42f,
                                            swipeable = true
                                        )
                                        drawerChildren = drawerChildren + child
                                    }
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, tint = MintCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add Child", color = MintCyan)
                                }
                            }
                            drawerChildren.forEach { child ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    color = ObsidianSurfaceElevated,
                                    border = BorderStroke(1.dp, ObsidianBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(child.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                            Text(
                                                KeyMappingCatalog.resolveLabel(child.keyCode),
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 10.sp,
                                                color = MintCyan
                                            )
                                        }
                                        Row {
                                            IconButton(onClick = { editingChild = child }) {
                                                Icon(Icons.Filled.Edit, contentDescription = "Edit child", tint = TextSecondary, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { drawerChildren = drawerChildren.filterNot { it.id == child.id } }) {
                                                Icon(Icons.Filled.Delete, contentDescription = "Delete child", tint = StatusCrimson, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Clone & Delete Control Actions
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onClone != null) {
                            OutlinedButton(
                                onClick = { onClone(buildClonedControl()) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("prop_clone_control_button"),
                                border = BorderStroke(1.dp, TacticalAzure.copy(alpha = 0.8f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = TacticalAzure.copy(alpha = 0.16f),
                                    contentColor = TacticalAzure
                                )
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Clone control", modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("CLONE", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("prop_delete_control_button"),
                            border = BorderStroke(1.dp, StatusCrimson.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = StatusCrimsonContainer.copy(alpha = 0.45f),
                                contentColor = StatusCrimson
                            )
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete control", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("DELETE")
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))
                Spacer(Modifier.height(8.dp))

                // Footer CANCEL / SAVE
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("prop_cancel_button")
                    ) {
                        Text("CANCEL", color = TextSecondary)
                    }
                    Button(
                        onClick = { onSave(buildCurrentControl()) },
                        modifier = Modifier.testTag("prop_save_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = MintCyan, contentColor = OnMintCyan)
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isDrawerChild) "SAVE CHILD" else "SAVE",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (showKeyPicker) {
            KeyPickerOverlayModal(
                selectedKeyCode = keyCode,
                onSelectKey = { chosen ->
                    keyCode = chosen
                    showKeyPicker = false
                },
                onDismiss = { showKeyPicker = false }
            )
        }

        editingMacroSlotIndex?.let { slotIdx ->
            val currentSlotCode = macroSlots.getOrNull(slotIdx)?.keyCode ?: MouseKeyCodes.MOUSE_LMB
            KeyPickerOverlayModal(
                selectedKeyCode = currentSlotCode,
                onSelectKey = { chosen ->
                    macroSlots = macroSlots.mapIndexed { idx, s ->
                        if (idx == slotIdx) s.copy(keyCode = chosen) else s
                    }
                    editingMacroSlotIndex = null
                },
                onDismiss = { editingMacroSlotIndex = null }
            )
        }

        editingChild?.let { child ->
            ControlPropertiesModal(
                control = child,
                screenWidthDp = screenWidthDp,
                screenHeightDp = screenHeightDp,
                isDrawerChild = true,
                onSave = { updatedChild ->
                    drawerChildren = drawerChildren.map { if (it.id == updatedChild.id) updatedChild else it }
                    editingChild = null
                },
                onClone = { clonedChild ->
                    drawerChildren = drawerChildren + clonedChild
                    editingChild = null
                },
                onDelete = {
                    drawerChildren = drawerChildren.filterNot { it.id == child.id }
                    editingChild = null
                },
                onDismiss = { editingChild = null }
            )
        }
    }
}

@Composable
private fun MacroSlotsEditorSection(
    slots: List<MacroSlot>,
    simultaneousMode: Boolean,
    macroDelayMs: Int,
    onToggleSimultaneous: (Boolean) -> Unit,
    onGlobalDelayChange: (Int) -> Unit,
    onEditSlotKey: (Int) -> Unit,
    onToggleSlotCustomDelay: (Int, Boolean) -> Unit,
    onUpdateSlotDelay: (Int, Int) -> Unit,
    onRemoveSlot: (Int) -> Unit,
    onAddSlot: () -> Unit
) {
    val isAtLimit = slots.size >= OverlayControl.MAX_MACRO_SLOTS
    val effectiveDisplayedDelayMs = if (simultaneousMode) 0 else macroDelayMs.coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ObsidianSurfaceElevated.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, StatusAmber.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header + strict X / 10 slot counter
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = "Macro slots",
                        tint = StatusAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Macro Key Slots",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isAtLimit) StatusAmber.copy(alpha = 0.2f) else MintCyanContainer,
                    border = BorderStroke(1.dp, if (isAtLimit) StatusAmber else MintCyan)
                ) {
                    Text(
                        text = "${slots.size} / ${OverlayControl.MAX_MACRO_SLOTS} SLOTS",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isAtLimit) StatusAmber else MintCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Zero-Latency / Simultaneous Press Toggle Switch
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ObsidianVoid.copy(alpha = 0.8f),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (simultaneousMode) MintCyan.copy(alpha = 0.7f) else StatusAmber.copy(alpha = 0.55f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Simultaneous / 0ms Latency",
                                style = MaterialTheme.typography.titleSmall,
                                fontSize = 13.sp,
                                color = if (simultaneousMode) MintCyan else TextPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (simultaneousMode) {
                                    "All mapped keys fire together in a single 0ms burst."
                                } else {
                                    "Sequential tap-and-release order with custom delay."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = simultaneousMode,
                            onCheckedChange = onToggleSimultaneous,
                            modifier = Modifier.testTag("macro_simultaneous_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = OnMintCyan,
                                checkedTrackColor = MintCyan,
                                uncheckedThumbColor = StatusAmber,
                                uncheckedTrackColor = ObsidianSurfaceElevated
                            )
                        )
                    }

                    HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.55f))

                    // Global Macro Speed / Delay Slider (0 ms - 500 ms in 1 ms steps; locked at 0 ms when Simultaneous ON)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (simultaneousMode) 0.5f else 1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Macro Speed / Delay",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (simultaneousMode) TextSecondary else TextPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (simultaneousMode) ObsidianSurfaceElevated else StatusAmber.copy(alpha = 0.18f),
                                border = BorderStroke(
                                    1.dp,
                                    if (simultaneousMode) ObsidianBorder else StatusAmber.copy(alpha = 0.7f)
                                )
                            ) {
                                Text(
                                    text = if (simultaneousMode) "0 ms (Locked)" else "$effectiveDisplayedDelayMs ms",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (simultaneousMode) MintCyan else StatusAmber,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                        .testTag("macro_delay_readout")
                                )
                            }
                        }

                        com.example.ui.theme.MonoSmoothSlider(
                            value = effectiveDisplayedDelayMs.toFloat(),
                            valueRange = 0f..OverlayControl.MAX_MACRO_DELAY_MS.toFloat(),
                            enabled = !simultaneousMode,
                            onLiveChange = { raw ->
                                onGlobalDelayChange(raw.roundToInt().coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS))
                            },
                            onValueChangeFinished = { raw ->
                                onGlobalDelayChange(raw.roundToInt().coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("macro_global_delay_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = StatusAmber,
                                activeTrackColor = StatusAmber,
                                inactiveTrackColor = ObsidianBorder,
                                disabledThumbColor = TextSecondary,
                                disabledActiveTrackColor = ObsidianBorder,
                                disabledInactiveTrackColor = ObsidianSurfaceElevated
                            )
                        )

                        if (!simultaneousMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                listOf(0, 15, 25, 50, 100, 250, 500).forEach { presetMs ->
                                    val selected = effectiveDisplayedDelayMs == presetMs
                                    Surface(
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clickable { onGlobalDelayChange(presetMs) },
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (selected) StatusAmber.copy(alpha = 0.24f) else ObsidianSurfaceElevated,
                                        border = BorderStroke(1.dp, if (selected) StatusAmber else ObsidianBorder)
                                    ) {
                                        Text(
                                            text = "${presetMs}ms",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp,
                                            color = if (selected) StatusAmber else TextSecondary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Individual slots (Slot 1..Slot 10, scrolls smoothly inside modal)
            slots.forEachIndexed { index, slot ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Per-slot optional delay override (0ms–500ms in 1ms steps) in Sequential mode for Slot 2..10
                    if (!simultaneousMode && index > 0) {
                        val slotDelayMs = if (slot.useCustomDelay) slot.delayMs else effectiveDisplayedDelayMs
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(ObsidianVoid.copy(alpha = 0.7f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (slot.useCustomDelay) {
                                        "Slot ${index + 1} Custom Delay: $slotDelayMs ms"
                                    } else {
                                        "Slot ${index + 1} uses global ($effectiveDisplayedDelayMs ms)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (slot.useCustomDelay) StatusAmber else TextSecondary
                                )
                                Surface(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { onToggleSlotCustomDelay(index, !slot.useCustomDelay) }
                                        .testTag("macro_slot_custom_toggle_${index + 1}"),
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (slot.useCustomDelay) StatusAmber.copy(alpha = 0.22f) else ObsidianSurfaceElevated,
                                    border = BorderStroke(1.dp, if (slot.useCustomDelay) StatusAmber else ObsidianBorder)
                                ) {
                                    Text(
                                        text = if (slot.useCustomDelay) "OVERRIDE ON" else "CUSTOM",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (slot.useCustomDelay) StatusAmber else TextSecondary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            if (slot.useCustomDelay) {
                                com.example.ui.theme.MonoSmoothSlider(
                                    value = slot.delayMs.toFloat(),
                                    valueRange = 0f..OverlayControl.MAX_MACRO_DELAY_MS.toFloat(),
                                    onLiveChange = { raw ->
                                        onUpdateSlotDelay(index, raw.roundToInt().coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS))
                                    },
                                    onValueChangeFinished = { raw ->
                                        onUpdateSlotDelay(index, raw.roundToInt().coerceIn(0, OverlayControl.MAX_MACRO_DELAY_MS))
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("macro_slot_delay_slider_${index + 1}"),
                                    colors = SliderDefaults.colors(
                                        thumbColor = StatusAmber,
                                        activeTrackColor = StatusAmber,
                                        inactiveTrackColor = ObsidianBorder
                                    )
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    listOf(0, 15, 25, 50, 100, 250, 500).forEach { presetMs ->
                                        val selected = slot.delayMs == presetMs
                                        Surface(
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clickable { onUpdateSlotDelay(index, presetMs) },
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (selected) StatusAmber.copy(alpha = 0.24f) else ObsidianSurfaceElevated,
                                            border = BorderStroke(1.dp, if (selected) StatusAmber else ObsidianBorder)
                                        ) {
                                            Text(
                                                text = "${presetMs}ms",
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 10.sp,
                                                color = if (selected) StatusAmber else TextSecondary,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Key-mapping slot row
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onEditSlotKey(index) }
                            .testTag("macro_slot_row_${index + 1}"),
                        shape = RoundedCornerShape(10.dp),
                        color = ObsidianVoid,
                        border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = StatusAmber.copy(alpha = 0.18f),
                                    border = BorderStroke(1.dp, StatusAmber.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        text = "SLOT ${index + 1}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = StatusAmber,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = KeyMappingCatalog.resolveLabel(slot.keyCode),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = TextPrimary,
                                    maxLines = 1
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "SET",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintCyan,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                                if (slots.size > 1) {
                                    IconButton(
                                        onClick = { onRemoveSlot(index) },
                                        modifier = Modifier.testTag("macro_slot_remove_${index + 1}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Remove Slot ${index + 1}",
                                            tint = StatusCrimson,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Disabled once MAX_MACRO_SLOTS (10) slots are filled
            OutlinedButton(
                onClick = onAddSlot,
                enabled = !isAtLimit,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("macro_add_slot_button"),
                border = BorderStroke(
                    1.dp,
                    if (isAtLimit) ObsidianBorder else MintCyan.copy(alpha = 0.8f)
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (isAtLimit) ObsidianVoid.copy(alpha = 0.5f) else MintCyanContainer.copy(alpha = 0.35f),
                    contentColor = MintCyan,
                    disabledContentColor = TextSecondary
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isAtLimit) {
                        "Maximum ${OverlayControl.MAX_MACRO_SLOTS} Slots Reached (${OverlayControl.MAX_MACRO_SLOTS}/${OverlayControl.MAX_MACRO_SLOTS})"
                    } else {
                        "+ Add Slot (${slots.size}/${OverlayControl.MAX_MACRO_SLOTS})"
                    },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun ArgbInputRow(
    label: String,
    value: String,
    previewColor: Color?,
    tag: String,
    presets: List<String>,
    onValueChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(previewColor ?: Color.Transparent)
                    .border(1.5.dp, if (previewColor != null) MintCyan else StatusCrimson, RoundedCornerShape(8.dp))
            )
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(label) },
                singleLine = true,
                isError = previewColor == null,
                modifier = Modifier
                    .weight(1f)
                    .testTag(tag),
                colors = darkTextFieldColors()
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { hex ->
                val c = ColorUtils.parseArgbOrDefault(hex, Color.Black)
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(c)
                        .border(1.dp, ObsidianBorder, CircleShape)
                        .clickable { onValueChange(hex) }
                )
            }
        }
    }
}

@Composable
private fun PropertySwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = OnMintCyan, checkedTrackColor = MintCyan)
        )
    }
}

@Composable
fun OverlayModalFrame(
    title: String,
    maxWidthDp: Int = 460,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAD000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .widthIn(max = maxWidthDp.dp)
                .fillMaxWidth()
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(16.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            tonalElevation = 8.dp
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

@Composable
private fun darkTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MintCyan,
    unfocusedBorderColor = ObsidianBorder,
    focusedContainerColor = ObsidianVoid,
    unfocusedContainerColor = ObsidianVoid,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedLabelColor = MintCyan,
    unfocusedLabelColor = TextSecondary
)
