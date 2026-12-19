package com.example.ui.dashboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.input.ControlAccessibilityService
import com.example.input.ShizukuActivationResult
import com.example.input.ShizukuDiagnostics
import com.example.input.ShizukuStatus
import com.example.model.AppTheme
import com.example.model.CameraLookMode
import com.example.model.ControlProfile
import com.example.model.InputBackendPreference
import com.example.model.OverlaySettings
import com.example.overlay.FloatingOverlayService
import com.example.util.PermissionGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class PermissionSnapshot(
    val overlayGranted: Boolean = false,
    val notificationGranted: Boolean = true,
    val accessibilityEnabledInSettings: Boolean = false
)

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isUserApp: Boolean,
    val iconBitmap: ImageBitmap? = null
)

data class DashboardUiState(
    val profiles: List<ControlProfile> = emptyList(),
    val settings: OverlaySettings = OverlaySettings(),
    val permissions: PermissionSnapshot = PermissionSnapshot(),
    val shizukuStatus: ShizukuStatus = ShizukuStatus.UNAVAILABLE,
    val shizukuDiagnostics: ShizukuDiagnostics = ShizukuDiagnostics(),
    val accessibilityConnected: Boolean = false,
    val overlayRunning: Boolean = false,
    val overlayWarning: String? = null,
    val installedApps: List<InstalledAppItem> = emptyList(),
    val isLoadingApps: Boolean = false,
    val lastLaunchedPackage: String? = null,
    val lastLaunchedAppName: String? = null
) {
    val activeProfile: ControlProfile?
        get() = profiles.firstOrNull { it.id == settings.activeProfileId } ?: profiles.firstOrNull()
}

class DashboardViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    private val _isLoadingApps = MutableStateFlow(false)
    private val _lastLaunchedApp = MutableStateFlow<Pair<String?, String?>>(null to null)

    val uiState: StateFlow<DashboardUiState> = combine(
        container.profileRepository.profilesFlow,
        container.settingsRepository.settingsFlow,
        _permissions,
        container.shizukuBridge.diagnostics,
        ControlAccessibilityService.isConnected,
        FloatingOverlayService.isRunning,
        FloatingOverlayService.lastWarning,
        _installedApps,
        _isLoadingApps,
        _lastLaunchedApp
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val diag = values[3] as ShizukuDiagnostics
        @Suppress("UNCHECKED_CAST")
        val lastApp = values[9] as Pair<String?, String?>
        DashboardUiState(
            profiles = values[0] as List<ControlProfile>,
            settings = values[1] as OverlaySettings,
            permissions = values[2] as PermissionSnapshot,
            shizukuStatus = diag.status,
            shizukuDiagnostics = diag,
            accessibilityConnected = values[4] as Boolean,
            overlayRunning = values[5] as Boolean,
            overlayWarning = values[6] as String?,
            installedApps = values[7] as List<InstalledAppItem>,
            isLoadingApps = values[8] as Boolean,
            lastLaunchedPackage = lastApp.first,
            lastLaunchedAppName = lastApp.second
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DashboardUiState()
    )

    fun refreshSystemStatus(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            val overlayGranted = PermissionGuards.safeCanDrawOverlays(appContext)
            val notifGranted = PermissionGuards.safeIsPostNotificationsGranted(appContext)
            val a11yEnabledInSettings = ControlAccessibilityService.isEnabledInSettings(appContext)
            _permissions.value = PermissionSnapshot(
                overlayGranted = overlayGranted,
                notificationGranted = notifGranted,
                accessibilityEnabledInSettings = a11yEnabledInSettings
            )
            if (overlayGranted && FloatingOverlayService.lastWarning.value?.contains("Overlay permission", ignoreCase = true) == true) {
                FloatingOverlayService.clearWarning()
            }
            loadLastLaunchedAppInternal(appContext)
            runCatching { container.shizukuBridge.refreshStatus() }
        }
    }

    fun loadLastLaunchedApp(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            loadLastLaunchedAppInternal(appContext)
        }
    }

    private fun loadLastLaunchedAppInternal(appContext: Context) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPkg = prefs.getString(KEY_LAST_LAUNCHED_PACKAGE, null)?.trim()?.takeIf { it.isNotEmpty() }
        val savedName = prefs.getString(KEY_LAST_LAUNCHED_APP_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
        if (savedPkg == null) {
            _lastLaunchedApp.value = null to null
            return
        }
        val resolvedName = savedName ?: resolveAppLabel(appContext, savedPkg)
        _lastLaunchedApp.value = savedPkg to resolvedName
    }

    fun saveLastLaunchedApp(context: Context, packageName: String, appName: String) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return
        val cleanName = appName.trim().ifEmpty { resolveAppLabel(context, cleanPkg) }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_LAUNCHED_PACKAGE, cleanPkg)
            .putString(KEY_LAST_LAUNCHED_APP_NAME, cleanName)
            .apply()
        _lastLaunchedApp.value = cleanPkg to cleanName
    }

    private fun resolveAppLabel(context: Context, packageName: String): String {
        val cached = _installedApps.value.firstOrNull { it.packageName == packageName }?.label
        if (!cached.isNullOrBlank()) return cached
        return runCatching {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull() ?: packageName
    }

    fun activateShizuku(): ShizukuActivationResult {
        return container.shizukuBridge.requestPermissionOrActivate()
    }

    fun reconnectShizuku(): ShizukuActivationResult {
        return container.shizukuBridge.reconnectNow()
    }

    fun openShizukuApp(context: Context): Boolean {
        return container.shizukuBridge.openShizukuApp(context)
    }

    fun testShizukuKeyInjection(onResult: (success: Boolean, message: String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            container.shizukuBridge.refreshStatus()
            container.inputDispatcher.sendTestKeyPulse(onResult = onResult)
        }
    }

    fun selectProfile(profileId: String) {
        viewModelScope.launch {
            container.settingsRepository.setActiveProfileId(profileId)
        }
    }

    fun updateAppTheme(theme: AppTheme) {
        viewModelScope.launch {
            container.settingsRepository.updateAppTheme(theme)
        }
    }

    fun createProfile(name: String, cloneActive: Boolean) {
        viewModelScope.launch {
            val base = if (cloneActive) uiState.value.activeProfile else null
            val created = container.profileRepository.createProfile(name, base)
            container.settingsRepository.setActiveProfileId(created.id)
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            val deleted = container.profileRepository.deleteProfile(profileId)
            if (deleted && uiState.value.settings.activeProfileId == profileId) {
                val fallback = uiState.value.profiles.firstOrNull { it.id != profileId }?.id ?: "default"
                container.settingsRepository.setActiveProfileId(fallback)
            }
        }
    }

    fun importProfileJson(
        rawJson: String,
        suggestedName: String? = null,
        onResult: (Result<ControlProfile>) -> Unit
    ) {
        viewModelScope.launch {
            val res = container.profileRepository.importFromJson(rawJson, suggestedName)
            res.onSuccess { imported ->
                container.settingsRepository.setActiveProfileId(imported.id)
            }
            onResult(res)
        }
    }

    fun exportProfileJson(profile: ControlProfile): String {
        return container.profileRepository.exportToJson(profile)
    }

    fun updateSensitivity(base: Float, xMult: Float, yMult: Float) {
        viewModelScope.launch {
            container.settingsRepository.updateSensitivity(base, xMult, yMult)
        }
    }

    fun updateVirtualCursor(enabled: Boolean, speed: Float, sizeDp: Float) {
        viewModelScope.launch {
            container.settingsRepository.updateVirtualCursor(enabled, speed, sizeDp)
        }
    }

    fun updateCameraLookMode(mode: CameraLookMode) {
        viewModelScope.launch {
            container.settingsRepository.setCameraLookMode(mode)
        }
    }

    fun previewMouseCpsLimits(
        lmbUnlimited: Boolean,
        lmbMaxCps: Int,
        rmbUnlimited: Boolean,
        rmbMaxCps: Int
    ) {
        container.inputDispatcher.updateMouseCpsLimits(
            lmbUnlimited = lmbUnlimited,
            lmbMaxCps = lmbMaxCps,
            rmbUnlimited = rmbUnlimited,
            rmbMaxCps = rmbMaxCps
        )
    }

    fun updateMouseCpsLimits(
        lmbUnlimited: Boolean,
        lmbMaxCps: Int,
        rmbUnlimited: Boolean,
        rmbMaxCps: Int
    ) {
        container.inputDispatcher.updateMouseCpsLimits(
            lmbUnlimited = lmbUnlimited,
            lmbMaxCps = lmbMaxCps,
            rmbUnlimited = rmbUnlimited,
            rmbMaxCps = rmbMaxCps
        )
        viewModelScope.launch {
            container.settingsRepository.updateMouseCpsLimits(
                lmbUnlimited = lmbUnlimited,
                lmbMaxCps = lmbMaxCps,
                rmbUnlimited = rmbUnlimited,
                rmbMaxCps = rmbMaxCps
            )
        }
    }

    fun updateSwipeThreshold(dp: Float) {
        viewModelScope.launch {
            container.settingsRepository.updateSwipeThreshold(dp)
        }
    }

    fun updateGridSnap(enabled: Boolean, sizeDp: Int) {
        viewModelScope.launch {
            container.settingsRepository.updateGridSnap(enabled, sizeDp)
        }
    }

    fun updatePreferredBackend(pref: InputBackendPreference): ShizukuActivationResult? {
        viewModelScope.launch {
            container.settingsRepository.updatePreferredBackend(pref)
        }
        return if (pref == InputBackendPreference.SHIZUKU) {
            container.shizukuBridge.requestPermissionOrActivate()
        } else {
            null
        }
    }

    fun loadInstalledApps(context: Context, forceReload: Boolean = false) {
        if (_isLoadingApps.value) return
        if (!forceReload && _installedApps.value.isNotEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            _isLoadingApps.value = true
            val loaded = withContext(Dispatchers.IO) {
                queryLaunchableApps(appContext)
            }
            _installedApps.value = loaded
            _isLoadingApps.value = false
        }
    }

    fun addSavedLaunchApp(packageName: String) {
        viewModelScope.launch {
            container.settingsRepository.addSavedLaunchApp(packageName)
        }
    }

    fun removeSavedLaunchApp(packageName: String) {
        viewModelScope.launch {
            container.settingsRepository.removeSavedLaunchApp(packageName)
        }
    }

    fun toggleSavedLaunchApp(context: Context, packageName: String) {
        val appContext = context.applicationContext
        val wasSaved = packageName in uiState.value.settings.savedLaunchPackages
        viewModelScope.launch(Dispatchers.IO) {
            if (!wasSaved) {
                val label = resolveAppLabel(appContext, packageName)
                saveLastLaunchedApp(appContext, packageName, label)
            }
            container.settingsRepository.toggleSavedLaunchApp(packageName)
        }
    }

    private fun queryLaunchableApps(context: Context): List<InstalledAppItem> {
        val pm = context.packageManager
        val selfPackage = context.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val seenPackages = LinkedHashSet<String>()
        val items = ArrayList<InstalledAppItem>(resolved.size)

        for (info in resolved) {
            val actInfo = info.activityInfo ?: continue
            val pkg = actInfo.packageName ?: continue
            if (pkg == selfPackage || !seenPackages.add(pkg)) continue

            val label = runCatching { info.loadLabel(pm)?.toString()?.trim() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: pkg

            val appInfo = actInfo.applicationInfo
            val isPureSystem = appInfo != null &&
                (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val isUserApp = !isPureSystem

            val iconBitmap = runCatching {
                info.loadIcon(pm)?.toBitmap(width = 72, height = 72)?.asImageBitmap()
            }.getOrNull()

            items.add(
                InstalledAppItem(
                    packageName = pkg,
                    label = label,
                    isUserApp = isUserApp,
                    iconBitmap = iconBitmap
                )
            )
        }

        return items.sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    companion object {
        const val PREFS_NAME = "project_control_prefs"
        const val KEY_LAST_LAUNCHED_PACKAGE = "last_launched_package"
        const val KEY_LAST_LAUNCHED_APP_NAME = "last_launched_app_name"

        fun factory(container: AppContainer): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return DashboardViewModel(container) as T
                }
            }
        }
    }
}
