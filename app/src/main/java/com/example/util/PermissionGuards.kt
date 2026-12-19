package com.example.util

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.AppContainer
import com.example.PojavControlApp

/**
 * Centralized defensive checks for runtime permissions, AccessibilityService settings,
 * and application container access after app updates or revoked permissions.
 */
object PermissionGuards {

    private const val TAG = "PermissionGuards"

    fun safeCanDrawOverlays(context: Context?): Boolean {
        if (context == null) return false
        return try {
            Settings.canDrawOverlays(context)
        } catch (e: SecurityException) {
            Log.w(TAG, "Overlay permission check denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Overlay permission check invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Overlay permission check hit null: ${e.message}")
            false
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error checking overlay permission", t)
            false
        }
    }

    fun safeIsPostNotificationsGranted(context: Context?): Boolean {
        if (context == null) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return try {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission check denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Notification permission check invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Notification permission check hit null: ${e.message}")
            false
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error checking notification permission", t)
            false
        }
    }

    fun safeIsAccessibilityEnabledInSettings(
        context: Context?,
        serviceClass: Class<out AccessibilityService>
    ): Boolean {
        if (context == null) return false
        return try {
            val enabledValue = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expectedFull = ComponentName(context, serviceClass).flattenToString()
            val expectedShort = ComponentName(context, serviceClass).flattenToShortString()
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledValue)
            while (splitter.hasNext()) {
                val component = splitter.next()
                if (
                    component.equals(expectedFull, ignoreCase = true) ||
                    component.equals(expectedShort, ignoreCase = true)
                ) {
                    return true
                }
            }
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Accessibility setting read denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Accessibility setting read invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Accessibility setting read hit null: ${e.message}")
            false
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error checking accessibility setting", t)
            false
        }
    }

    fun safeAppContainer(context: Context?): AppContainer? {
        if (context == null) return null
        return try {
            (context.applicationContext as? PojavControlApp)?.containerOrNull()
        } catch (e: IllegalStateException) {
            Log.e(TAG, "AppContainer unavailable (IllegalStateException): ${e.message}")
            null
        } catch (e: NullPointerException) {
            Log.e(TAG, "AppContainer unavailable (NullPointerException): ${e.message}")
            null
        } catch (t: Throwable) {
            Log.e(TAG, "AppContainer unavailable", t)
            null
        }
    }
}
