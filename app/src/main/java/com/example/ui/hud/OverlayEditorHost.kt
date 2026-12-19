package com.example.ui.hud

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.input.InputDispatcher
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.DrawerOrientation
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.model.OverlayInputMode
import com.example.model.OverlaySettings
import com.example.ui.theme.MintCyan
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.delay
import java.util.UUID

/**
 * Shared full HUD + Pojav Editor Host used by both FloatingOverlayService and HudSandboxActivity.
 */
@Composable
fun OverlayEditorHost(
    profiles: List<ControlProfile>,
    activeProfile: ControlProfile?,
    settings: OverlaySettings,
    inputDispatcher: InputDispatcher,
    initialEditMode: Boolean = false,
    enableBackgroundTouchLook: Boolean = false,
    exitLabel: String = "Stop Overlay",
    onSelectProfile: (String) -> Unit,
    onSaveProfile: (ControlProfile) -> Unit,
    onCreateProfile: (name: String, cloneFrom: ControlProfile?) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onToggleVirtualCursor: (Boolean) -> Unit,
    onCycleOverlayInputMode: (OverlayInputMode) -> Unit = {},
    onToggleGridSnap: (Boolean) -> Unit,
    onTriggerImportJson: () -> Unit,
    onTriggerExportJson: (ControlProfile) -> Unit,
    onCameraLookDelta: (Float, Float) -> Unit = { _, _ -> },
    onModalStateChanged: (isModalOpen: Boolean) -> Unit = {},
    onEditModeChanged: (isEditMode: Boolean) -> Unit = {},
    onCloseOrStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    var isEditMode by remember { mutableStateOf(initialEditMode) }
    var isToolbarVisible by remember { mutableStateOf(true) }
    var isHudVisible by remember { mutableStateOf(true) }

    var draftControls by remember(activeProfile?.id, activeProfile?.updatedAt) {
        mutableStateOf(activeProfile?.controls ?: emptyList())
    }
    var hasUnsavedChanges by remember(activeProfile?.id, activeProfile?.updatedAt) {
        mutableStateOf(false)
    }

    var showAddModal by remember { mutableStateOf(false) }
    var showProfilesModal by remember { mutableStateOf(false) }
    var editingControl by remember { mutableStateOf<OverlayControl?>(null) }
    var isEditingNewControl by remember { mutableStateOf(false) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedControlIds by remember(activeProfile?.id) { mutableStateOf<Set<String>>(emptySet()) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    val anyModalOpen = showAddModal || showProfilesModal || editingControl != null
    LaunchedEffect(anyModalOpen) {
        onModalStateChanged(anyModalOpen)
    }
    LaunchedEffect(isEditMode) {
        if (!isEditMode) {
            isMultiSelectMode = false
            selectedControlIds = emptySet()
        }
    }

    val latestCursorEnabled by rememberUpdatedState(settings.virtualCursorEnabled)
    val latestOnToggleCursor by rememberUpdatedState(onToggleVirtualCursor)

    DisposableEffect(inputDispatcher) {
        val callback: () -> Unit = {
            latestOnToggleCursor(!latestCursorEnabled)
        }
        inputDispatcher.onToggleVirtualCursor = callback
        onDispose {
            if (inputDispatcher.onToggleVirtualCursor === callback) {
                inputDispatcher.onToggleVirtualCursor = null
            }
        }
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(2200L)
            toastMessage = null
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenWidthDp = maxWidth.value
        val screenHeightDp = maxHeight.value
        val screenWidthPx = with(density) { maxWidth.toPx() }
        val screenHeightPx = with(density) { maxHeight.toPx() }

        // 1. Main Interactive HUD Canvas
        OverlayHudCanvas(
            controls = draftControls,
            settings = settings,
            isEditMode = isEditMode,
            isHudVisible = isHudVisible,
            inputDispatcher = inputDispatcher,
            enableBackgroundTouchLook = enableBackgroundTouchLook,
            selectedControlIds = if (isMultiSelectMode) selectedControlIds else emptySet(),
            onCameraLookDelta = onCameraLookDelta,
            onControlTappedInEdit = { ctrl ->
                if (isMultiSelectMode) {
                    if (ctrl.type == ControlType.BUTTON || ctrl.type == ControlType.MACRO) {
                        selectedControlIds = if (ctrl.id in selectedControlIds) {
                            selectedControlIds - ctrl.id
                        } else {
                            selectedControlIds + ctrl.id
                        }
                    } else {
                        toastMessage = "Swipeable applies to buttons & macros"
                    }
                } else {
                    isEditingNewControl = false
                    editingControl = ctrl
                }
            },
            onControlMovedInEdit = { controlId, newXExpr, newYExpr ->
                draftControls = draftControls.map { c ->
                    if (c.id == controlId) c.copy(xExpression = newXExpr, yExpression = newYExpr) else c
                }
                hasUnsavedChanges = true
            }
        )

        // 2. Top Floating Editor Toolbar (when Edit Mode & Toolbar visible)
        if (isEditMode && isToolbarVisible) {
            TopEditorToolbar(
                profiles = profiles,
                activeProfile = activeProfile,
                hasUnsavedChanges = hasUnsavedChanges,
                isMultiSelectMode = isMultiSelectMode,
                selectedCount = selectedControlIds.size,
                onToggleMultiSelectMode = {
                    isMultiSelectMode = !isMultiSelectMode
                    if (!isMultiSelectMode) {
                        selectedControlIds = emptySet()
                    }
                },
                onSelectAllButtons = {
                    selectedControlIds = draftControls
                        .filter { it.type == ControlType.BUTTON || it.type == ControlType.MACRO }
                        .map { it.id }
                        .toSet()
                },
                onClearSelection = {
                    selectedControlIds = emptySet()
                },
                onBulkSetSwipeable = { enabled ->
                    if (selectedControlIds.isNotEmpty()) {
                        val updatedControls = draftControls.map { c ->
                            if (c.id in selectedControlIds && (c.type == ControlType.BUTTON || c.type == ControlType.MACRO)) {
                                c.copy(swipeable = enabled)
                            } else {
                                c
                            }
                        }
                        val count = selectedControlIds.size
                        draftControls = updatedControls
                        val base = activeProfile ?: ControlProfile(id = "default", name = "default")
                        onSaveProfile(base.copy(controls = updatedControls))
                        hasUnsavedChanges = false
                        toastMessage = "Swipeable ${if (enabled) "ON" else "OFF"} for $count ${if (count == 1) "button" else "buttons"}"
                    }
                },
                onSelectProfile = { id ->
                    isMultiSelectMode = false
                    selectedControlIds = emptySet()
                    onSelectProfile(id)
                    hasUnsavedChanges = false
                },
                onOpenProfiles = { showProfilesModal = true },
                onHideToolbar = {
                    isToolbarVisible = false
                    toastMessage = "Toolbar hidden — tap floating ball to show or exit Edit Mode"
                },
                onOpenAdd = { showAddModal = true },
                onSave = {
                    val base = activeProfile ?: ControlProfile(id = "default", name = "default")
                    val updated = base.copy(controls = draftControls)
                    onSaveProfile(updated)
                    hasUnsavedChanges = false
                    toastMessage = "Saved \"${updated.name}\" (${draftControls.size} controls)"
                },
                onImport = { onTriggerImportJson() },
                onExport = {
                    val base = activeProfile ?: ControlProfile(id = "default", name = "default")
                    onTriggerExportJson(base.copy(controls = draftControls))
                },
                onClose = {
                    if (hasUnsavedChanges && activeProfile != null) {
                        onSaveProfile(activeProfile.copy(controls = draftControls))
                        hasUnsavedChanges = false
                    }
                    isMultiSelectMode = false
                    selectedControlIds = emptySet()
                    isEditMode = false
                    onEditModeChanged(false)
                    toastMessage = "Switched to Play Mode"
                },
                modifier = Modifier.align(Alignment.TopCenter)
            )
        } else if (isEditMode && !isToolbarVisible) {
            Surface(
                onClick = {
                    isEditMode = false
                    onEditModeChanged(false)
                },
                shape = RoundedCornerShape(16.dp),
                color = ObsidianVoid.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MintCyan),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
            ) {
                Text(
                    text = "Edit Mode • Tap to Return to Game",
                    color = MintCyan,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // 3. Draggable Floating Toggle Ball
        FloatingToggleBall(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            isEditMode = isEditMode,
            isToolbarVisible = isToolbarVisible,
            isHudVisible = isHudVisible,
            isVirtualCursorEnabled = settings.virtualCursorEnabled,
            isGridSnapEnabled = settings.gridSnapEnabled,
            onToggleEditMode = {
                isEditMode = !isEditMode
                if (isEditMode) isToolbarVisible = true
                onEditModeChanged(isEditMode)
            },
            onToggleToolbar = { isToolbarVisible = !isToolbarVisible },
            onToggleHudVisible = { isHudVisible = !isHudVisible },
            onToggleVirtualCursor = { onToggleVirtualCursor(!settings.virtualCursorEnabled) },
            onToggleGridSnap = { onToggleGridSnap(!settings.gridSnapEnabled) },
            onStopOrExit = onCloseOrStop,
            exitLabel = exitLabel
        )

        // 3b. Pinned, Non-Draggable Mode Cycle Button (M-A -> M-B -> M-C) visible across all layouts
        PinnedModeCycleButton(
            inputMode = settings.resolveOverlayInputMode(),
            isCursorEnabled = settings.virtualCursorEnabled,
            onTapCycle = {
                inputDispatcher.releaseAll()
                val nextMode = settings.resolveOverlayInputMode().next()
                onCycleOverlayInputMode(nextMode)
                toastMessage = "${nextMode.badgeLabel} · ${nextMode.displayName}"
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = 124.dp)
        )

        // 4. Editor Modals (in-tree for crash-free WindowManager compatibility)
        if (showAddModal) {
            AddControlModal(
                onAddType = { type ->
                    val created = createNewControl(type, draftControls)
                    showAddModal = false
                    isEditingNewControl = true
                    editingControl = created
                },
                onDismiss = { showAddModal = false }
            )
        }

        if (showProfilesModal) {
            ProfilesOverlayModal(
                profiles = profiles,
                activeProfileId = activeProfile?.id ?: "default",
                onSelectProfile = { id ->
                    onSelectProfile(id)
                    showProfilesModal = false
                },
                onCreateProfile = { name, clone ->
                    val source = if (clone) activeProfile?.copy(controls = draftControls) else null
                    onCreateProfile(name, source)
                    showProfilesModal = false
                    toastMessage = "Created profile \"$name\""
                },
                onDeleteProfile = { id ->
                    onDeleteProfile(id)
                    toastMessage = "Deleted profile"
                },
                onDismiss = { showProfilesModal = false }
            )
        }

        editingControl?.let { target ->
            ControlPropertiesModal(
                control = target,
                screenWidthDp = screenWidthDp,
                screenHeightDp = screenHeightDp,
                onSave = { updated ->
                    val nextControls = if (isEditingNewControl || draftControls.none { it.id == updated.id }) {
                        draftControls + updated
                    } else {
                        draftControls.map { if (it.id == updated.id) updated else it }
                    }
                    draftControls = nextControls
                    val base = activeProfile ?: ControlProfile(id = "default", name = "default")
                    val savedProfile = base.copy(controls = nextControls)
                    onSaveProfile(savedProfile)
                    hasUnsavedChanges = false
                    isEditingNewControl = false
                    editingControl = null
                    toastMessage = "Saved \"${updated.name}\" to ${savedProfile.name}"
                },
                onClone = { cloned ->
                    val withOriginal = if (draftControls.none { it.id == target.id }) {
                        draftControls + target
                    } else {
                        draftControls
                    }
                    val nextControls = withOriginal + cloned
                    draftControls = nextControls
                    val base = activeProfile ?: ControlProfile(id = "default", name = "default")
                    onSaveProfile(base.copy(controls = nextControls))
                    hasUnsavedChanges = false
                    isEditingNewControl = false
                    editingControl = null
                    toastMessage = "Cloned \"${cloned.name}\""
                },
                onDelete = {
                    val nextControls = draftControls.filterNot { it.id == target.id }
                    draftControls = nextControls
                    if (!isEditingNewControl) {
                        val base = activeProfile ?: ControlProfile(id = "default", name = "default")
                        onSaveProfile(base.copy(controls = nextControls))
                    }
                    hasUnsavedChanges = false
                    isEditingNewControl = false
                    editingControl = null
                    toastMessage = "Deleted \"${target.name}\""
                },
                onDismiss = {
                    isEditingNewControl = false
                    editingControl = null
                }
            )
        }

        // 5. Status Toast Pill
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = ObsidianVoid.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.7f)),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = toastMessage.orEmpty(),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

private fun createNewControl(type: ControlType, existingControls: List<OverlayControl>): OverlayControl {
    return when (type) {
        ControlType.BUTTON -> OverlayControl(
            id = UUID.randomUUID().toString(),
            type = ControlType.BUTTON,
            name = "Key",
            keyCode = KeyEvent.KEYCODE_SPACE,
            xExpression = "(\$screen_width - \$width) * 0.5",
            yExpression = "(\$screen_height - \$height) * 0.5",
            widthDp = 60f,
            heightDp = 56f,
            opacity = 85,
            bgArgb = "#4D000000",
            strokeArgb = "#FFFFFFFF"
        )
        ControlType.MACRO -> {
            val macroIndex = existingControls.count { it.type == ControlType.MACRO } + 1
            val offsetStep = ((macroIndex - 1) % 5) * 18
            OverlayControl(
                id = UUID.randomUUID().toString(),
                type = ControlType.MACRO,
                name = "Macro $macroIndex",
                keyCode = MouseKeyCodes.MOUSE_RMB,
                extraKeyCodes = listOf(MouseKeyCodes.MOUSE_LMB),
                macroSlots = listOf(
                    MacroSlot(keyCode = MouseKeyCodes.MOUSE_RMB, delayMs = 0),
                    MacroSlot(keyCode = MouseKeyCodes.MOUSE_LMB, delayMs = 40)
                ),
                macroExecutionMode = MacroExecutionMode.SEQUENTIAL,
                simultaneousMode = false,
                macroDelayMs = 40,
                xExpression = "(\$screen_width - \$width) * 0.5 + $offsetStep",
                yExpression = "(\$screen_height - \$height) * 0.5 + $offsetStep",
                widthDp = 64f,
                heightDp = 54f,
                opacity = 85,
                bgArgb = "#591A1A1C",
                strokeArgb = "#FFD1D1D6"
            )
        }
        ControlType.JOYSTICK -> OverlayControl(
            id = UUID.randomUUID().toString(),
            type = ControlType.JOYSTICK,
            name = "WASD",
            keyCode = KeyEvent.KEYCODE_W,
            xExpression = "36",
            yExpression = "\$screen_height - \$height - 40",
            widthDp = 126f,
            heightDp = 126f,
            opacity = 85,
            bgArgb = "#5918181A",
            strokeArgb = "#CCB4B4BA",
            autoSprint = true,
            sprintKeyCode = KeyEvent.KEYCODE_CTRL_LEFT,
            joystickShape = com.example.model.JoystickShape.SQUARE
        )
        ControlType.DRAWER -> OverlayControl(
            id = UUID.randomUUID().toString(),
            type = ControlType.DRAWER,
            name = "Drawer",
            keyCode = KeyEvent.KEYCODE_F1,
            xExpression = "\$screen_width - \$width - 36",
            yExpression = "72",
            widthDp = 64f,
            heightDp = 44f,
            opacity = 90,
            bgArgb = "#59141416",
            strokeArgb = "#FFE5E5EA",
            drawerOrientation = DrawerOrientation.VERTICAL,
            children = listOf(
                OverlayControl(
                    id = UUID.randomUUID().toString(),
                    type = ControlType.BUTTON,
                    name = "PRI",
                    keyCode = com.example.model.MouseKeyCodes.MOUSE_LMB,
                    widthDp = 64f,
                    heightDp = 42f,
                    swipeable = true
                ),
                OverlayControl(
                    id = UUID.randomUUID().toString(),
                    type = ControlType.BUTTON,
                    name = "SEC",
                    keyCode = com.example.model.MouseKeyCodes.MOUSE_RMB,
                    widthDp = 64f,
                    heightDp = 42f,
                    swipeable = true
                )
            )
        )
    }
}
