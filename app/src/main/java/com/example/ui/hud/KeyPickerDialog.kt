package com.example.ui.hud

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.KeyCategory
import com.example.model.KeyMappingCatalog
import com.example.model.KeyMappingEntry
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MintCyan
import com.example.ui.theme.MintCyanContainer
import com.example.ui.theme.MonoPillTab
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OnMintCyan
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private enum class PickerTab(val label: String, val category: KeyCategory?) {
    ALL("All", null),
    ALPHANUMERIC("A–Z / 0–9", KeyCategory.ALPHANUMERIC),
    FUNCTION("F1–F12", KeyCategory.FUNCTION),
    MODIFIERS("Modifiers", KeyCategory.MODIFIERS_SYSTEM),
    NAVIGATION("Navigation", KeyCategory.NAVIGATION),
    SYMBOLS("Symbols", KeyCategory.SYMBOLS),
    NUMPAD("Numpad", KeyCategory.NUMPAD),
    MOUSE("Mouse", KeyCategory.MOUSE),
    CUSTOM("Custom Keycode", null)
}

@Composable
fun KeyPickerOverlayModal(
    selectedKeyCode: Int,
    onSelectKey: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var pendingKeyCode by remember(selectedKeyCode) { mutableIntStateOf(selectedKeyCode) }
    var searchQuery by remember { mutableStateOf("") }
    var activeTab by remember { mutableStateOf(PickerTab.ALL) }
    var customCodeText by remember(selectedKeyCode) {
        mutableStateOf(if (selectedKeyCode > 0) selectedKeyCode.toString() else "")
    }

    val filteredKeys = remember(searchQuery, activeTab) {
        if (activeTab == PickerTab.CUSTOM) {
            emptyList()
        } else {
            KeyMappingCatalog.allKeys.filter { entry ->
                val matchesTab = activeTab.category == null || entry.category == activeTab.category
                val q = searchQuery.trim()
                val matchesQuery = q.isEmpty() ||
                    entry.label.contains(q, ignoreCase = true) ||
                    entry.shortLabel.contains(q, ignoreCase = true) ||
                    entry.detail.contains(q, ignoreCase = true) ||
                    entry.code.toString() == q
                matchesTab && matchesQuery
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .widthIn(max = 620.dp)
                .heightIn(max = 520.dp)
                .fillMaxWidth()
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(16.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.45f)),
            tonalElevation = 8.dp
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Keyboard,
                            contentDescription = "Keyboard key picker",
                            tint = MintCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Full Keyboard & Mouse Key Picker",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Text(
                                text = "Selected: ${KeyMappingCatalog.resolveLabel(pendingKeyCode)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MintCyan
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("key_picker_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close key picker",
                            tint = TextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Search Bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        if (activeTab == PickerTab.CUSTOM && it.isNotEmpty()) {
                            activeTab = PickerTab.ALL
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("key_picker_search_input"),
                    placeholder = { Text("Search A-Z, F1-F12, Shift, LMB, Scroll, Numpad...", fontSize = 13.sp) },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = "Search keys", tint = TextSecondary)
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MintCyan,
                        unfocusedBorderColor = ObsidianBorder,
                        focusedContainerColor = ObsidianVoid,
                        unfocusedContainerColor = ObsidianVoid,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )

                Spacer(Modifier.height(8.dp))

                // Category Chips (monochrome pill tabs)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PickerTab.entries.forEach { tab ->
                        MonoPillTab(
                            label = tab.label,
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            tag = "key_tab_${tab.name.lowercase()}"
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))
                Spacer(Modifier.height(8.dp))

                if (activeTab == PickerTab.CUSTOM) {
                    CustomKeycodePane(
                        customCodeText = customCodeText,
                        onTextChange = {
                            customCodeText = it.filter { ch -> ch.isDigit() }
                            customCodeText.toIntOrNull()?.takeIf { code -> code > 0 }?.let { code ->
                                pendingKeyCode = code
                            }
                        },
                        onApply = { code -> onSelectKey(code) }
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 104.dp),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .heightIn(min = 120.dp, max = 280.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredKeys, key = { it.code }) { entry ->
                            KeyGridItem(
                                entry = entry,
                                isSelected = entry.code == pendingKeyCode,
                                onClick = {
                                    if (pendingKeyCode == entry.code) {
                                        onSelectKey(entry.code)
                                    } else {
                                        pendingKeyCode = entry.code
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("key_picker_cancel_button")
                    ) {
                        Text("CANCEL", color = TextSecondary)
                    }
                    Button(
                        onClick = { onSelectKey(pendingKeyCode) },
                        modifier = Modifier.testTag("key_picker_save_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MintCyan,
                            contentColor = OnMintCyan
                        )
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("SAVE KEY", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyGridItem(
    entry: KeyMappingEntry,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .testTag("key_item_${entry.code}"),
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) MintCyanContainer else ObsidianSurfaceElevated,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MintCyan else ObsidianBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = entry.shortLabel,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = if (isSelected) MintCyan else TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.label,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CustomKeycodePane(
    customCodeText: String,
    onTextChange: (String) -> Unit,
    onApply: (Int) -> Unit
) {
    val parsedCode = customCodeText.toIntOrNull()
    val previewName = remember(parsedCode) {
        if (parsedCode != null && parsedCode > 0) {
            runCatching { KeyEvent.keyCodeToString(parsedCode) }.getOrDefault("KEYCODE_$parsedCode")
        } else {
            null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Enter any raw Android KeyEvent.KEYCODE_* integer (e.g., 62 = SPACE, 59 = SHIFT_LEFT, 131 = F1).",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        OutlinedTextField(
            value = customCodeText,
            onValueChange = onTextChange,
            label = { Text("Raw Android Keycode Integer") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("custom_keycode_input"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MintCyan,
                unfocusedBorderColor = ObsidianBorder,
                focusedContainerColor = ObsidianVoid,
                unfocusedContainerColor = ObsidianVoid,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            )
        )
        if (previewName != null) {
            Text(
                text = "Resolved Android Key: $previewName ($parsedCode)",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = MintCyan
            )
        }
        Button(
            onClick = { parsedCode?.let(onApply) },
            enabled = parsedCode != null && parsedCode > 0,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("apply_custom_keycode_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = MintCyan,
                contentColor = OnMintCyan
            )
        ) {
            Text("ASSIGN CUSTOM KEYCODE")
        }
    }
}
