package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppTheme
import com.example.model.CameraLookMode
import com.example.model.CursorMode
import com.example.model.InputBackendPreference
import com.example.model.OverlayInputMode
import com.example.model.OverlaySettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "pojav_control_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val APP_THEME = stringPreferencesKey("app_theme")
        val CAMERA_SENSITIVITY = floatPreferencesKey("camera_sensitivity")
        val SENS_X_MULT = floatPreferencesKey("sens_x_mult")
        val SENS_Y_MULT = floatPreferencesKey("sens_y_mult")
        val VIRTUAL_CURSOR_ENABLED = booleanPreferencesKey("virtual_cursor_enabled")
        val CURSOR_MODE = stringPreferencesKey("cursor_mode")
        val CAMERA_LOOK_MODE = stringPreferencesKey("camera_look_mode")
        val VIRTUAL_CURSOR_SPEED = floatPreferencesKey("virtual_cursor_speed")
        val VIRTUAL_CURSOR_SIZE = floatPreferencesKey("virtual_cursor_size")
        val MOUSE_ACCEL_ENABLED = booleanPreferencesKey("mouse_accel_enabled")
        val MOUSE_ACCEL_STRENGTH = floatPreferencesKey("mouse_accel_strength")
        val CAMERA_SMOOTHING = floatPreferencesKey("camera_smoothing")
        val LMB_CPS_UNLIMITED = booleanPreferencesKey("lmb_cps_unlimited")
        val LMB_MAX_CPS = intPreferencesKey("lmb_max_cps")
        val RMB_CPS_UNLIMITED = booleanPreferencesKey("rmb_cps_unlimited")
        val RMB_MAX_CPS = intPreferencesKey("rmb_max_cps")
        val SWIPE_THRESHOLD_DP = floatPreferencesKey("swipe_threshold_dp")
        val GRID_SNAP_ENABLED = booleanPreferencesKey("grid_snap_enabled")
        val GRID_SNAP_SIZE = intPreferencesKey("grid_snap_size")
        val PREFERRED_BACKEND = stringPreferencesKey("preferred_backend")
        val SAVED_LAUNCH_PACKAGES = stringPreferencesKey("saved_launch_packages")
    }

    val settingsFlow: Flow<OverlaySettings> = context.settingsDataStore.data.map { prefs ->
        OverlaySettings(
            activeProfileId = prefs[Keys.ACTIVE_PROFILE_ID] ?: "default",
            appTheme = prefs[Keys.APP_THEME]
                ?.let { runCatching { AppTheme.valueOf(it) }.getOrNull() }
                ?: AppTheme.MONOCHROME,
            cameraSensitivity = (prefs[Keys.CAMERA_SENSITIVITY] ?: 1.0f).coerceIn(0.1f, 5.0f),
            sensitivityXMultiplier = (prefs[Keys.SENS_X_MULT] ?: 1.0f).coerceIn(0.2f, 3.0f),
            sensitivityYMultiplier = (prefs[Keys.SENS_Y_MULT] ?: 1.0f).coerceIn(0.2f, 3.0f),
            virtualCursorEnabled = prefs[Keys.VIRTUAL_CURSOR_ENABLED] ?: false,
            cursorMode = prefs[Keys.CURSOR_MODE]
                ?.let { runCatching { CursorMode.valueOf(it) }.getOrNull() }
                ?: CursorMode.CAMERA,
            cameraLookMode = prefs[Keys.CAMERA_LOOK_MODE]
                ?.let { runCatching { CameraLookMode.valueOf(it) }.getOrNull() }
                ?: CameraLookMode.NATIVE_MOUSE,
            virtualCursorSpeed = (prefs[Keys.VIRTUAL_CURSOR_SPEED] ?: 1.0f).coerceIn(0.1f, 5.0f),
            virtualCursorSizeDp = (prefs[Keys.VIRTUAL_CURSOR_SIZE] ?: 24f).coerceIn(14f, 44f),
            mouseAccelerationEnabled = prefs[Keys.MOUSE_ACCEL_ENABLED] ?: true,
            mouseAccelerationStrength = (prefs[Keys.MOUSE_ACCEL_STRENGTH] ?: 1.0f).coerceIn(0.0f, 2.0f),
            cameraSmoothing = (prefs[Keys.CAMERA_SMOOTHING] ?: 0.45f).coerceIn(0.0f, 1.0f),
            lmbCpsUnlimited = prefs[Keys.LMB_CPS_UNLIMITED] ?: true,
            lmbMaxCps = (prefs[Keys.LMB_MAX_CPS] ?: 20).coerceIn(
                OverlaySettings.MIN_MOUSE_CPS,
                OverlaySettings.MAX_MOUSE_CPS
            ),
            rmbCpsUnlimited = prefs[Keys.RMB_CPS_UNLIMITED] ?: true,
            rmbMaxCps = (prefs[Keys.RMB_MAX_CPS] ?: 20).coerceIn(
                OverlaySettings.MIN_MOUSE_CPS,
                OverlaySettings.MAX_MOUSE_CPS
            ),
            swipeThresholdDp = (prefs[Keys.SWIPE_THRESHOLD_DP] ?: 12f).coerceIn(4f, 32f),
            gridSnapEnabled = prefs[Keys.GRID_SNAP_ENABLED] ?: true,
            gridSnapSizeDp = prefs[Keys.GRID_SNAP_SIZE] ?: 8,
            preferredBackend = prefs[Keys.PREFERRED_BACKEND]
                ?.let { runCatching { InputBackendPreference.valueOf(it) }.getOrNull() }
                ?: InputBackendPreference.AUTO,
            savedLaunchPackages = prefs[Keys.SAVED_LAUNCH_PACKAGES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?: emptyList()
        )
    }

    suspend fun setActiveProfileId(profileId: String) {
        context.settingsDataStore.edit { it[Keys.ACTIVE_PROFILE_ID] = profileId }
    }

    suspend fun updateAppTheme(theme: AppTheme) {
        context.settingsDataStore.edit { it[Keys.APP_THEME] = theme.name }
    }

    suspend fun updateSensitivity(base: Float, xMult: Float, yMult: Float) {
        context.settingsDataStore.edit {
            it[Keys.CAMERA_SENSITIVITY] = base.coerceIn(0.1f, 5.0f)
            it[Keys.SENS_X_MULT] = xMult.coerceIn(0.2f, 3.0f)
            it[Keys.SENS_Y_MULT] = yMult.coerceIn(0.2f, 3.0f)
        }
    }

    suspend fun updateInGameCursorSensitivity(master: Float, xMult: Float, yMult: Float) {
        context.settingsDataStore.edit {
            it[Keys.CAMERA_SENSITIVITY] = master.coerceIn(0.1f, 5.0f)
            it[Keys.VIRTUAL_CURSOR_SPEED] = 1.0f
            it[Keys.SENS_X_MULT] = xMult.coerceIn(0.2f, 3.0f)
            it[Keys.SENS_Y_MULT] = yMult.coerceIn(0.2f, 3.0f)
        }
    }

    suspend fun updateMouseAcceleration(enabled: Boolean, strength: Float, smoothing: Float) {
        context.settingsDataStore.edit {
            it[Keys.MOUSE_ACCEL_ENABLED] = enabled
            it[Keys.MOUSE_ACCEL_STRENGTH] = strength.coerceIn(0.0f, 2.0f)
            it[Keys.CAMERA_SMOOTHING] = smoothing.coerceIn(0.0f, 1.0f)
        }
    }

    suspend fun updateMouseCpsLimits(
        lmbUnlimited: Boolean,
        lmbMaxCps: Int,
        rmbUnlimited: Boolean,
        rmbMaxCps: Int
    ) {
        context.settingsDataStore.edit {
            it[Keys.LMB_CPS_UNLIMITED] = lmbUnlimited
            it[Keys.LMB_MAX_CPS] = lmbMaxCps.coerceIn(
                OverlaySettings.MIN_MOUSE_CPS,
                OverlaySettings.MAX_MOUSE_CPS
            )
            it[Keys.RMB_CPS_UNLIMITED] = rmbUnlimited
            it[Keys.RMB_MAX_CPS] = rmbMaxCps.coerceIn(
                OverlaySettings.MIN_MOUSE_CPS,
                OverlaySettings.MAX_MOUSE_CPS
            )
        }
    }

    suspend fun updateVirtualCursor(enabled: Boolean, speed: Float, sizeDp: Float) {
        context.settingsDataStore.edit {
            it[Keys.VIRTUAL_CURSOR_ENABLED] = enabled
            it[Keys.VIRTUAL_CURSOR_SPEED] = speed.coerceIn(0.1f, 5.0f)
            it[Keys.VIRTUAL_CURSOR_SIZE] = sizeDp.coerceIn(14f, 44f)
        }
    }

    suspend fun setVirtualCursorEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.VIRTUAL_CURSOR_ENABLED] = enabled }
    }

    suspend fun setCursorMode(mode: CursorMode) {
        context.settingsDataStore.edit { it[Keys.CURSOR_MODE] = mode.name }
    }

    suspend fun setVirtualCursorState(enabled: Boolean, mode: CursorMode) {
        context.settingsDataStore.edit {
            it[Keys.VIRTUAL_CURSOR_ENABLED] = enabled
            it[Keys.CURSOR_MODE] = mode.name
        }
    }

    suspend fun setCameraLookMode(mode: CameraLookMode) {
        context.settingsDataStore.edit { it[Keys.CAMERA_LOOK_MODE] = mode.name }
    }

    suspend fun applyOverlayInputMode(mode: OverlayInputMode, enabled: Boolean = true) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.VIRTUAL_CURSOR_ENABLED] = enabled
            prefs[Keys.CURSOR_MODE] = mode.cursorMode.name
            mode.cameraLookMode?.let { prefs[Keys.CAMERA_LOOK_MODE] = it.name }
        }
    }

    suspend fun updateSwipeThreshold(dp: Float) {
        context.settingsDataStore.edit { it[Keys.SWIPE_THRESHOLD_DP] = dp.coerceIn(4f, 32f) }
    }

    suspend fun updateGridSnap(enabled: Boolean, gridSizeDp: Int) {
        context.settingsDataStore.edit {
            it[Keys.GRID_SNAP_ENABLED] = enabled
            it[Keys.GRID_SNAP_SIZE] = gridSizeDp.coerceIn(4, 24)
        }
    }

    suspend fun updatePreferredBackend(backend: InputBackendPreference) {
        context.settingsDataStore.edit { it[Keys.PREFERRED_BACKEND] = backend.name }
    }

    suspend fun addSavedLaunchApp(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_LAUNCH_PACKAGES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toMutableList()
                ?: mutableListOf()
            if (pkg !in current) {
                current.add(pkg)
                prefs[Keys.SAVED_LAUNCH_PACKAGES] = current.joinToString("\n")
            }
        }
    }

    suspend fun removeSavedLaunchApp(packageName: String) {
        val pkg = packageName.trim()
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_LAUNCH_PACKAGES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() && it != pkg }
                ?: emptyList()
            prefs[Keys.SAVED_LAUNCH_PACKAGES] = current.joinToString("\n")
        }
    }

    suspend fun toggleSavedLaunchApp(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_LAUNCH_PACKAGES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toMutableList()
                ?: mutableListOf()
            if (pkg in current) {
                current.removeAll { it == pkg }
            } else {
                current.add(pkg)
            }
            prefs[Keys.SAVED_LAUNCH_PACKAGES] = current.joinToString("\n")
        }
    }
}
