package com.example

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.input.ShizukuActivationResult
import com.example.overlay.FloatingOverlayService
import com.example.sandbox.HudSandboxActivity
import com.example.ui.dashboard.DashboardScreen
import com.example.ui.dashboard.DashboardViewModel
import com.example.ui.theme.NexusControlTheme
import com.example.util.DisplayRefreshOptimizer
import com.example.util.PermissionGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val viewModel: DashboardViewModel by viewModels {
        DashboardViewModel.factory(PojavControlApp.from(this).container)
    }

    private var pendingExportJson: String = ""
    private var snackbarHostState: SnackbarHostState? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshSystemStatus(this)
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val (raw, displayName) = withContext(Dispatchers.IO) {
                val fileName = runCatching {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) c.getString(idx) else null
                        } else null
                    }
                }.getOrNull() ?: uri.lastPathSegment
                val text = runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                text to fileName
            }
            if (raw == null) {
                showSnackbar(getString(R.string.import_failed_toast))
                return@launch
            }
            viewModel.importProfileJson(raw, displayName) { result ->
                result.onSuccess { imported ->
                    showSnackbar("Imported profile \"${imported.name}\" (${imported.controls.size} controls)")
                }.onFailure {
                    showSnackbar(getString(R.string.import_failed_toast))
                }
            }
        }
    }

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(pendingExportJson) }
                }.isSuccess
            }
            showSnackbar(if (ok) getString(R.string.profile_exported_toast) else "Failed to export JSON")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DisplayRefreshOptimizer.applyHighRefreshRate(this)
        enableEdgeToEdge()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val hostState = remember { SnackbarHostState() }
            snackbarHostState = hostState

            NexusControlTheme(appTheme = uiState.settings.appTheme) {
                DashboardScreen(
                    uiState = uiState,
                    snackbarHostState = hostState,
                    onLaunchLastOverlayTarget = { openAppPicker ->
                        launchLastOverlayTarget(openAppPicker)
                    },
                    onLaunchOverlayAndApp = { pkg, label -> launchOverlayAndApp(pkg, label) },
                    onToggleSavedLaunchApp = { pkg -> viewModel.toggleSavedLaunchApp(this, pkg) },
                    onRemoveSavedLaunchApp = viewModel::removeSavedLaunchApp,
                    onEnsureInstalledAppsLoaded = { viewModel.loadInstalledApps(this, forceReload = false) },
                    onRefreshInstalledApps = { viewModel.loadInstalledApps(this, forceReload = true) },
                    onStopOverlay = {
                        if (FloatingOverlayService.isRunning.value) {
                            FloatingOverlayService.stop(this)
                        } else {
                            val container = PojavControlApp.from(this).container
                            container.inputDispatcher.releaseAllAndAwait(150L)
                            container.shizukuBridge.disconnectOverlaySession(awaitTeardownMs = 200L)
                        }
                        showSnackbar("Floating overlay stopped")
                    },
                    onOpenSandbox = { editMode ->
                        startActivity(HudSandboxActivity.createIntent(this, startInEditMode = editMode))
                    },
                    onRequestOverlayPermission = { openOverlayPermissionSettings() },
                    onRequestShizuku = {
                        handleShizukuActivationResult(viewModel.activateShizuku())
                    },
                    onReconnectShizuku = {
                        handleShizukuActivationResult(viewModel.reconnectShizuku())
                    },
                    onTestShizukuInjection = {
                        viewModel.testShizukuKeyInjection { _, message ->
                            showSnackbar(message)
                        }
                    },
                    onOpenAccessibilitySettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    },
                    onRequestNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onSelectProfile = viewModel::selectProfile,
                    onCreateProfile = { name, clone ->
                        viewModel.createProfile(name, clone)
                        showSnackbar("Created profile \"$name\"")
                    },
                    onDeleteProfile = { id ->
                        viewModel.deleteProfile(id)
                        showSnackbar("Deleted profile")
                    },
                    onImportJson = {
                        importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    onExportJson = { profile ->
                        pendingExportJson = viewModel.exportProfileJson(profile)
                        val safeName = profile.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").lowercase()
                        exportJsonLauncher.launch("nexus_control_${safeName}.json")
                    },
                    onUpdateSensitivity = viewModel::updateSensitivity,
                    onUpdateVirtualCursor = viewModel::updateVirtualCursor,
                    onUpdateCameraLookMode = viewModel::updateCameraLookMode,
                    onPreviewMouseCpsLimits = viewModel::previewMouseCpsLimits,
                    onUpdateMouseCpsLimits = viewModel::updateMouseCpsLimits,
                    onUpdateSwipeThreshold = viewModel::updateSwipeThreshold,
                    onUpdateGridSnap = viewModel::updateGridSnap,
                    onUpdateBackend = { pref ->
                        val activation = viewModel.updatePreferredBackend(pref)
                        if (activation != null) {
                            handleShizukuActivationResult(activation)
                        }
                    },
                    onUpdateAppTheme = viewModel::updateAppTheme
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSystemStatus(this)
    }

    private fun launchLastOverlayTarget(onNeedAppSelection: () -> Unit) {
        val prefs = getSharedPreferences(DashboardViewModel.PREFS_NAME, MODE_PRIVATE)
        val lastPkg = prefs.getString(DashboardViewModel.KEY_LAST_LAUNCHED_PACKAGE, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val lastName = prefs.getString(DashboardViewModel.KEY_LAST_LAUNCHED_APP_NAME, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (lastPkg == null) {
            Toast.makeText(this, getString(R.string.select_app_first_toast), Toast.LENGTH_SHORT).show()
            onNeedAppSelection()
            return
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(lastPkg)
        if (launchIntent == null) {
            Toast.makeText(
                this,
                getString(R.string.saved_app_not_installed_toast, lastName ?: lastPkg),
                Toast.LENGTH_SHORT
            ).show()
            onNeedAppSelection()
            return
        }

        if (!PermissionGuards.safeCanDrawOverlays(this)) {
            showSnackbar(getString(R.string.overlay_permission_required))
            openOverlayPermissionSettings()
            return
        }

        val resolvedLabel = lastName ?: lastPkg
        viewModel.saveLastLaunchedApp(this, lastPkg, resolvedLabel)
        if (!FloatingOverlayService.start(this, editMode = false)) {
            showSnackbar(FloatingOverlayService.lastWarning.value ?: "Unable to start floating overlay")
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(launchIntent) }
            .onFailure { showSnackbar("Unable to launch $resolvedLabel") }
    }

    private fun launchOverlayAndApp(
        packageName: String,
        appLabel: String
    ) {
        viewModel.saveLastLaunchedApp(this, packageName, appLabel)
        if (!PermissionGuards.safeCanDrawOverlays(this)) {
            showSnackbar(getString(R.string.overlay_permission_required))
            openOverlayPermissionSettings()
            return
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            if (!FloatingOverlayService.start(this, editMode = false)) {
                showSnackbar(FloatingOverlayService.lastWarning.value ?: "Unable to start floating overlay")
                return
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launchIntent) }
                .onFailure { showSnackbar("Unable to launch $appLabel") }
        } else {
            Toast.makeText(
                this,
                getString(R.string.saved_app_not_installed_toast, appLabel),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
    }

    private fun handleShizukuActivationResult(result: ShizukuActivationResult) {
        when (result) {
            ShizukuActivationResult.ALREADY_CONNECTED -> {
                showSnackbar("Shizuku UserService is already connected and active")
            }
            ShizukuActivationResult.BINDING_STARTED -> {
                showSnackbar("Binding Shizuku privileged input UserService...")
            }
            ShizukuActivationResult.PERMISSION_REQUESTED -> {
                showSnackbar("Allow Nexus Control in the Shizuku permission prompt")
            }
            ShizukuActivationResult.SHIZUKU_NOT_RUNNING -> {
                val opened = viewModel.openShizukuApp(this)
                showSnackbar(
                    if (opened) "Opening Shizuku — start the service then return here"
                    else "Shizuku service is stopped — please open Shizuku and start it"
                )
            }
            ShizukuActivationResult.SHIZUKU_NOT_INSTALLED -> {
                showSnackbar("Shizuku app is not installed. Install Shizuku to enable zero-root key injection.")
            }
            ShizukuActivationResult.ERROR -> {
                showSnackbar("Shizuku check failed — see diagnostics panel")
            }
        }
    }

    private fun showSnackbar(message: String) {
        lifecycleScope.launch {
            snackbarHostState?.showSnackbar(message)
        }
    }
}
