package com.example.ui.dashboard

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.input.ShizukuStatus
import com.example.model.AppTheme
import com.example.model.CameraLookMode
import com.example.model.ControlProfile
import com.example.model.InputBackendPreference
import com.example.model.OverlaySettings
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MonoActionButton
import com.example.ui.theme.MonoActivePillFill
import com.example.ui.theme.MonoBackgroundTop
import com.example.ui.theme.MonoBorder
import com.example.ui.theme.MonoBorderSubtle
import com.example.ui.theme.MonoDivider
import com.example.ui.theme.MonoLabeledSlider
import com.example.ui.theme.MonoOffWhite
import com.example.ui.theme.MonoPillTab
import com.example.ui.theme.MonoSectionCard
import com.example.ui.theme.MonoSmoothSlider
import com.example.ui.theme.MonoStatusBadge
import com.example.ui.theme.MonoSurface
import com.example.ui.theme.MonoSurfaceElevated
import com.example.ui.theme.MonoSwitchRow
import com.example.ui.theme.MonoWhite
import com.example.ui.theme.NexusTheme
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.monoSliderColors
import com.example.ui.theme.monoSwitchColors
import com.example.ui.theme.monoTextFieldColors
import com.example.ui.theme.paletteForTheme
import com.example.ui.theme.springPressScale
import kotlin.math.roundToInt
import java.util.Locale

private val SectionShape14 = RoundedCornerShape(14.dp)
private val SectionShape15 = RoundedCornerShape(15.dp)
private val SectionChipShape10 = RoundedCornerShape(10.dp)
private val SectionDialogShape20 = RoundedCornerShape(20.dp)
private val SectionButtonShape12 = RoundedCornerShape(12.dp)

@Composable
internal fun PermissionChecklistSection(
    uiState: DashboardUiState,
    onRequestOverlayPermission: () -> Unit,
    onRequestShizuku: () -> Unit,
    onReconnectShizuku: () -> Unit,
    onTestShizukuInjection: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onUpdateBackend: (InputBackendPreference) -> Unit
) {
    val diag = uiState.shizukuDiagnostics
    val shizukuReady = diag.status == ShizukuStatus.CONNECTED

    MonoSectionCard(
        title = "Input Engine & Permissions",
        subtitle = "Shizuku zero-root injection & system access",
        icon = Icons.Filled.Memory,
        trailing = {
            MonoStatusBadge(
                text = if (shizukuReady) "Shizuku Ready" else "Configure",
                active = shizukuReady
            )
        }
    ) {
        ChecklistItemRow(
            icon = Icons.Filled.Layers,
            title = "Display over other apps",
            subtitle = if (uiState.permissions.overlayGranted) {
                "Granted — floating controls active over games"
            } else {
                "Required to draw the floating control overlay"
            },
            ready = uiState.permissions.overlayGranted,
            actionLabel = if (uiState.permissions.overlayGranted) "Ready" else "Grant",
            tag = "perm_overlay_row",
            onClick = onRequestOverlayPermission
        )

        val shizukuSub = when (diag.status) {
            ShizukuStatus.CONNECTED -> "${diag.activeChannel} • ${diag.injectedCount} sent (${diag.lastEventSummary})"
            ShizukuStatus.PERMISSION_REQUIRED -> "Shizuku running — tap Authorize to grant access"
            ShizukuStatus.CONNECTING -> if (diag.isReconnecting) "Reconnecting UserService..." else "Binding Shizuku UserService..."
            ShizukuStatus.UNAVAILABLE -> if (diag.shizukuAppInstalled) {
                "Shizuku stopped — tap to open and start service"
            } else {
                "Install & start Shizuku for low-latency key injection"
            }
        }
        val shizukuAction = when (diag.status) {
            ShizukuStatus.CONNECTED -> "Active"
            ShizukuStatus.PERMISSION_REQUIRED -> "Authorize"
            ShizukuStatus.CONNECTING -> if (diag.isReconnecting) "Retrying" else "Binding"
            ShizukuStatus.UNAVAILABLE -> if (diag.shizukuAppInstalled) "Open" else "Check"
        }
        ChecklistItemRow(
            icon = Icons.Filled.Memory,
            title = "Shizuku Injection (Recommended)",
            subtitle = shizukuSub,
            ready = shizukuReady,
            actionLabel = shizukuAction,
            tag = "perm_shizuku_row",
            onClick = onRequestShizuku
        )

        // Monochrome Live Shizuku Diagnostics & Test Strip
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = SectionShape14,
            color = ObsidianVoid,
            border = BorderStroke(1.dp, if (shizukuReady) MonoBorderSubtle else MonoBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "INJECTED: ${diag.injectedCount}  •  FAILED: ${diag.failedCount}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (shizukuReady) MonoWhite else TextSecondary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = diag.lastError ?: "Channel: ${diag.activeChannel}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!shizukuReady || diag.lastError != null) {
                        TextButton(
                            onClick = onReconnectShizuku,
                            modifier = Modifier.testTag("reconnect_shizuku_button"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("REBIND", color = MonoOffWhite, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(SectionChipShape10)
                            .clickable(onClick = onTestShizukuInjection)
                            .testTag("test_shizuku_injection_button"),
                        shape = SectionChipShape10,
                        color = MonoSurfaceElevated,
                        border = BorderStroke(1.dp, MonoBorderSubtle)
                    ) {
                        Text(
                            text = "TEST KEY",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MonoWhite,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        val a11ySubtitle = when {
            uiState.accessibilityConnected -> "Enabled — gesture & back fallback active"
            uiState.permissions.accessibilityEnabledInSettings -> "Enabled in Settings but disconnected — toggle off/on after update"
            else -> "Optional fallback when Shizuku is unavailable"
        }
        val a11yAction = when {
            uiState.accessibilityConnected -> "Enabled"
            uiState.permissions.accessibilityEnabledInSettings -> "Reconnect"
            else -> "Enable"
        }
        ChecklistItemRow(
            icon = Icons.Filled.AccessibilityNew,
            title = "Accessibility Service Fallback",
            subtitle = a11ySubtitle,
            ready = uiState.accessibilityConnected,
            actionLabel = a11yAction,
            tag = "perm_accessibility_row",
            onClick = onOpenAccessibilitySettings
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ChecklistItemRow(
                icon = Icons.Filled.Notifications,
                title = "Overlay Service Notification",
                subtitle = if (uiState.permissions.notificationGranted) {
                    "Granted — quick overlay status in notification shade"
                } else {
                    "Recommended for persistent overlay foreground service"
                },
                ready = uiState.permissions.notificationGranted,
                actionLabel = if (uiState.permissions.notificationGranted) "Ready" else "Allow",
                tag = "perm_notifications_row",
                onClick = onRequestNotifications
            )
        }

        HorizontalDivider(color = MonoDivider)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preferred Input Backend", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InputBackendPreference.entries.forEach { pref ->
                    val selected = uiState.settings.preferredBackend == pref
                    MonoPillTab(
                        label = pref.name.lowercase(Locale.US).replaceFirstChar { it.uppercase() },
                        selected = selected,
                        onClick = { onUpdateBackend(pref) },
                        tag = "backend_chip_${pref.name.lowercase(Locale.US)}"
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SectionShape14)
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = SectionShape14,
        color = MonoSurfaceElevated,
        border = BorderStroke(1.dp, if (ready) MonoBorderSubtle else MonoBorder)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (ready) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = title,
                tint = if (ready) MonoWhite else TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(1.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Spacer(Modifier.width(8.dp))
            MonoStatusBadge(text = actionLabel, active = ready, showDot = false)
        }
    }
}

@Composable
internal fun ProfilesSection(
    profiles: List<ControlProfile>,
    activeProfileId: String,
    onSelectProfile: (String) -> Unit,
    onOpenNewDialog: () -> Unit,
    onEditInSandbox: (ControlProfile) -> Unit,
    onImportJson: () -> Unit,
    onExportJson: (ControlProfile) -> Unit,
    onDeleteProfile: (String) -> Unit
) {
    MonoSectionCard(
        title = "Control Profiles",
        subtitle = "Native & PojavLauncher JSON layout backups",
        icon = Icons.Filled.Layers,
        trailing = {
            MonoStatusBadge(text = "${profiles.size} Saved", active = true, showDot = false)
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MonoActionButton(
                text = "New Profile",
                icon = Icons.Filled.Add,
                primary = true,
                onClick = onOpenNewDialog,
                tag = "dashboard_new_profile_button",
                modifier = Modifier.weight(1f)
            )
            MonoActionButton(
                text = "Import JSON",
                icon = Icons.Filled.FileUpload,
                primary = false,
                onClick = onImportJson,
                tag = "dashboard_import_json_button",
                modifier = Modifier.weight(1f)
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            profiles.forEach { profile ->
                val isActive = profile.id == activeProfileId
                val c = NexusTheme.colors
                val cardShape = SectionShape15
                val glowModifier = if (isActive) {
                    Modifier.shadow(
                        elevation = 8.dp,
                        shape = cardShape,
                        ambientColor = c.activePillGlow,
                        spotColor = c.activePillGlow
                    )
                } else {
                    Modifier
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(glowModifier)
                        .clip(cardShape)
                        .clickable { onSelectProfile(profile.id) }
                        .testTag("dashboard_profile_card_${profile.name}"),
                    shape = cardShape,
                    color = if (isActive) c.activePillFill else c.surfaceElevated,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isActive) c.activePillBorder else c.border
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MonoWhite,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(8.dp))
                                MonoStatusBadge(
                                    text = "${profile.controls.size} ctrls",
                                    active = isActive,
                                    showDot = isActive
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onEditInSandbox(profile) },
                                    modifier = Modifier.testTag("edit_profile_${profile.name}")
                                ) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = "Edit ${profile.name}",
                                        tint = MonoWhite,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onExportJson(profile) },
                                    modifier = Modifier.testTag("export_profile_${profile.name}")
                                ) {
                                    Icon(
                                        Icons.Filled.FileDownload,
                                        contentDescription = "Export ${profile.name} JSON",
                                        tint = MonoOffWhite,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (profiles.size > 1) {
                                    IconButton(
                                        onClick = { onDeleteProfile(profile.id) },
                                        modifier = Modifier.testTag("dashboard_delete_profile_${profile.name}")
                                    ) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = "Delete ${profile.name}",
                                            tint = TextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (profile.description.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = profile.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ThemeSelectorSection(
    selectedTheme: AppTheme,
    onSelectTheme: (AppTheme) -> Unit
) {
    val activeColors = NexusTheme.colors
    MonoSectionCard(
        title = "Themes",
        subtitle = "Glowing color presets & dark tinted surfaces",
        icon = Icons.Filled.Palette,
        trailing = {
            MonoStatusBadge(
                text = selectedTheme.displayName,
                active = true,
                showDot = true
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTheme.entries.forEach { themeOption ->
                val preview = remember(themeOption) { paletteForTheme(themeOption) }
                val isSelected = themeOption == selectedTheme
                val rowShape = SectionShape14
                val interactionSource = remember { MutableInteractionSource() }
                val previewGlow = if (preview.isMonochrome) {
                    Color(0x66FFFFFF)
                } else {
                    preview.primaryButtonGlow
                }
                val previewGradient = remember(
                    preview.isMonochrome,
                    preview.primaryButtonStart,
                    preview.primaryButtonEnd
                ) {
                    if (preview.isMonochrome) {
                        Brush.linearGradient(colors = listOf(Color(0xFFFFFFFF), Color(0xFF424246)))
                    } else {
                        Brush.linearGradient(
                            colors = listOf(
                                preview.primaryButtonStart,
                                preview.primaryButtonEnd
                            )
                        )
                    }
                }
                val rowGlowModifier = if (isSelected) {
                    Modifier.shadow(
                        elevation = 10.dp,
                        shape = rowShape,
                        ambientColor = previewGlow,
                        spotColor = previewGlow
                    )
                } else {
                    Modifier
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .springPressScale(interactionSource, pressedScale = 0.98f)
                        .then(rowGlowModifier)
                        .clip(rowShape)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = LocalIndication.current
                        ) { onSelectTheme(themeOption) }
                        .testTag("theme_option_${themeOption.name.lowercase(Locale.US)}"),
                    shape = rowShape,
                    color = if (isSelected) activeColors.activePillFill else activeColors.surfaceElevated,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) preview.activePillBorder else activeColors.border
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Glowing color preview indicator
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .shadow(
                                        elevation = if (isSelected) 12.dp else 7.dp,
                                        shape = CircleShape,
                                        ambientColor = previewGlow,
                                        spotColor = previewGlow
                                    )
                                    .clip(CircleShape)
                                    .background(brush = previewGradient),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    modifier = Modifier.size(14.dp),
                                    shape = CircleShape,
                                    color = preview.backgroundTop,
                                    border = BorderStroke(
                                        width = 1.5.dp,
                                        color = if (preview.isMonochrome) Color.White else preview.accentBright
                                    )
                                ) {}
                            }

                            Spacer(Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = themeOption.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = activeColors.textPrimary,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (themeOption == AppTheme.MONOCHROME) {
                                        Text(
                                            text = "DEFAULT",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = activeColors.textSecondary
                                        )
                                    }
                                }
                                Text(
                                    text = themeOption.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = activeColors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(Modifier.width(10.dp))

                        MonoStatusBadge(
                            text = if (isSelected) "Active" else "Apply",
                            active = isSelected,
                            showDot = isSelected
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SensitivityAndTuningSection(
    settings: OverlaySettings,
    onUpdateSensitivity: (base: Float, xMult: Float, yMult: Float) -> Unit,
    onUpdateVirtualCursor: (enabled: Boolean, speed: Float, sizeDp: Float) -> Unit,
    onUpdateCameraLookMode: (CameraLookMode) -> Unit,
    onPreviewMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateSwipeThreshold: (Float) -> Unit,
    onUpdateGridSnap: (enabled: Boolean, sizeDp: Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        CameraLookModeSettingsCard(
            selectedMode = settings.cameraLookMode,
            onSelectMode = onUpdateCameraLookMode
        )

        MouseCpsLimiterSettingsCard(
            settings = settings,
            onPreviewMouseCpsLimits = onPreviewMouseCpsLimits,
            onUpdateMouseCpsLimits = onUpdateMouseCpsLimits
        )

        MonoSectionCard(
            title = "Sensitivity & Cursor Tuning",
            subtitle = "Camera response, virtual pointer & layout grid",
            icon = Icons.Filled.Tune
        ) {
        MonoLabeledSlider(
            label = "Camera / Cursor Sensitivity",
            valueFormatter = { String.format(Locale.US, "%.2fx", it) },
            value = settings.cameraSensitivity,
            range = 0.1f..5.0f,
            tag = "slider_camera_sensitivity",
            onValueChangeFinished = {
                onUpdateSensitivity(it, settings.sensitivityXMultiplier, settings.sensitivityYMultiplier)
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MonoLabeledSlider(
                label = "X Axis",
                valueFormatter = { String.format(Locale.US, "%.2fx", it) },
                value = settings.sensitivityXMultiplier,
                range = 0.2f..3.0f,
                tag = "slider_x_multiplier",
                modifier = Modifier.weight(1f),
                onValueChangeFinished = {
                    onUpdateSensitivity(settings.cameraSensitivity, it, settings.sensitivityYMultiplier)
                }
            )
            MonoLabeledSlider(
                label = "Y Axis",
                valueFormatter = { String.format(Locale.US, "%.2fx", it) },
                value = settings.sensitivityYMultiplier,
                range = 0.2f..3.0f,
                tag = "slider_y_multiplier",
                modifier = Modifier.weight(1f),
                onValueChangeFinished = {
                    onUpdateSensitivity(settings.cameraSensitivity, settings.sensitivityXMultiplier, it)
                }
            )
        }

        HorizontalDivider(color = MonoDivider)

        MonoSwitchRow(
            icon = Icons.Filled.Mouse,
            title = "Virtual Mouse Cursor Mode",
            subtitle = "Full-screen touch-to-mouse deltas; uses native pointer in-game",
            checked = settings.virtualCursorEnabled,
            tag = "switch_virtual_cursor",
            onCheckedChange = {
                onUpdateVirtualCursor(it, settings.virtualCursorSpeed, settings.virtualCursorSizeDp)
            }
        )

        MonoLabeledSlider(
            label = "Virtual Cursor Speed",
            valueFormatter = { String.format(Locale.US, "%.2fx", it) },
            value = settings.virtualCursorSpeed,
            range = 0.1f..5.0f,
            tag = "slider_cursor_speed",
            onValueChangeFinished = {
                onUpdateVirtualCursor(settings.virtualCursorEnabled, it, settings.virtualCursorSizeDp)
            }
        )

        MonoLabeledSlider(
            label = "Sandbox Preview Pointer Size",
            valueFormatter = { "${it.toInt()} dp" },
            value = settings.virtualCursorSizeDp,
            range = 14f..44f,
            tag = "slider_cursor_size",
            onValueChangeFinished = {
                onUpdateVirtualCursor(settings.virtualCursorEnabled, settings.virtualCursorSpeed, it)
            }
        )

        HorizontalDivider(color = MonoDivider)

        MonoLabeledSlider(
            label = "Swipe-to-Activate Threshold",
            valueFormatter = { "${it.toInt()} dp" },
            value = settings.swipeThresholdDp,
            range = 4f..32f,
            tag = "slider_swipe_threshold",
            onValueChangeFinished = onUpdateSwipeThreshold
        )

        MonoSwitchRow(
            icon = Icons.Filled.GridOn,
            title = "Edit Mode Grid Snapping",
            subtitle = "Snap dragged overlay buttons to clean grid increments",
            checked = settings.gridSnapEnabled,
            tag = "switch_grid_snap",
            onCheckedChange = { onUpdateGridSnap(it, settings.gridSnapSizeDp) }
        )

        if (settings.gridSnapEnabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4, 8, 12, 16).forEach { step ->
                    val selected = settings.gridSnapSizeDp == step
                    MonoPillTab(
                        label = "${step}dp",
                        selected = selected,
                        onClick = { onUpdateGridSnap(true, step) }
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun CameraLookModeSettingsCard(
    selectedMode: CameraLookMode,
    onSelectMode: (CameraLookMode) -> Unit
) {
    val c = NexusTheme.colors
    MonoSectionCard(
        title = "Camera Look Mode",
        subtitle = selectedMode.description,
        icon = Icons.Filled.Mouse
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CameraLookMode.entries.forEach { mode ->
                val isSelected = selectedMode == mode
                val shape = SectionShape14
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .clip(shape)
                        .clickable { onSelectMode(mode) }
                        .testTag("camera_look_mode_${mode.name.lowercase(Locale.US)}"),
                    shape = shape,
                    color = if (isSelected) c.activePillFill else c.surfaceElevated,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) c.activePillBorder else c.borderSubtle
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = mode.shortLabel,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) c.textPrimary else c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Default · Classic",
                            fontSize = 11.sp,
                            color = if (isSelected && !c.isMonochrome) c.secondaryAccent else c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MouseCpsLimiterSettingsCard(
    settings: OverlaySettings,
    onPreviewMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit
) {
    var lmbUnlimited by remember { mutableStateOf(settings.lmbCpsUnlimited) }
    var lmbCps by remember { mutableIntStateOf(settings.lmbMaxCps) }
    var rmbUnlimited by remember { mutableStateOf(settings.rmbCpsUnlimited) }
    var rmbCps by remember { mutableIntStateOf(settings.rmbMaxCps) }

    LaunchedEffect(settings.lmbCpsUnlimited, settings.lmbMaxCps, settings.rmbCpsUnlimited, settings.rmbMaxCps) {
        lmbUnlimited = settings.lmbCpsUnlimited
        lmbCps = settings.lmbMaxCps
        rmbUnlimited = settings.rmbCpsUnlimited
        rmbCps = settings.rmbMaxCps
    }

    MonoSectionCard(
        title = "Mouse CPS Limiter",
        subtitle = "Non-blocking Shizuku click-rate cap (1000ms / CPS)",
        icon = Icons.Filled.Speed
    ) {
        SettingsCpsChannelBlock(
            title = "Left-Click (LMB) CPS Cap",
            unlimited = lmbUnlimited,
            maxCps = lmbCps,
            switchTag = "switch_lmb_cps_unlimited",
            sliderTag = "slider_lmb_cps",
            onToggleUnlimited = { nextUnlimited ->
                lmbUnlimited = nextUnlimited
                onUpdateMouseCpsLimits(nextUnlimited, lmbCps, rmbUnlimited, rmbCps)
            },
            onLiveCpsChange = { nextCps ->
                lmbUnlimited = false
                lmbCps = nextCps
                onPreviewMouseCpsLimits(false, nextCps, rmbUnlimited, rmbCps)
            },
            onCommitCps = { committedCps ->
                lmbUnlimited = false
                lmbCps = committedCps
                onUpdateMouseCpsLimits(false, committedCps, rmbUnlimited, rmbCps)
            }
        )

        HorizontalDivider(color = MonoDivider)

        SettingsCpsChannelBlock(
            title = "Right-Click (RMB) CPS Cap",
            unlimited = rmbUnlimited,
            maxCps = rmbCps,
            switchTag = "switch_rmb_cps_unlimited",
            sliderTag = "slider_rmb_cps",
            onToggleUnlimited = { nextUnlimited ->
                rmbUnlimited = nextUnlimited
                onUpdateMouseCpsLimits(lmbUnlimited, lmbCps, nextUnlimited, rmbCps)
            },
            onLiveCpsChange = { nextCps ->
                rmbUnlimited = false
                rmbCps = nextCps
                onPreviewMouseCpsLimits(lmbUnlimited, lmbCps, false, nextCps)
            },
            onCommitCps = { committedCps ->
                rmbUnlimited = false
                rmbCps = committedCps
                onUpdateMouseCpsLimits(lmbUnlimited, lmbCps, false, committedCps)
            }
        )
    }
}

@Composable
private fun SettingsCpsChannelBlock(
    title: String,
    unlimited: Boolean,
    maxCps: Int,
    switchTag: String,
    sliderTag: String,
    onToggleUnlimited: (Boolean) -> Unit,
    onLiveCpsChange: (Int) -> Unit,
    onCommitCps: (Int) -> Unit
) {
    val clampedExternal = maxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
    var isDragging by remember { mutableStateOf(false) }
    var liveCps by remember { mutableIntStateOf(clampedExternal) }

    LaunchedEffect(clampedExternal, isDragging) {
        if (!isDragging) {
            liveCps = clampedExternal
        }
    }

    val effectiveUnlimited = unlimited && !isDragging
    val intervalMs = (1000.0 / liveCps.toDouble()).roundToInt().coerceAtLeast(1)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MonoWhite,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (effectiveUnlimited) {
                        "Unlimited · No click-rate cap"
                    } else {
                        "$liveCps CPS · ${intervalMs}ms min interval"
                    },
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = if (effectiveUnlimited) TextSecondary else MonoOffWhite
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Unlimited",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (effectiveUnlimited) MonoWhite else TextSecondary
                )
                Switch(
                    checked = effectiveUnlimited,
                    onCheckedChange = { next ->
                        isDragging = false
                        onToggleUnlimited(next)
                    },
                    modifier = Modifier.testTag(switchTag),
                    colors = monoSwitchColors()
                )
            }
        }

        MonoSmoothSlider(
            value = liveCps.toFloat(),
            valueRange = OverlaySettings.MIN_MOUSE_CPS.toFloat()..OverlaySettings.MAX_MOUSE_CPS.toFloat(),
            onLiveChange = { raw ->
                val snapped = raw.roundToInt()
                    .coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                isDragging = true
                liveCps = snapped
                onLiveCpsChange(snapped)
            },
            onValueChangeFinished = { raw ->
                val committed = raw.roundToInt()
                    .coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                isDragging = false
                liveCps = committed
                onCommitCps(committed)
            },
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (effectiveUnlimited) 0.55f else 1f)
                .testTag(sliderTag),
            colors = monoSliderColors()
        )
    }
}

@Composable
internal fun NewProfileDialog(
    onCreate: (name: String, cloneActive: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var cloneActive by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SectionDialogShape20,
        containerColor = MonoSurface,
        titleContentColor = MonoWhite,
        textContentColor = TextSecondary,
        title = {
            Text(
                text = "Create Control Profile",
                style = MaterialTheme.typography.titleLarge,
                color = MonoWhite
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Profile Name") },
                    placeholder = { Text("e.g. Crystal PvP, Skywars") },
                    singleLine = true,
                    shape = SectionShape14,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dashboard_new_profile_input"),
                    colors = monoTextFieldColors()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Clone active profile controls",
                        color = MonoOffWhite,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(
                        checked = cloneActive,
                        onCheckedChange = { cloneActive = it },
                        colors = monoSwitchColors()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.trim().isNotEmpty()) onCreate(name.trim(), cloneActive) },
                enabled = name.trim().isNotEmpty(),
                shape = SectionButtonShape12,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MonoWhite,
                    contentColor = MonoBackgroundTop,
                    disabledContainerColor = MonoSurfaceElevated,
                    disabledContentColor = TextSecondary
                )
            ) {
                Text("CREATE", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("CANCEL", color = TextSecondary)
            }
        }
    )
}
