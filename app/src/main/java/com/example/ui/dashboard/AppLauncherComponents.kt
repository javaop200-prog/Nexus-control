package com.example.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MintCyan
import com.example.ui.theme.MintCyanContainer
import com.example.ui.theme.MonoActivePillFill
import com.example.ui.theme.MonoBorder
import com.example.ui.theme.MonoBorderSubtle
import com.example.ui.theme.MonoOffWhite
import com.example.ui.theme.MonoPillTab
import com.example.ui.theme.MonoSurface
import com.example.ui.theme.MonoSurfaceElevated
import com.example.ui.theme.MonoWhite
import com.example.ui.theme.ObsidianBase
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.OnMintCyan
import com.example.ui.theme.TacticalAzure
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.monoTextFieldColors
import com.example.ui.theme.springPressScale

private val LauncherCardShape18 = RoundedCornerShape(18.dp)
private val LauncherCardShape14 = RoundedCornerShape(14.dp)
private val LauncherButtonShape12 = RoundedCornerShape(12.dp)
private val LauncherIconShape10 = RoundedCornerShape(10.dp)
private val LauncherDialogShape22 = RoundedCornerShape(22.dp)

@Composable
fun AppLauncherSection(
    savedPackages: List<String>,
    installedApps: List<InstalledAppItem>,
    isLoadingApps: Boolean,
    onOpenAppPicker: () -> Unit,
    onLaunchApp: (packageName: String, label: String) -> Unit,
    onRemoveSavedApp: (packageName: String) -> Unit
) {
    val installedByPkg = remember(installedApps) {
        installedApps.associateBy { it.packageName }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = LauncherCardShape18,
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder)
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
                        shape = LauncherIconShape10,
                        color = MintCyanContainer.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.5f))
                    ) {
                        Box(
                            modifier = Modifier.size(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                tint = MintCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "App Launcher",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (savedPackages.isEmpty()) {
                                "Launch any installed app with overlay active"
                            } else {
                                "${savedPackages.size} saved • Tap Launch to start HUD"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                val addBtnInteraction = remember { MutableInteractionSource() }
                OutlinedButton(
                    onClick = onOpenAppPicker,
                    interactionSource = addBtnInteraction,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .springPressScale(addBtnInteraction, pressedScale = 0.95f)
                        .testTag("launch_add_app_button"),
                    shape = LauncherButtonShape12,
                    border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.75f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MintCyanContainer.copy(alpha = 0.45f),
                        contentColor = MintCyan
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add App", fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }

            if (savedPackages.isEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenAppPicker() }
                        .testTag("launch_empty_picker_card"),
                    shape = LauncherCardShape14,
                    color = ObsidianSurfaceElevated.copy(alpha = 0.75f),
                    border = BorderStroke(1.dp, ObsidianBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Build your quick-launch list",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Search installed apps, save favorites here, and open them directly with the floating overlay active.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Browse installed apps",
                            tint = MintCyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    savedPackages.forEach { pkg ->
                        val resolved = installedByPkg[pkg]
                        val displayName = resolved?.label ?: pkg.substringAfterLast('.')
                        SavedLaunchAppRow(
                            packageName = pkg,
                            label = displayName,
                            iconBitmap = resolved?.iconBitmap,
                            isInstalled = resolved != null || isLoadingApps,
                            onLaunch = { onLaunchApp(pkg, displayName) },
                            onRemove = { onRemoveSavedApp(pkg) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedLaunchAppRow(
    packageName: String,
    label: String,
    iconBitmap: ImageBitmap?,
    isInstalled: Boolean,
    onLaunch: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("saved_launch_app_card_$packageName"),
        shape = LauncherCardShape14,
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconBadge(
                iconBitmap = iconBitmap,
                label = label,
                size = 40.dp
            )

            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isInstalled) packageName else "$packageName (not installed)",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            val launchInteraction = remember { MutableInteractionSource() }
            Button(
                onClick = onLaunch,
                interactionSource = launchInteraction,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .springPressScale(launchInteraction, pressedScale = 0.95f)
                    .testTag("launch_saved_app_$packageName"),
                shape = LauncherIconShape10,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MintCyan,
                    contentColor = OnMintCyan
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Launch", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("remove_saved_app_$packageName")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Remove $label from launch list",
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun SearchableAppPickerDialog(
    installedApps: List<InstalledAppItem>,
    savedPackages: List<String>,
    isLoading: Boolean,
    onToggleSaveApp: (packageName: String) -> Unit,
    onLaunchDirect: (packageName: String, label: String) -> Unit,
    onRefreshApps: () -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val userAppsCount = remember(installedApps) { installedApps.count { it.isUserApp } }
    var showUserAppsOnly by remember { mutableStateOf(true) }

    LaunchedEffect(installedApps.size, userAppsCount) {
        if (installedApps.isNotEmpty() && userAppsCount == 0) {
            showUserAppsOnly = false
        }
    }

    val savedSet = remember(savedPackages) { savedPackages.toSet() }

    val filteredApps by remember(installedApps, searchQuery, showUserAppsOnly) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase()
            installedApps.filter { app ->
                val matchesCategory = !showUserAppsOnly || app.isUserApp
                val matchesQuery = q.isEmpty() ||
                    app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                matchesCategory && matchesQuery
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .fillMaxHeight(0.84f),
            shape = LauncherDialogShape22,
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Select Apps to Launch",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Save apps to your launch list or open with HUD",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onRefreshApps,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("app_picker_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Refresh installed apps",
                                tint = TacticalAzure,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("app_picker_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close app picker",
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Search Bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search installed apps or packages...", color = TextSecondary) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MintCyan
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear search",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = LauncherCardShape14,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("app_picker_search_input"),
                    colors = monoTextFieldColors()
                )

                // Category filter chips (monochrome glowing pill tabs)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MonoPillTab(
                        label = "User Apps ($userAppsCount)",
                        selected = showUserAppsOnly,
                        onClick = { showUserAppsOnly = true },
                        tag = "app_picker_filter_user"
                    )
                    MonoPillTab(
                        label = "All Apps (${installedApps.size})",
                        selected = !showUserAppsOnly,
                        onClick = { showUserAppsOnly = false },
                        tag = "app_picker_filter_all"
                    )
                }

                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))

                // Installed apps list
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    when {
                        isLoading && installedApps.isEmpty() -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = MintCyan, strokeWidth = 3.dp)
                                Text(
                                    text = "Scanning installed apps...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                        }

                        filteredApps.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) {
                                        "No apps matching \"$searchQuery\""
                                    } else {
                                        "No apps in this filter"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                if (showUserAppsOnly && installedApps.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { showUserAppsOnly = false },
                                        border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.7f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MintCyan)
                                    ) {
                                        Text("Show All Apps (${installedApps.size})")
                                    }
                                }
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("app_picker_list"),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 4.dp)
                            ) {
                                items(
                                    items = filteredApps,
                                    key = { it.packageName }
                                ) { app ->
                                    val isSaved = app.packageName in savedSet
                                    AppPickerRow(
                                        app = app,
                                        isSaved = isSaved,
                                        onToggleSave = { onToggleSaveApp(app.packageName) },
                                        onLaunchNow = {
                                            if (!isSaved) {
                                                onToggleSaveApp(app.packageName)
                                            }
                                            onDismiss()
                                            onLaunchDirect(app.packageName, app.label)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))

                // Footer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${savedPackages.size} saved to launch list",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = MintCyan
                    )
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("app_picker_done_button"),
                        shape = LauncherButtonShape12,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MintCyan,
                            contentColor = OnMintCyan
                        )
                    ) {
                        Text("DONE", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPickerRow(
    app: InstalledAppItem,
    isSaved: Boolean,
    onToggleSave: () -> Unit,
    onLaunchNow: () -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .springPressScale(rowInteraction, pressedScale = 0.98f)
            .clickable(
                interactionSource = rowInteraction,
                indication = LocalIndication.current
            ) { onToggleSave() }
            .testTag("picker_app_row_${app.packageName}"),
        shape = LauncherCardShape14,
        color = if (isSaved) MintCyanContainer.copy(alpha = 0.35f) else ObsidianSurfaceElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (isSaved) MintCyan.copy(alpha = 0.7f) else ObsidianBorder
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconBadge(
                iconBitmap = app.iconBitmap,
                label = app.label,
                size = 38.dp
            )

            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(6.dp))

            IconButton(
                onClick = onLaunchNow,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("picker_launch_now_${app.packageName}")
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = "Launch ${app.label} with overlay",
                    tint = TacticalAzure,
                    modifier = Modifier.size(20.dp)
                )
            }

            Surface(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 40.dp)
                    .clickable { onToggleSave() }
                    .testTag("picker_toggle_save_${app.packageName}"),
                shape = LauncherIconShape10,
                color = if (isSaved) MintCyan else ObsidianBase,
                border = BorderStroke(1.dp, if (isSaved) MintCyan else ObsidianBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isSaved) Icons.Filled.Check else Icons.Filled.Add,
                        contentDescription = if (isSaved) "Saved" else "Save",
                        tint = if (isSaved) OnMintCyan else MintCyan,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isSaved) "Saved" else "Save",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSaved) OnMintCyan else TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun AppIconBadge(
    iconBitmap: ImageBitmap?,
    label: String,
    size: Dp
) {
    if (iconBitmap != null) {
        Image(
            bitmap = iconBitmap,
            contentDescription = "$label icon",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(LauncherIconShape10)
                .background(ObsidianBase)
        )
    } else {
        Surface(
            modifier = Modifier.size(size),
            shape = LauncherIconShape10,
            color = ObsidianBase,
            border = BorderStroke(1.dp, ObsidianBorder)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Apps,
                    contentDescription = "$label icon",
                    tint = MintCyan,
                    modifier = Modifier.size(size * 0.55f)
                )
            }
        }
    }
}
