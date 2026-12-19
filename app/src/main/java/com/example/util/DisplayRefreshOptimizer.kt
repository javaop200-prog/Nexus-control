package com.example.util

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager

/**
 * Negotiates the highest supported display refresh rate (90Hz / 120Hz / 144Hz+)
 * and ensures hardware-accelerated rendering on Activity and overlay windows.
 */
object DisplayRefreshOptimizer {

    /**
     * Requests the highest refresh-rate [Display.Mode] matching the display's current
     * physical resolution on [activity]'s window and enforces GPU hardware acceleration.
     */
    fun applyHighRefreshRate(activity: Activity) {
        val window = activity.window ?: return
        window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)

        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activity.display }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching { activity.windowManager.defaultDisplay }.getOrNull()
        }
        val activeDisplay = display ?: resolveDefaultDisplay(activity) ?: return

        val attrs = window.attributes
        val bestMode = findHighestRefreshMode(activeDisplay)
        if (bestMode != null) {
            attrs.preferredDisplayModeId = bestMode.modeId
            attrs.preferredRefreshRate = bestMode.refreshRate
        } else {
            attrs.preferredRefreshRate = activeDisplay.refreshRate.coerceAtLeast(60f)
        }
        window.attributes = attrs
    }

    /**
     * Resolves the highest supported refresh rate (Hz) of the default display for
     * overlay window configuration and VSync frame pacing.
     */
    fun resolveMaxRefreshRateHz(context: Context): Float {
        val display = resolveDefaultDisplay(context) ?: return 60f
        val bestMode = findHighestRefreshMode(display)
        return (bestMode?.refreshRate ?: display.refreshRate).coerceAtLeast(60f)
    }

    /**
     * Configures an overlay [WindowManager.LayoutParams] for high-refresh-rate compositing
     * and GPU hardware acceleration without altering touch/focusability flags.
     */
    fun applyHighRefreshRateToOverlayParams(
        params: WindowManager.LayoutParams,
        maxRefreshRateHz: Float
    ) {
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (maxRefreshRateHz >= 60f) {
            params.preferredRefreshRate = maxRefreshRateHz
        }
    }

    private fun resolveDefaultDisplay(context: Context): Display? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        return runCatching { dm?.getDisplay(Display.DEFAULT_DISPLAY) }.getOrNull()
    }

    private fun findHighestRefreshMode(display: Display): Display.Mode? {
        return runCatching {
            val currentMode = display.mode ?: return@runCatching null
            val sameResModes = display.supportedModes.filter { mode ->
                mode.physicalWidth == currentMode.physicalWidth &&
                    mode.physicalHeight == currentMode.physicalHeight
            }
            sameResModes.maxByOrNull { it.refreshRate } ?: display.supportedModes.maxByOrNull { it.refreshRate }
        }.getOrNull()
    }
}
