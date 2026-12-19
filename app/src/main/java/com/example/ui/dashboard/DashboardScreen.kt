package com.example.ui.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.input.ShizukuStatus
import com.example.model.AppTheme
import com.example.model.CameraLookMode
import com.example.model.ControlProfile
import com.example.model.InputBackendPreference
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MonoActionButton
import com.example.ui.theme.MonoBackgroundBrush
import com.example.ui.theme.MonoBorder
import com.example.ui.theme.MonoBorderSubtle
import com.example.ui.theme.MonoCircleIconButton
import com.example.ui.theme.MonoDivider
import com.example.ui.theme.MonoNavSurface
import com.example.ui.theme.MonoOffWhite
import com.example.ui.theme.MonoPillTab
import com.example.ui.theme.MonoStatusBadge
import com.example.ui.theme.MonoSurface
import com.example.ui.theme.MonoSurfaceElevated
import com.example.ui.theme.MonoWhite
import com.example.ui.theme.NexusTheme
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.monoSliderColors
import com.example.ui.theme.monoSwitchColors
import com.example.ui.theme.springPressScale
import java.util.Locale

private enum class DashboardTab(val label: String) {
    OVERVIEW("Overview"),
    PROFILES("Profiles"),
    CONTROLS("Controls"),
    LAUNCH("Launch"),
    SETTINGS("Settings")
}

private enum class BottomNavDestination(
    val label: String,
    val tab: DashboardTab,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector
) {
    HOME("Home", DashboardTab.OVERVIEW, Icons.Filled.Dashboard, Icons.Outlined.Dashboard),
    PROFILES("Profiles", DashboardTab.PROFILES, Icons.Filled.Layers, Icons.Outlined.Layers),
    LAUNCH("Launch", DashboardTab.LAUNCH, Icons.Filled.RocketLaunch, Icons.Outlined.RocketLaunch),
    SETTINGS("Settings", DashboardTab.SETTINGS, Icons.Filled.Settings, Icons.Outlined.Settings)
}

private val DashSnackbarShape14 = RoundedCornerShape(14.dp)
private val DashHeroShape20 = RoundedCornerShape(20.dp)
private val DashLogoShape11 = RoundedCornerShape(11.dp)
private val DashCardShape18 = RoundedCornerShape(18.dp)
private val DashBarShape16 = RoundedCornerShape(16.dp)
private val DashChipShape10 = RoundedCornerShape(10.dp)
private val DashActionShape11 = RoundedCornerShape(11.dp)
private val DashRailItemShape14 = RoundedCornerShape(14.dp)
private val DashNavItemShape12 = RoundedCornerShape(12.dp)

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    snackbarHostState: SnackbarHostState,
    onLaunchLastOverlayTarget: (onNeedAppSelection: () -> Unit) -> Unit,
    onLaunchOverlayAndApp: (packageName: String, label: String) -> Unit,
    onToggleSavedLaunchApp: (String) -> Unit,
    onRemoveSavedLaunchApp: (String) -> Unit,
    onEnsureInstalledAppsLoaded: () -> Unit,
    onRefreshInstalledApps: () -> Unit,
    onStopOverlay: () -> Unit,
    onOpenSandbox: (editMode: Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestShizuku: () -> Unit,
    onReconnectShizuku: () -> Unit,
    onTestShizukuInjection: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onCreateProfile: (name: String, cloneActive: Boolean) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onImportJson: () -> Unit,
    onExportJson: (ControlProfile) -> Unit,
    onUpdateSensitivity: (base: Float, xMult: Float, yMult: Float) -> Unit,
    onUpdateVirtualCursor: (enabled: Boolean, speed: Float, sizeDp: Float) -> Unit,
    onUpdateCameraLookMode: (CameraLookMode) -> Unit,
    onPreviewMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateSwipeThreshold: (Float) -> Unit,
    onUpdateGridSnap: (enabled: Boolean, sizeDp: Int) -> Unit,
    onUpdateBackend: (InputBackendPreference) -> Unit,
    onUpdateAppTheme: (AppTheme) -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf(DashboardTab.OVERVIEW) }
    var showNewProfileDialog by remember { mutableStateOf(false) }
    var showAppPickerDialog by remember { mutableStateOf(false) }

    val hasSavedLaunchApps = uiState.settings.savedLaunchPackages.isNotEmpty()
    LaunchedEffect(selectedTab, hasSavedLaunchApps) {
        if (selectedTab == DashboardTab.LAUNCH || hasSavedLaunchApps) {
            onEnsureInstalledAppsLoaded()
        }
    }

    val openAppPicker: () -> Unit = remember(onEnsureInstalledAppsLoaded) {
        {
            onEnsureInstalledAppsLoaded()
            showAppPickerDialog = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MonoBackgroundBrush)
    ) {
        val useNavRail = maxWidth >= 600.dp
        val isExpandedWidth = maxWidth >= 840.dp
        val contentMaxWidth = when {
            isExpandedWidth -> 1040.dp
            useNavRail -> 840.dp
            else -> 720.dp
        }
        val horizontalPad = if (useNavRail) 24.dp else 16.dp

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = MonoSurfaceElevated,
                        contentColor = MonoWhite,
                        actionColor = MonoOffWhite,
                        shape = DashSnackbarShape14
                    )
                }
            },
            bottomBar = {
                if (!useNavRail) {
                    MonochromeBottomNavBar(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it }
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    MonochromeNavigationRail(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it }
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .let { if (useNavRail) it.windowInsetsPadding(WindowInsets.navigationBars) else it }
                            .widthIn(max = contentMaxWidth),
                        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // 1. Clean Top Header
                        item(key = "header") {
                            MonochromeTopHeader(
                                uiState = uiState,
                                onOpenSearch = openAppPicker,
                                onOpenSandbox = { onOpenSandbox(true) },
                                onToggleOverlay = {
                                    if (uiState.overlayRunning) {
                                        onStopOverlay()
                                    } else {
                                        onLaunchLastOverlayTarget(openAppPicker)
                                    }
                                }
                            )
                        }

                        // 2. Monochrome Hero Banner Card (20dp radius)
                        item(key = "hero") {
                            MonochromeHeroBannerCard(
                                uiState = uiState,
                                onLaunchLastTarget = { onLaunchLastOverlayTarget(openAppPicker) },
                                onChooseTargetApp = openAppPicker,
                                onStopOverlay = onStopOverlay,
                                onOpenSandbox = onOpenSandbox
                            )
                        }

                        // 3. Horizontal Pill Tabs / Category Chips
                        item(key = "pill_tabs") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DashboardTab.entries.forEach { tab ->
                                    MonoPillTab(
                                        label = tab.label,
                                        selected = selectedTab == tab,
                                        onClick = { selectedTab = tab },
                                        tag = "dashboard_tab_${tab.name.lowercase(Locale.US)}"
                                    )
                                }
                            }
                        }

                        // 4. Active Tab Content (GPU-accelerated 120Hz spring transition)
                        item(key = "tab_content") {
                            AnimatedContent(
                                targetState = selectedTab,
                                transitionSpec = {
                                    (fadeIn(animationSpec = tween(180)) +
                                        scaleIn(
                                            initialScale = 0.985f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )) togetherWith fadeOut(animationSpec = tween(130))
                                },
                                label = "dashboard_tab_transition"
                            ) { tab ->
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    when (tab) {
                                        DashboardTab.OVERVIEW -> {
                                            val runtimeWarning = uiState.overlayWarning
                                                ?: if (!uiState.permissions.overlayGranted) {
                                                    "Overlay permission is disabled — grant 'Display over other apps' before launching."
                                                } else if (uiState.permissions.accessibilityEnabledInSettings && !uiState.accessibilityConnected) {
                                                    "Accessibility Service disconnected after update — open settings and toggle it off/on."
                                                } else {
                                                    null
                                                }
                                            if (runtimeWarning != null) {
                                                Surface(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            if (!uiState.permissions.overlayGranted) {
                                                                onRequestOverlayPermission()
                                                            } else if (uiState.permissions.accessibilityEnabledInSettings && !uiState.accessibilityConnected) {
                                                                onOpenAccessibilitySettings()
                                                            } else {
                                                                selectedTab = DashboardTab.CONTROLS
                                                            }
                                                        }
                                                        .testTag("runtime_permission_warning_banner"),
                                                    shape = DashBarShape16,
                                                    color = MonoSurfaceElevated,
                                                    border = BorderStroke(1.dp, MonoBorder)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.Warning,
                                                            contentDescription = "Permission or service warning",
                                                            tint = MonoWhite,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                        Text(
                                                            text = runtimeWarning,
                                                            color = MonoOffWhite,
                                                            fontSize = 12.sp,
                                                            lineHeight = 16.sp,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Text(
                                                            text = "FIX",
                                                            fontFamily = JetBrainsMonoFamily,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MonoWhite
                                                        )
                                                    }
                                                }
                                            }
                                            // Responsive Feature Grid: 2x2 on phones/medium, 4-column row on tablets/expanded
                                            AdaptiveFeatureGrid(
                                                columns = if (isExpandedWidth) 4 else 2,
                                                uiState = uiState,
                                                onOpenSandbox = { onOpenSandbox(true) },
                                                onOpenControlsTab = { selectedTab = DashboardTab.CONTROLS },
                                                onOpenLaunchPicker = openAppPicker,
                                                onUpdateSensitivity = onUpdateSensitivity,
                                                onUpdateVirtualCursor = onUpdateVirtualCursor
                                            )

                                            if (isExpandedWidth) {
                                                // Balanced 2-column pane on tablets / wide landscape screens
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                                    verticalAlignment = Alignment.Top
                                                ) {
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                                    ) {
                                                        ActiveProfileActionBarCard(
                                                            profile = uiState.activeProfile,
                                                            onEdit = {
                                                                uiState.activeProfile?.let { onSelectProfile(it.id) }
                                                                onOpenSandbox(true)
                                                            },
                                                            onImport = onImportJson,
                                                            onExport = { uiState.activeProfile?.let(onExportJson) },
                                                            onManageProfiles = { selectedTab = DashboardTab.PROFILES }
                                                        )
                                                    }
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                                    ) {
                                                        QuickSearchLaunchBarCard(
                                                            savedCount = uiState.settings.savedLaunchPackages.size,
                                                            onOpenSearch = openAppPicker,
                                                            onOpenLaunchTab = { selectedTab = DashboardTab.LAUNCH }
                                                        )
                                                        BackendStatusBarCard(
                                                            uiState = uiState,
                                                            onTestKey = onTestShizukuInjection,
                                                            onConfigure = { selectedTab = DashboardTab.CONTROLS }
                                                        )
                                                    }
                                                }
                                            } else {
                                                // Action Bar Card: Active Profile Quick Actions
                                                ActiveProfileActionBarCard(
                                                    profile = uiState.activeProfile,
                                                    onEdit = {
                                                        uiState.activeProfile?.let { onSelectProfile(it.id) }
                                                        onOpenSandbox(true)
                                                    },
                                                    onImport = onImportJson,
                                                    onExport = { uiState.activeProfile?.let(onExportJson) },
                                                    onManageProfiles = { selectedTab = DashboardTab.PROFILES }
                                                )

                                                // Action Bar Card: Quick App Search & Launch
                                                QuickSearchLaunchBarCard(
                                                    savedCount = uiState.settings.savedLaunchPackages.size,
                                                    onOpenSearch = openAppPicker,
                                                    onOpenLaunchTab = { selectedTab = DashboardTab.LAUNCH }
                                                )
                                            }

                                            // Compact Saved Apps preview when user has saved apps
                                            if (uiState.settings.savedLaunchPackages.isNotEmpty()) {
                                                AppLauncherSection(
                                                    savedPackages = uiState.settings.savedLaunchPackages,
                                                    installedApps = uiState.installedApps,
                                                    isLoadingApps = uiState.isLoadingApps,
                                                    onOpenAppPicker = openAppPicker,
                                                    onLaunchApp = onLaunchOverlayAndApp,
                                                    onRemoveSavedApp = onRemoveSavedLaunchApp
                                                )
                                            }

                                            if (!isExpandedWidth) {
                                                // Status Bar Card: Live Backend & Quick Test
                                                BackendStatusBarCard(
                                                    uiState = uiState,
                                                    onTestKey = onTestShizukuInjection,
                                                    onConfigure = { selectedTab = DashboardTab.CONTROLS }
                                                )
                                            }
                                        }

                                        DashboardTab.PROFILES -> {
                                            ProfilesSection(
                                                profiles = uiState.profiles,
                                                activeProfileId = uiState.activeProfile?.id ?: "default",
                                                onSelectProfile = onSelectProfile,
                                                onOpenNewDialog = { showNewProfileDialog = true },
                                                onEditInSandbox = { profile ->
                                                    onSelectProfile(profile.id)
                                                    onOpenSandbox(true)
                                                },
                                                onImportJson = onImportJson,
                                                onExportJson = onExportJson,
                                                onDeleteProfile = onDeleteProfile
                                            )
                                        }

                                        DashboardTab.CONTROLS -> {
                                            // Direct Sandbox & Live Overlay Editor bar
                                            ActionStripBarCard(
                                                icon = Icons.Filled.Gamepad,
                                                title = "HUD Sandbox & Key Logger",
                                                subtitle = "Edit layouts, clone controls, bulk-toggle swipeable keys & test input",
                                                actionText = "Open Editor",
                                                tag = "controls_open_sandbox_bar",
                                                onAction = { onOpenSandbox(true) }
                                            )

                                            PermissionChecklistSection(
                                                uiState = uiState,
                                                onRequestOverlayPermission = onRequestOverlayPermission,
                                                onRequestShizuku = onRequestShizuku,
                                                onReconnectShizuku = onReconnectShizuku,
                                                onTestShizukuInjection = onTestShizukuInjection,
                                                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                                                onRequestNotifications = onRequestNotifications,
                                                onUpdateBackend = onUpdateBackend
                                            )
                                        }

                                        DashboardTab.LAUNCH -> {
                                            AppLauncherSection(
                                                savedPackages = uiState.settings.savedLaunchPackages,
                                                installedApps = uiState.installedApps,
                                                isLoadingApps = uiState.isLoadingApps,
                                                onOpenAppPicker = openAppPicker,
                                                onLaunchApp = onLaunchOverlayAndApp,
                                                onRemoveSavedApp = onRemoveSavedLaunchApp
                                            )

                                            ActionStripBarCard(
                                                icon = Icons.Filled.PlayArrow,
                                                title = uiState.lastLaunchedAppName ?: "No Target App Selected",
                                                subtitle = if (uiState.lastLaunchedPackage != null) {
                                                    "Last launched target • Tap Launch to open with floating HUD"
                                                } else {
                                                    "Select an installed app to pair with the Launch Overlay button"
                                                },
                                                actionText = if (uiState.lastLaunchedPackage != null) "Launch" else "Select",
                                                tag = "launch_tab_last_target_bar",
                                                onAction = { onLaunchLastOverlayTarget(openAppPicker) }
                                            )
                                        }

                                        DashboardTab.SETTINGS -> {
                                            ThemeSelectorSection(
                                                selectedTheme = uiState.settings.appTheme,
                                                onSelectTheme = onUpdateAppTheme
                                            )

                                            SensitivityAndTuningSection(
                                                settings = uiState.settings,
                                                onUpdateSensitivity = onUpdateSensitivity,
                                                onUpdateVirtualCursor = onUpdateVirtualCursor,
                                                onUpdateCameraLookMode = onUpdateCameraLookMode,
                                                onPreviewMouseCpsLimits = onPreviewMouseCpsLimits,
                                                onUpdateMouseCpsLimits = onUpdateMouseCpsLimits,
                                                onUpdateSwipeThreshold = onUpdateSwipeThreshold,
                                                onUpdateGridSnap = onUpdateGridSnap
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "bottom_pad") {
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }

    if (showNewProfileDialog) {
        NewProfileDialog(
            onCreate = { name, clone ->
                onCreateProfile(name, clone)
                showNewProfileDialog = false
            },
            onDismiss = { showNewProfileDialog = false }
        )
    }

    if (showAppPickerDialog) {
        SearchableAppPickerDialog(
            installedApps = uiState.installedApps,
            savedPackages = uiState.settings.savedLaunchPackages,
            isLoading = uiState.isLoadingApps,
            onToggleSaveApp = onToggleSavedLaunchApp,
            onLaunchDirect = onLaunchOverlayAndApp,
            onRefreshApps = onRefreshInstalledApps,
            onDismiss = { showAppPickerDialog = false }
        )
    }
}

@Composable
private fun MonochromeTopHeader(
    uiState: DashboardUiState,
    onOpenSearch: () -> Unit,
    onOpenSandbox: () -> Unit,
    onToggleOverlay: () -> Unit
) {
    val c = NexusTheme.colors
    val activeProfileName = uiState.activeProfile?.name ?: "default"
    val subtitleText = remember(activeProfileName, c.isMonochrome, c.textSecondary, c.secondaryAccent) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = c.textSecondary)) {
                append("Floating HUD • ")
            }
            withStyle(
                SpanStyle(
                    color = if (c.isMonochrome) c.textSecondary else c.secondaryAccent,
                    fontWeight = if (c.isMonochrome) FontWeight.Normal else FontWeight.Medium
                )
            ) {
                append(activeProfileName)
            }
        }
    }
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
                modifier = Modifier
                    .size(40.dp)
                    .let {
                        if (!c.isMonochrome) {
                            it.shadow(
                                elevation = 8.dp,
                                shape = DashLogoShape11,
                                ambientColor = c.accent.copy(alpha = 0.45f),
                                spotColor = c.accent.copy(alpha = 0.45f)
                            )
                        } else {
                            it
                        }
                    },
                shape = DashLogoShape11,
                color = c.headerLogoBg,
                border = BorderStroke(1.dp, c.headerLogoBorder)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.app_icon_pc_logo),
                    contentDescription = "Nexus Control app logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Nexus Control",
                    style = MaterialTheme.typography.headlineMedium,
                    color = c.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            MonoCircleIconButton(
                icon = Icons.Filled.Search,
                contentDescription = "Search installed apps",
                onClick = onOpenSearch,
                tag = "header_search_apps_button"
            )
            MonoCircleIconButton(
                icon = Icons.Filled.Tune,
                contentDescription = "Open HUD editor",
                onClick = onOpenSandbox,
                tag = "header_open_editor_button"
            )
            MonoCircleIconButton(
                icon = if (uiState.overlayRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                contentDescription = if (uiState.overlayRunning) "Stop overlay" else "Launch overlay",
                active = uiState.overlayRunning,
                onClick = onToggleOverlay,
                tag = "header_toggle_overlay_button"
            )
        }
    }
}

@Composable
private fun MonochromeHeroBannerCard(
    uiState: DashboardUiState,
    onLaunchLastTarget: () -> Unit,
    onChooseTargetApp: () -> Unit,
    onStopOverlay: () -> Unit,
    onOpenSandbox: (Boolean) -> Unit
) {
    val c = NexusTheme.colors
    val diag = uiState.shizukuDiagnostics
    val shizukuConnected = diag.status == ShizukuStatus.CONNECTED
    val backendLabel = when {
        shizukuConnected -> "Shizuku Ready"
        uiState.accessibilityConnected -> "Accessibility"
        else -> "Standby Engine"
    }
    val controlCount = uiState.activeProfile?.controls?.size ?: 0
    val heroShape = DashHeroShape20
    val veilBrush = remember(c.heroVeilTop, c.heroVeilMid, c.heroVeilBottom) {
        Brush.verticalGradient(
            colors = listOf(
                c.heroVeilTop,
                c.heroVeilMid,
                c.heroVeilBottom
            )
        )
    }
    val glowColors = remember(c.heroGlowColor) {
        listOf(
            c.heroGlowColor,
            c.heroGlowColor.copy(alpha = 0.22f),
            Color.Transparent
        )
    }
    val heroSummaryText = remember(
        controlCount,
        uiState.settings.cameraSensitivity,
        uiState.settings.virtualCursorEnabled
    ) {
        "$controlCount controls  •  ${String.format(Locale.US, "%.2fx", uiState.settings.cameraSensitivity)} sens  •  ${if (uiState.settings.virtualCursorEnabled) "Cursor ON" else "Camera Lock"}"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .let {
                if (!c.isMonochrome) {
                    it.shadow(
                        elevation = 16.dp,
                        shape = heroShape,
                        ambientColor = c.heroGlowColor,
                        spotColor = c.heroGlowColor
                    )
                } else {
                    it
                }
            },
        shape = heroShape,
        colors = CardDefaults.cardColors(containerColor = c.surface),
        border = BorderStroke(1.dp, c.heroCardBorder)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Subtle silk wave artwork
            Image(
                painter = painterResource(id = R.drawable.img_monochrome_hero_1797242297147),
                contentDescription = "Abstract dark hero artwork",
                contentScale = ContentScale.Crop,
                alpha = if (c.isMonochrome) 0.62f else 0.48f,
                modifier = Modifier.matchParentSize()
            )
            // Soft dark tinted veil for crisp readability
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(veilBrush)
            )
            // Ambient radial glow behind top-right/center of the Active Control Profile card
            if (!c.isMonochrome) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val glowCenter = Offset(x = size.width * 0.78f, y = size.height * 0.14f)
                    val glowRadius = size.maxDimension * 0.88f
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = glowColors,
                            center = glowCenter,
                            radius = glowRadius
                        )
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Status pills row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MonoStatusBadge(
                        text = if (uiState.overlayRunning) "Overlay Active" else "Overlay Standby",
                        active = uiState.overlayRunning
                    )
                    MonoStatusBadge(
                        text = backendLabel,
                        active = shizukuConnected || uiState.accessibilityConnected,
                        useSecondaryAccent = true
                    )
                }

                // Active profile focal readout
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "ACTIVE CONTROL PROFILE",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                        color = c.textSecondary
                    )
                    Text(
                        text = uiState.activeProfile?.name ?: "default",
                        style = MaterialTheme.typography.headlineSmall,
                        color = c.heroProfileTitleColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = heroSummaryText,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = c.textSecondary
                    )
                }

                // Action buttons row + dynamic last-launched target subtitle
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MonoActionButton(
                            text = "Launch Overlay",
                            icon = Icons.Filled.PlayArrow,
                            primary = true,
                            onClick = onLaunchLastTarget,
                            tag = "launch_overlay_button",
                            modifier = Modifier.weight(1.25f)
                        )

                        MonoActionButton(
                            text = "Edit HUD",
                            icon = Icons.Filled.Edit,
                            primary = false,
                            onClick = { onOpenSandbox(true) },
                            tag = "open_hud_sandbox_button",
                            modifier = Modifier.weight(1f)
                        )

                        if (uiState.overlayRunning) {
                            val stopInteraction = remember { MutableInteractionSource() }
                            Surface(
                                modifier = Modifier
                                    .size(48.dp)
                                    .springPressScale(stopInteraction, pressedScale = 0.92f)
                                    .clip(DashSnackbarShape14)
                                    .clickable(
                                        interactionSource = stopInteraction,
                                        indication = LocalIndication.current,
                                        onClick = onStopOverlay
                                    )
                                    .testTag("stop_overlay_button"),
                                shape = DashSnackbarShape14,
                                color = MonoSurfaceElevated,
                                border = BorderStroke(1.dp, MonoBorderSubtle)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Stop,
                                        contentDescription = "Stop overlay",
                                        tint = MonoWhite,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    val targetInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(DashChipShape10)
                            .clickable(
                                interactionSource = targetInteraction,
                                indication = LocalIndication.current,
                                onClick = onChooseTargetApp
                            )
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("launch_target_subtitle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = "Target launch app",
                                tint = if (uiState.lastLaunchedAppName != null) MonoOffWhite else TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (uiState.lastLaunchedAppName != null) {
                                    "Target: ${uiState.lastLaunchedAppName}"
                                } else {
                                    "Target: Tap to select an app"
                                },
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (uiState.lastLaunchedAppName != null) MonoOffWhite else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (uiState.lastLaunchedAppName != null) "Change" else "Select",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MonoWhite
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdaptiveFeatureGrid(
    columns: Int,
    uiState: DashboardUiState,
    onOpenSandbox: () -> Unit,
    onOpenControlsTab: () -> Unit,
    onOpenLaunchPicker: () -> Unit,
    onUpdateSensitivity: (base: Float, xMult: Float, yMult: Float) -> Unit,
    onUpdateVirtualCursor: (enabled: Boolean, speed: Float, sizeDp: Float) -> Unit
) {
    val diag = uiState.shizukuDiagnostics
    val shizukuReady = diag.status == ShizukuStatus.CONNECTED
    val controlCount = uiState.activeProfile?.controls?.size ?: 0
    val savedAppsCount = uiState.settings.savedLaunchPackages.size

    val editorCard: @Composable (Modifier) -> Unit = { mod ->
        FeatureGridCard(
            icon = Icons.Filled.Gamepad,
            title = "Overlay Editor",
            subtitle = "$controlCount controls mapped",
            badgeText = if (uiState.overlayRunning) "Active" else "Ready",
            badgeActive = uiState.overlayRunning,
            tag = "grid_card_overlay_editor",
            onClick = onOpenSandbox,
            modifier = mod
        ) {
            Text(
                text = "Drag, clone & customize HUD keys",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    val keymappingCard: @Composable (Modifier) -> Unit = { mod ->
        FeatureGridCard(
            icon = Icons.Filled.Memory,
            title = "Keymapping",
            subtitle = if (shizukuReady) diag.activeChannel else "Tap to configure",
            badgeText = if (shizukuReady) "Shizuku Ready" else "Setup",
            badgeActive = shizukuReady,
            badgeUseSecondaryAccent = true,
            tag = "grid_card_keymapping",
            onClick = onOpenControlsTab,
            modifier = mod
        ) {
            Text(
                text = if (shizukuReady) {
                    "${diag.injectedCount} events injected"
                } else {
                    "Shizuku & Accessibility engine"
                },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    val cursorCard: @Composable (Modifier) -> Unit = { mod ->
        var isDraggingSens by remember { mutableStateOf(false) }
        var liveSens by remember { mutableFloatStateOf(uiState.settings.cameraSensitivity) }
        LaunchedEffect(uiState.settings.cameraSensitivity, isDraggingSens) {
            if (!isDraggingSens) liveSens = uiState.settings.cameraSensitivity
        }

        val sensSubtitle = remember(liveSens) { String.format(Locale.US, "%.2fx multiplier", liveSens) }

        FeatureGridCard(
            icon = Icons.Filled.Mouse,
            title = "Cursor & Sens",
            subtitle = sensSubtitle,
            badgeText = if (uiState.settings.virtualCursorEnabled) "Cursor ON" else "OFF",
            badgeActive = uiState.settings.virtualCursorEnabled,
            tag = "grid_card_cursor_sens",
            onClick = null,
            trailingHeader = {
                Switch(
                    checked = uiState.settings.virtualCursorEnabled,
                    onCheckedChange = {
                        onUpdateVirtualCursor(
                            it,
                            uiState.settings.virtualCursorSpeed,
                            uiState.settings.virtualCursorSizeDp
                        )
                    },
                    modifier = Modifier.testTag("grid_switch_cursor"),
                    colors = monoSwitchColors()
                )
            },
            modifier = mod
        ) {
            com.example.ui.theme.MonoSmoothSlider(
                value = uiState.settings.cameraSensitivity,
                valueRange = 0.1f..5.0f,
                compact = true,
                onLiveChange = { next ->
                    isDraggingSens = true
                    liveSens = next
                },
                onValueChangeFinished = { committed ->
                    isDraggingSens = false
                    liveSens = committed
                    onUpdateSensitivity(
                        committed,
                        uiState.settings.sensitivityXMultiplier,
                        uiState.settings.sensitivityYMultiplier
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grid_slider_sensitivity"),
                colors = monoSliderColors()
            )
        }
    }

    val launchAppsCard: @Composable (Modifier) -> Unit = { mod ->
        FeatureGridCard(
            icon = Icons.Filled.Apps,
            title = "Launch Apps",
            subtitle = if (savedAppsCount == 0) "No apps saved" else "$savedAppsCount saved apps",
            badgeText = if (savedAppsCount > 0) "$savedAppsCount Ready" else "Browse",
            badgeActive = savedAppsCount > 0,
            tag = "grid_card_launch_apps",
            onClick = onOpenLaunchPicker,
            modifier = mod
        ) {
            Text(
                text = "Pick any installed app & start HUD",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (columns >= 4) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            editorCard(Modifier.weight(1f))
            keymappingCard(Modifier.weight(1f))
            cursorCard(Modifier.weight(1f))
            launchAppsCard(Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                editorCard(Modifier.weight(1f))
                keymappingCard(Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                cursorCard(Modifier.weight(1f))
                launchAppsCard(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FeatureGridCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeText: String,
    badgeActive: Boolean,
    tag: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    badgeUseSecondaryAccent: Boolean = false,
    trailingHeader: (@Composable () -> Unit)? = null,
    footerContent: @Composable () -> Unit
) {
    val c = NexusTheme.colors
    val cardShape = DashCardShape18
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .heightIn(min = 154.dp)
            .let { if (onClick != null) it.springPressScale(interactionSource, pressedScale = 0.965f) else it }
            .clip(cardShape)
            .let {
                if (onClick != null) {
                    it.clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = onClick
                    )
                } else it
            }
            .testTag(tag),
        shape = cardShape,
        color = c.surface,
        border = BorderStroke(1.dp, c.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = DashLogoShape11,
                    color = c.iconBoxFill,
                    border = BorderStroke(1.dp, c.iconBoxBorder)
                ) {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = title,
                            tint = c.iconBoxTint,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                if (trailingHeader != null) {
                    trailingHeader()
                } else {
                    MonoStatusBadge(
                        text = badgeText,
                        active = badgeActive,
                        useSecondaryAccent = badgeUseSecondaryAccent
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(8.dp))
            footerContent()
        }
    }
}

@Composable
private fun ActiveProfileActionBarCard(
    profile: ControlProfile?,
    onEdit: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onManageProfiles: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("action_bar_active_profile"),
        shape = DashBarShape16,
        color = MonoSurface,
        border = BorderStroke(1.dp, MonoBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onManageProfiles),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Layers,
                        contentDescription = null,
                        tint = if (NexusTheme.colors.isMonochrome) MonoWhite else NexusTheme.colors.iconBoxTint,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Recent Profile: ${profile?.name ?: "default"}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MonoWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${profile?.controls?.size ?: 0} mapped controls • Tap to switch",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                MonoStatusBadge(text = "Active", active = true, useSecondaryAccent = true)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactMonoBarButton(
                    label = "Edit",
                    icon = Icons.Filled.Edit,
                    onClick = onEdit,
                    tag = "bar_profile_edit",
                    modifier = Modifier.weight(1f)
                )
                CompactMonoBarButton(
                    label = "Import",
                    icon = Icons.Filled.FileUpload,
                    onClick = onImport,
                    tag = "bar_profile_import",
                    modifier = Modifier.weight(1f)
                )
                CompactMonoBarButton(
                    label = "Export",
                    icon = Icons.Filled.FileDownload,
                    onClick = onExport,
                    tag = "bar_profile_export",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun QuickSearchLaunchBarCard(
    savedCount: Int,
    onOpenSearch: () -> Unit,
    onOpenLaunchTab: () -> Unit
) {
    val barInteraction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .springPressScale(barInteraction, pressedScale = 0.98f)
            .clip(DashBarShape16)
            .clickable(
                interactionSource = barInteraction,
                indication = LocalIndication.current,
                onClick = onOpenSearch
            )
            .testTag("quick_search_launch_bar"),
        shape = DashBarShape16,
        color = MonoSurface,
        border = BorderStroke(1.dp, MonoBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Search installed apps",
                    tint = MonoOffWhite,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Search installed apps to launch...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                modifier = Modifier
                    .clip(DashChipShape10)
                    .clickable(onClick = onOpenLaunchTab),
                shape = DashChipShape10,
                color = MonoSurfaceElevated,
                border = BorderStroke(1.dp, MonoBorderSubtle)
            ) {
                Text(
                    text = if (savedCount > 0) "List ($savedCount)" else "Add App",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MonoWhite,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun BackendStatusBarCard(
    uiState: DashboardUiState,
    onTestKey: () -> Unit,
    onConfigure: () -> Unit
) {
    val diag = uiState.shizukuDiagnostics
    val shizukuReady = diag.status == ShizukuStatus.CONNECTED
    val overlayReady = uiState.permissions.overlayGranted

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = DashBarShape16,
        color = MonoSurface,
        border = BorderStroke(1.dp, MonoBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (shizukuReady && overlayReady) "Engine Ready" else "System Permissions",
                    style = MaterialTheme.typography.titleSmall,
                    color = MonoWhite
                )
                Text(
                    text = "Overlay: ${if (overlayReady) "Granted" else "Needed"} • Shizuku: ${if (shizukuReady) "Connected" else "Standby"}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextSecondary
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactMonoBarButton(
                    label = "Test",
                    icon = null,
                    onClick = onTestKey,
                    tag = "bar_test_key"
                )
                CompactMonoBarButton(
                    label = "Setup",
                    icon = null,
                    onClick = onConfigure,
                    tag = "bar_setup_engine"
                )
            }
        }
    }
}

@Composable
private fun ActionStripBarCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionText: String,
    tag: String,
    onAction: () -> Unit
) {
    val stripInteraction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .springPressScale(stripInteraction, pressedScale = 0.98f)
            .clip(DashBarShape16)
            .clickable(
                interactionSource = stripInteraction,
                indication = LocalIndication.current,
                onClick = onAction
            )
            .testTag(tag),
        shape = DashBarShape16,
        color = MonoSurface,
        border = BorderStroke(1.dp, MonoBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MonoSurfaceElevated,
                    border = BorderStroke(1.dp, MonoBorder)
                ) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = null, tint = MonoWhite, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = MonoWhite)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
            Spacer(Modifier.width(10.dp))
            CompactMonoBarButton(
                label = actionText,
                icon = null,
                onClick = onAction,
                tag = "${tag}_btn"
            )
        }
    }
}

@Composable
private fun CompactMonoBarButton(
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    val c = NexusTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .heightIn(min = 40.dp)
            .springPressScale(interactionSource, pressedScale = 0.94f)
            .clip(DashActionShape11)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .testTag(tag),
        shape = DashActionShape11,
        color = c.surfaceElevated,
        border = BorderStroke(1.dp, if (c.isMonochrome) c.borderSubtle else c.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (c.isMonochrome) c.accentBright else c.iconBoxTint,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun MonochromeNavigationRail(
    selectedTab: DashboardTab,
    onSelectTab: (DashboardTab) -> Unit
) {
    val c = NexusTheme.colors
    Row(modifier = Modifier.fillMaxHeight()) {
        Surface(
            modifier = Modifier
                .width(84.dp)
                .fillMaxHeight(),
            color = c.navSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(vertical = 16.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = DashLogoShape11,
                    color = c.headerLogoBg,
                    border = BorderStroke(1.dp, c.headerLogoBorder)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_icon_pc_logo),
                        contentDescription = "Nexus Control",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(Modifier.height(10.dp))

                BottomNavDestination.entries.forEach { dest ->
                    val isSelected = selectedTab == dest.tab ||
                        (dest == BottomNavDestination.HOME && selectedTab == DashboardTab.CONTROLS)
                    val interactionSource = remember { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .springPressScale(interactionSource, pressedScale = 0.92f)
                            .clip(DashRailItemShape14)
                            .background(if (isSelected) c.navSelectedFill else Color.Transparent)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = LocalIndication.current
                            ) { onSelectTab(dest.tab) }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("nav_rail_${dest.name.lowercase(Locale.US)}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (isSelected) dest.activeIcon else dest.inactiveIcon,
                            contentDescription = dest.label,
                            tint = if (isSelected) c.navActiveTint else c.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) c.navActiveTint else c.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        VerticalDivider(thickness = 1.dp, color = c.divider)
    }
}

@Composable
private fun MonochromeBottomNavBar(
    selectedTab: DashboardTab,
    onSelectTab: (DashboardTab) -> Unit
) {
    val c = NexusTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = c.navSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = c.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomNavDestination.entries.forEach { dest ->
                    val isSelected = selectedTab == dest.tab ||
                        (dest == BottomNavDestination.HOME && selectedTab == DashboardTab.CONTROLS)
                    val interactionSource = remember { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .springPressScale(interactionSource, pressedScale = 0.92f)
                            .clip(DashNavItemShape12)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = LocalIndication.current
                            ) { onSelectTab(dest.tab) }
                            .padding(vertical = 6.dp)
                            .testTag("bottom_nav_${dest.name.lowercase(Locale.US)}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(2.5.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) c.navIndicatorColor else Color.Transparent)
                                .let {
                                    if (isSelected) {
                                        it.shadow(
                                            elevation = 8.dp,
                                            shape = CircleShape,
                                            ambientColor = c.navIndicatorColor,
                                            spotColor = c.navIndicatorColor
                                        )
                                    } else {
                                        it
                                    }
                                }
                        )
                        Spacer(Modifier.height(5.dp))
                        Icon(
                            imageVector = if (isSelected) dest.activeIcon else dest.inactiveIcon,
                            contentDescription = dest.label,
                            tint = if (isSelected) c.navActiveTint else c.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) c.navActiveTint else c.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
