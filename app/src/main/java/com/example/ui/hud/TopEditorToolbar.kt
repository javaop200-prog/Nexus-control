package com.example.ui.hud

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ControlProfile
import com.example.ui.theme.EditToolbarBg
import com.example.ui.theme.MintCyan
import com.example.ui.theme.MintCyanContainer
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusCrimson
import com.example.ui.theme.TacticalAzure
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Compact top floating editor toolbar:
 * App Title + Profile Switcher Dropdown (e.g. `default ▾`)
 * Action buttons:
 * Profiles | Hide toolbar | Add | Bulk Edit | Save | Import | Export | Close
 * Plus a contextual Bulk Multi-Select bar for toggling Swipeable ON/OFF across multiple buttons at once.
 */
@Composable
fun TopEditorToolbar(
    profiles: List<ControlProfile>,
    activeProfile: ControlProfile?,
    hasUnsavedChanges: Boolean,
    onSelectProfile: (String) -> Unit,
    onOpenProfiles: () -> Unit,
    onHideToolbar: () -> Unit,
    onOpenAdd: () -> Unit,
    onSave: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onClose: () -> Unit,
    isMultiSelectMode: Boolean = false,
    selectedCount: Int = 0,
    onToggleMultiSelectMode: () -> Unit = {},
    onSelectAllButtons: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onBulkSetSwipeable: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var profileMenuExpanded by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(10.dp),
            color = EditToolbarBg,
            border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.45f)),
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // App Title
                Text(
                    text = "Nexus Control",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )

                // Profile Switcher Dropdown
                Surface(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable { profileMenuExpanded = !profileMenuExpanded }
                        .testTag("toolbar_profile_dropdown"),
                    shape = RoundedCornerShape(7.dp),
                    color = ObsidianSurfaceElevated,
                    border = BorderStroke(1.dp, ObsidianBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeProfile?.name ?: "default",
                            style = MaterialTheme.typography.labelLarge,
                            fontSize = 12.sp,
                            color = TextPrimary
                        )
                        if (hasUnsavedChanges) {
                            Text(" *", color = MintCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Icon(
                            imageVector = Icons.Filled.ArrowDropDown,
                            contentDescription = "Switch profile",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(Modifier.width(2.dp))

                ToolbarActionChip(
                    label = "Profiles",
                    tag = "toolbar_profiles_button",
                    onClick = {
                        profileMenuExpanded = false
                        onOpenProfiles()
                    }
                )
                ToolbarActionChip(
                    label = "Hide toolbar",
                    tag = "toolbar_hide_button",
                    onClick = {
                        profileMenuExpanded = false
                        onHideToolbar()
                    }
                )
                ToolbarActionChip(
                    label = "Add",
                    tag = "toolbar_add_button",
                    accentColor = MintCyan,
                    onClick = {
                        profileMenuExpanded = false
                        onOpenAdd()
                    }
                )
                ToolbarActionChip(
                    label = if (isMultiSelectMode) "Bulk ($selectedCount)" else "Bulk Edit",
                    tag = "toolbar_bulk_select_button",
                    accentColor = if (isMultiSelectMode) TacticalAzure else null,
                    onClick = {
                        profileMenuExpanded = false
                        onToggleMultiSelectMode()
                    }
                )
                ToolbarActionChip(
                    label = "Save",
                    tag = "toolbar_save_button",
                    accentColor = if (hasUnsavedChanges) MintCyan else null,
                    onClick = {
                        profileMenuExpanded = false
                        onSave()
                    }
                )
                ToolbarActionChip(
                    label = "Import",
                    tag = "toolbar_import_button",
                    onClick = {
                        profileMenuExpanded = false
                        onImport()
                    }
                )
                ToolbarActionChip(
                    label = "Export",
                    tag = "toolbar_export_button",
                    onClick = {
                        profileMenuExpanded = false
                        onExport()
                    }
                )
                ToolbarActionChip(
                    label = "Close",
                    tag = "toolbar_close_button",
                    accentColor = StatusCrimson,
                    onClick = {
                        profileMenuExpanded = false
                        onClose()
                    }
                )
            }
        }

        // Contextual Bulk Multi-Select Bar (toggle Swipeable ON/OFF across multiple buttons at once)
        if (isMultiSelectMode) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                shape = RoundedCornerShape(10.dp),
                color = EditToolbarBg,
                border = BorderStroke(1.dp, TacticalAzure.copy(alpha = 0.65f)),
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (selectedCount > 0) {
                            "$selectedCount selected"
                        } else {
                            "Tap buttons to select"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = TacticalAzure
                    )
                    ToolbarActionChip(
                        label = "Select All",
                        tag = "toolbar_select_all_button",
                        onClick = onSelectAllButtons
                    )
                    ToolbarActionChip(
                        label = "Clear",
                        tag = "toolbar_clear_selection_button",
                        enabled = selectedCount > 0,
                        onClick = onClearSelection
                    )
                    ToolbarActionChip(
                        label = "Swipeable ON",
                        tag = "toolbar_bulk_swipeable_on",
                        accentColor = MintCyan,
                        enabled = selectedCount > 0,
                        onClick = { onBulkSetSwipeable(true) }
                    )
                    ToolbarActionChip(
                        label = "Swipeable OFF",
                        tag = "toolbar_bulk_swipeable_off",
                        accentColor = StatusAmber,
                        enabled = selectedCount > 0,
                        onClick = { onBulkSetSwipeable(false) }
                    )
                    ToolbarActionChip(
                        label = "Done",
                        tag = "toolbar_bulk_done_button",
                        accentColor = TacticalAzure,
                        onClick = onToggleMultiSelectMode
                    )
                }
            }
        }

        // Inline dropdown list (safe inside WindowManager overlay without Popup token crash)
        if (profileMenuExpanded) {
            Surface(
                modifier = Modifier
                    .padding(start = 104.dp)
                    .widthIn(min = 160.dp, max = 240.dp),
                shape = RoundedCornerShape(10.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.5f)),
                shadowElevation = 8.dp
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    profiles.forEachIndexed { index, profile ->
                        val selected = profile.id == activeProfile?.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .background(if (selected) MintCyanContainer else Color.Transparent)
                                .clickable {
                                    profileMenuExpanded = false
                                    onSelectProfile(profile.id)
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                .testTag("dropdown_profile_${profile.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = profile.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MintCyan else TextPrimary
                            )
                            Text(
                                text = "${profile.controls.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                        if (index < profiles.lastIndex) {
                            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarActionChip(
    label: String,
    tag: String,
    accentColor: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val effectiveAccent = if (enabled) accentColor else null
    val contentAlpha = if (enabled) 1f else 0.4f
    Surface(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .height(34.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag),
        shape = RoundedCornerShape(7.dp),
        color = effectiveAccent?.copy(alpha = 0.16f) ?: ObsidianSurfaceElevated.copy(alpha = contentAlpha),
        border = BorderStroke(1.dp, effectiveAccent?.copy(alpha = 0.7f) ?: ObsidianBorder.copy(alpha = contentAlpha))
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 12.sp,
                color = (effectiveAccent ?: TextPrimary).copy(alpha = contentAlpha)
            )
        }
    }
}
