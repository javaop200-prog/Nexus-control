package com.example.data

import com.example.model.ControlProfile
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.UUID

object ProfileJsonSerializer {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val profileAdapter = moshi.adapter(ControlProfile::class.java).indent("  ")

    fun toJson(profile: ControlProfile): String {
        val sanitized = profile.copy(controls = profile.controls.map(::sanitizeControl))
        return profileAdapter.toJson(sanitized)
    }

    /**
     * Parses BOTH native Pojav control profiles AND official PojavLauncher backup `.json` files
     * (`mControlDataList`, `mDrawerDataList`, `mJoystickDataList`).
     */
    fun fromJson(
        rawJson: String,
        suggestedName: String? = null,
        targetLandscapeWidthDp: Float = 850f,
        targetLandscapeHeightDp: Float = 393f,
        deviceDensity: Float = 2.75f
    ): Result<ControlProfile> {
        if (PojavLauncherJsonImporter.isPojavBackupJson(rawJson)) {
            return PojavLauncherJsonImporter.parse(
                rawJson = rawJson,
                suggestedName = suggestedName,
                targetLandscapeWidthDp = targetLandscapeWidthDp,
                targetLandscapeHeightDp = targetLandscapeHeightDp,
                deviceDensity = deviceDensity
            )
        }
        return runCatching {
            val parsed = profileAdapter.fromJson(rawJson)
                ?: throw IllegalArgumentException("Empty or invalid profile JSON")
            val fallbackName = suggestedName?.substringBeforeLast('.')?.trim().orEmpty()
            val sanitizedName = parsed.name.trim().ifEmpty { fallbackName.ifEmpty { "Imported Profile" } }
            val sanitizedId = parsed.id.trim().ifEmpty { UUID.randomUUID().toString() }
            parsed.copy(
                id = sanitizedId,
                name = sanitizedName,
                isBuiltIn = false,
                updatedAt = System.currentTimeMillis(),
                controls = parsed.controls.map(::sanitizeControl)
            )
        }
    }

    private fun sanitizeControl(control: com.example.model.OverlayControl): com.example.model.OverlayControl {
        val isSimultaneous = control.isSimultaneousMode()
        val resolvedMode = if (isSimultaneous) {
            com.example.model.MacroExecutionMode.SIMULTANEOUS
        } else {
            com.example.model.MacroExecutionMode.SEQUENTIAL
        }
        val clampedGlobalDelay = if (isSimultaneous) {
            0
        } else {
            control.macroDelayMs.coerceIn(0, com.example.model.OverlayControl.MAX_MACRO_DELAY_MS)
        }
        val legacySequentialWithoutGlobal = control.simultaneousMode == null && !isSimultaneous && clampedGlobalDelay == 0
        val clampedSlots = control.macroSlots
            .take(com.example.model.OverlayControl.MAX_MACRO_SLOTS)
            .mapIndexed { idx, slot ->
                val clampedSlotDelay = if (idx == 0) {
                    0
                } else {
                    slot.delayMs.coerceIn(0, com.example.model.OverlayControl.MAX_MACRO_DELAY_MS)
                }
                val preserveLegacyOverride = legacySequentialWithoutGlobal && idx > 0 && clampedSlotDelay > 0
                slot.copy(
                    delayMs = clampedSlotDelay,
                    useCustomDelay = if (idx == 0) false else (slot.useCustomDelay || preserveLegacyOverride)
                )
            }
        val clampedExtras = control.extraKeyCodes.take((com.example.model.OverlayControl.MAX_MACRO_SLOTS - 1).coerceAtLeast(0))
        return control.copy(
            macroSlots = clampedSlots,
            macroExecutionMode = resolvedMode,
            simultaneousMode = isSimultaneous,
            macroDelayMs = clampedGlobalDelay,
            extraKeyCodes = clampedExtras,
            children = control.children.map(::sanitizeControl)
        )
    }
}
