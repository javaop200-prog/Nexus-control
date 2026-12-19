package com.example.ui.hud

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.OverlayInputMode
import com.example.ui.theme.JetBrainsMonoFamily

/**
 * Pinned, non-draggable Compose Mode Cycle Button for in-app HUD Sandbox & editor overlays.
 * Matches the native floating Mode Cycle Button (`M-A`, `M-B`, `M-C`).
 */
@Composable
fun PinnedModeCycleButton(
    inputMode: OverlayInputMode,
    isCursorEnabled: Boolean,
    onTapCycle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor: Color
    val borderColor: Color
    val iconColor: Color
    val accentFill: Color
    val labelColor: Color

    when {
        !isCursorEnabled -> {
            bgColor = Color(0xD4161616)
            borderColor = Color(0x668E8E93)
            iconColor = Color(0xFF8E8E93)
            accentFill = Color(0xFF8E8E93)
            labelColor = Color(0xFF8E8E93)
        }
        inputMode == OverlayInputMode.MODE_A_NATIVE_MOUSE -> {
            bgColor = Color(0xF0222225)
            borderColor = Color(0xE6FFFFFF)
            iconColor = Color.White
            accentFill = Color(0xFFE5E5EA)
            labelColor = Color.White
        }
        inputMode == OverlayInputMode.MODE_B_TOUCH_DRAG -> {
            bgColor = Color(0xF015241F)
            borderColor = Color(0xFF00E5A3)
            iconColor = Color(0xFF00E5A3)
            accentFill = Color(0xFF66FFD1)
            labelColor = Color(0xFF00E5A3)
        }
        else -> {
            bgColor = Color(0xF21A2433)
            borderColor = Color(0xFF4DA6FF)
            iconColor = Color.White
            accentFill = Color(0xFF4DA6FF)
            labelColor = Color(0xFF7EC2FF)
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(1.8.dp, borderColor),
        shadowElevation = 6.dp,
        modifier = modifier
            .size(48.dp)
            .semantics {
                contentDescription = "Mode Cycle Button: ${inputMode.badgeLabel} (${inputMode.displayName})"
            }
            .testTag("mode_cycle_button")
            .clickable(onClick = onTapCycle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = size.width
                val h = size.height
                val cx = w * 0.5f
                val cy = h * 0.52f
                val strokeW = 1.8.dp.toPx()

                when (inputMode) {
                    OverlayInputMode.MODE_A_NATIVE_MOUSE -> {
                        val r = w * 0.25f
                        val tick = r * 0.6f
                        drawCircle(
                            color = iconColor,
                            radius = r,
                            center = Offset(cx, cy),
                            style = Stroke(width = strokeW)
                        )
                        drawLine(iconColor, Offset(cx - r - tick, cy), Offset(cx - r * 0.45f, cy), strokeW, StrokeCap.Round)
                        drawLine(iconColor, Offset(cx + r * 0.45f, cy), Offset(cx + r + tick, cy), strokeW, StrokeCap.Round)
                        drawLine(iconColor, Offset(cx, cy - r - tick), Offset(cx, cy - r * 0.45f), strokeW, StrokeCap.Round)
                        drawLine(iconColor, Offset(cx, cy + r * 0.45f), Offset(cx, cy + r + tick), strokeW, StrokeCap.Round)
                    }
                    OverlayInputMode.MODE_B_TOUCH_DRAG -> {
                        val r = w * 0.30f
                        drawArc(
                            color = iconColor,
                            startAngle = -200f,
                            sweepAngle = 230f,
                            useCenter = false,
                            topLeft = Offset(cx - r, cy - r),
                            size = Size(r * 2f, r * 2f),
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                        drawCircle(
                            color = accentFill,
                            radius = 2.2.dp.toPx(),
                            center = Offset(cx + r * 0.78f, cy + r * 0.25f)
                        )
                        drawCircle(
                            color = iconColor,
                            radius = 2.0.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = strokeW * 0.85f)
                        )
                    }
                    OverlayInputMode.MODE_C_VIRTUAL_MOUSE -> {
                        val sz = minOf(w, h) * 0.78f
                        val leftX = cx - sz * 0.36f
                        val topY = h * 0.14f
                        val path = Path().apply {
                            moveTo(leftX, topY)
                            lineTo(leftX, topY + sz * 0.92f)
                            lineTo(leftX + sz * 0.30f, topY + sz * 0.68f)
                            lineTo(leftX + sz * 0.50f, topY + sz * 1.00f)
                            lineTo(leftX + sz * 0.66f, topY + sz * 0.90f)
                            lineTo(leftX + sz * 0.46f, topY + sz * 0.60f)
                            lineTo(leftX + sz * 0.80f, topY + sz * 0.60f)
                            close()
                        }
                        drawPath(path = path, color = accentFill)
                        drawPath(
                            path = path,
                            color = iconColor,
                            style = Stroke(width = strokeW * 0.85f, join = StrokeJoin.Round)
                        )
                    }
                }
            }

            Text(
                text = inputMode.badgeLabel,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = labelColor,
                lineHeight = 10.sp
            )
        }
    }
}
