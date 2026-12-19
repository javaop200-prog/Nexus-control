package com.example.util

import androidx.compose.ui.graphics.Color

object ColorUtils {

    fun parseArgbOrNull(hex: String): Color? {
        val cleaned = hex.trim().removePrefix("#")
        return when (cleaned.length) {
            8 -> cleaned.toLongOrNull(16)?.let { Color(it.toInt()) }
            6 -> cleaned.toLongOrNull(16)?.let { Color((0xFF000000L or it).toInt()) }
            else -> null
        }
    }

    fun parseArgbOrDefault(hex: String, fallback: Color): Color {
        return parseArgbOrNull(hex) ?: fallback
    }

    fun applyControlOpacity(color: Color, opacityPercent: Int): Color {
        val factor = (opacityPercent.coerceIn(0, 100) / 100f)
        return color.copy(alpha = (color.alpha * factor).coerceIn(0f, 1f))
    }

    fun isValidArgbHex(hex: String): Boolean = parseArgbOrNull(hex) != null
}
