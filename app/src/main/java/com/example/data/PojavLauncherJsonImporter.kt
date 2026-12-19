package com.example.data

import android.view.KeyEvent
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.DrawerOrientation
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.util.ExpressionEvaluator
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Full-compatibility importer for official PojavLauncher / MojoLauncher / Amethyst
 * control backup `.json` files (versions 2 through 8+).
 *
 * Accurately normalizes imported button positions, sizes, and dynamic expressions
 * (`${screen_width}`, `${screen_height}`, `screenWidth`, `screenHeight`, `dp`, `px`,
 * static pixel coordinates, and `scaledAt`) to the current device's landscape resolution
 * without overlapping or pushing controls off-screen.
 */
object PojavLauncherJsonImporter {

    private data class RectDp(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float
    ) {
        val right: Float get() = x + w
        val bottom: Float get() = y + h
    }

    private data class ParsedItem(
        val control: OverlayControl,
        val rawDynamicX: String?,
        val rawDynamicY: String?,
        val staticX: Float?,
        val staticY: Float?
    )

    fun isPojavBackupJson(rawJson: String): Boolean {
        val trimmed = rawJson.trimStart()
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("\"mControlDataList\"") ||
            trimmed.contains("\"mDrawerDataList\"") ||
            trimmed.contains("\"mJoystickDataList\"") ||
            trimmed.contains("\"scaledAt\"")
    }

    fun parse(
        rawJson: String,
        suggestedName: String? = null,
        targetLandscapeWidthDp: Float = 850f,
        targetLandscapeHeightDp: Float = 393f,
        deviceDensity: Float = 2.75f
    ): Result<ControlProfile> = runCatching {
        val root = JSONObject(rawJson)
        val version = root.optInt("version", 3)
        val density = deviceDensity.coerceIn(1.0f, 4.5f)
        // Always normalize Pojav layouts against the device's landscape play dimensions
        val landW = max(targetLandscapeWidthDp, targetLandscapeHeightDp).coerceIn(480f, 1600f)
        val landH = min(targetLandscapeWidthDp, targetLandscapeHeightDp).coerceIn(280f, 1000f)

        val scaledAt = root.optDouble("scaledAt", 100.0).toFloat().let {
            if (it in 20f..300f) it else 100f
        }
        val preferredScale = (scaledAt / 100f).coerceIn(0.4f, 2.0f)

        // Auto-detect whether button sizes were exported in raw pixels instead of dp
        val rawSizeDivisor = detectDimensionDivisor(root, density)

        val parsedItems = mutableListOf<ParsedItem>()

        // 1. Standard buttons: mControlDataList
        root.optJSONArray("mControlDataList")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseButtonControl(obj, rawSizeDivisor)?.let { parsedItems.add(it) }
            }
        }

        // 2. Collapsible Drawers: mDrawerDataList
        root.optJSONArray("mDrawerDataList")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseDrawerControl(obj, rawSizeDivisor)?.let { parsedItems.add(it) }
            }
        }

        // 3. Virtual Joysticks: mJoystickDataList
        root.optJSONArray("mJoystickDataList")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseJoystickControl(obj, rawSizeDivisor)?.let { parsedItems.add(it) }
            }
        }

        if (parsedItems.isEmpty()) {
            throw IllegalArgumentException("No PojavLauncher controls found in JSON")
        }

        // Normalize coordinates, dynamic formulas, screen bounds, and collisions for landscape
        val normalizedControls = normalizeLayoutForLandscape(
            items = parsedItems,
            root = root,
            landW = landW,
            landH = landH,
            density = density,
            preferredScale = preferredScale
        )

        val profileName = cleanProfileName(
            root.optString("name", "").ifBlank { suggestedName.orEmpty() }
        )
        ControlProfile(
            id = UUID.randomUUID().toString(),
            name = profileName,
            description = "Imported PojavLauncher layout (v$version • ${normalizedControls.size} controls)",
            isBuiltIn = false,
            schemaVersion = 1,
            updatedAt = System.currentTimeMillis(),
            controls = normalizedControls
        )
    }

    /**
     * Detects if a PojavLauncher JSON exported raw pixel button dimensions (e.g. 140..220px
     * instead of standard 40..72dp). Keeps standard dp dimensions untouched — never inflates
     * shrunk `scaledAt < 100` layouts into overlapping blobs.
     */
    private fun detectDimensionDivisor(root: JSONObject, deviceDensity: Float): Float {
        val buttonWidths = mutableListOf<Float>()
        root.optJSONArray("mControlDataList")?.let { arr ->
            for (i in 0 until arr.length()) {
                val w = arr.optJSONObject(i)?.optDouble("width", Double.NaN) ?: continue
                if (w.isFinite() && w > 5.0) buttonWidths.add(w.toFloat())
            }
        }
        if (buttonWidths.isEmpty()) return 1f
        buttonWidths.sort()
        val median = buttonWidths[buttonWidths.size / 2]
        return when {
            median > 110f -> deviceDensity.coerceIn(2.0f, 3.5f)
            else -> 1f
        }
    }

    private fun parseButtonControl(obj: JSONObject, dimDivisor: Float): ParsedItem? {
        val name = obj.optString("name", "").trim().ifEmpty { "Key" }
        val widthDp = resolveDimensionDp(obj.optDouble("width", 52.0), dimDivisor, 52f)
        val heightDp = resolveDimensionDp(obj.optDouble("height", 52.0), dimDivisor, 52f)

        val rawDynX = readDynamicExpr(obj, "dynamicX")
        val rawDynY = readDynamicExpr(obj, "dynamicY")
        val staticX = readStaticNumber(obj, "x")
        val staticY = readStaticNumber(obj, "y")

        val xExpr = rawDynX ?: staticX?.let { formatNum(it) } ?: "40"
        val yExpr = rawDynY ?: staticY?.let { formatNum(it) } ?: "40"

        val mappedKeys = parseKeycodesArray(obj.optJSONArray("keycodes"), name)
            .take(OverlayControl.MAX_MACRO_SLOTS)
        val primaryKey = mappedKeys.firstOrNull() ?: inferKeyFromLabel(name)
        val extraKeys = if (mappedKeys.size > 1) mappedKeys.drop(1) else emptyList()
        val isMultiSlotMacro = mappedKeys.size > 1
        val macroSlots = if (isMultiSlotMacro) {
            mappedKeys.map { MacroSlot(keyCode = it, delayMs = 0) }
        } else {
            emptyList()
        }

        val opacityPct = parseOpacityPercent(obj.optDouble("opacity", 0.85))
        val bgHex = parseColorToArgbHex(obj, "bgColor", "#4D000000")
        val strokeHex = parseColorToArgbHex(obj, "strokeColor", "#FFFFFFFF")
        val cornerRadiusDp = parseCornerRadiusDp(obj.optDouble("cornerRadius", 12.0), widthDp, heightDp)

        val control = OverlayControl(
            id = UUID.randomUUID().toString(),
            type = if (isMultiSlotMacro) ControlType.MACRO else ControlType.BUTTON,
            name = name,
            keyCode = primaryKey,
            extraKeyCodes = extraKeys,
            macroSlots = macroSlots,
            macroExecutionMode = MacroExecutionMode.SIMULTANEOUS,
            simultaneousMode = true,
            macroDelayMs = 0,
            xExpression = xExpr,
            yExpression = yExpr,
            widthDp = widthDp,
            heightDp = heightDp,
            opacity = opacityPct,
            bgArgb = bgHex,
            strokeArgb = strokeHex,
            swipeable = obj.optBoolean("isSwipeable", false),
            isToggle = obj.optBoolean("isToggle", false),
            cornerRadiusDp = cornerRadiusDp
        )
        return ParsedItem(control, rawDynX, rawDynY, staticX, staticY)
    }

    private fun parseDrawerControl(obj: JSONObject, dimDivisor: Float): ParsedItem? {
        val props = obj.optJSONObject("properties") ?: obj
        val name = props.optString("name", "").trim().ifEmpty { "Drawer" }
        val widthDp = resolveDimensionDp(props.optDouble("width", 62.0), dimDivisor, 62f)
        val heightDp = resolveDimensionDp(props.optDouble("height", 44.0), dimDivisor, 44f)

        val rawDynX = readDynamicExpr(props, "dynamicX")
        val rawDynY = readDynamicExpr(props, "dynamicY")
        val staticX = readStaticNumber(props, "x")
        val staticY = readStaticNumber(props, "y")

        val xExpr = rawDynX ?: staticX?.let { formatNum(it) } ?: "\$screen_width - \$width - 36"
        val yExpr = rawDynY ?: staticY?.let { formatNum(it) } ?: "72"

        val opacityPct = parseOpacityPercent(props.optDouble("opacity", 0.90))
        val bgHex = parseColorToArgbHex(props, "bgColor", "#59000000")
        val strokeHex = parseColorToArgbHex(props, "strokeColor", "#FF00E5C3")
        val cornerRadiusDp = parseCornerRadiusDp(props.optDouble("cornerRadius", 10.0), widthDp, heightDp)

        val orientationRaw = obj.optString("orientation", "DOWN").uppercase(Locale.US)
        val orientation = when (orientationRaw) {
            "LEFT", "RIGHT", "HORIZONTAL" -> DrawerOrientation.HORIZONTAL
            else -> DrawerOrientation.VERTICAL
        }

        val children = mutableListOf<OverlayControl>()
        val childArray = obj.optJSONArray("buttonProperties")
            ?: obj.optJSONArray("children")
        if (childArray != null) {
            for (i in 0 until childArray.length()) {
                val childObj = childArray.optJSONObject(i) ?: continue
                parseButtonControl(childObj, dimDivisor)?.control?.let { child ->
                    children.add(
                        child.copy(
                            widthDp = child.widthDp.coerceIn(32f, 200f),
                            heightDp = child.heightDp.coerceIn(28f, 160f)
                        )
                    )
                }
            }
        }

        val control = OverlayControl(
            id = UUID.randomUUID().toString(),
            type = ControlType.DRAWER,
            name = name,
            keyCode = KeyEvent.KEYCODE_F1,
            xExpression = xExpr,
            yExpression = yExpr,
            widthDp = widthDp,
            heightDp = heightDp,
            opacity = opacityPct,
            bgArgb = bgHex,
            strokeArgb = strokeHex,
            cornerRadiusDp = cornerRadiusDp,
            drawerOrientation = orientation,
            children = children
        )
        return ParsedItem(control, rawDynX, rawDynY, staticX, staticY)
    }

    private fun parseJoystickControl(obj: JSONObject, dimDivisor: Float): ParsedItem {
        val name = obj.optString("name", "").trim().ifEmpty { "WASD" }
        val widthDp = resolveDimensionDp(obj.optDouble("width", 120.0), dimDivisor, 120f)
        val heightDp = resolveDimensionDp(obj.optDouble("height", widthDp.toDouble()), dimDivisor, widthDp)
        val span = ((widthDp + heightDp) * 0.5f).coerceIn(76f, 210f)

        val rawDynX = readDynamicExpr(obj, "dynamicX")
        val rawDynY = readDynamicExpr(obj, "dynamicY")
        val staticX = readStaticNumber(obj, "x")
        val staticY = readStaticNumber(obj, "y")

        val xExpr = rawDynX ?: staticX?.let { formatNum(it) } ?: "36"
        val yExpr = rawDynY ?: staticY?.let { formatNum(it) } ?: "\$screen_height - \$height - 40"

        val opacityPct = parseOpacityPercent(obj.optDouble("opacity", 0.85))
        val bgHex = parseColorToArgbHex(obj, "bgColor", "#4D1E3A5F")
        val strokeHex = parseColorToArgbHex(obj, "strokeColor", "#CC38BDF8")
        val autoSprint = obj.optBoolean("forwardLock", true)

        val control = OverlayControl(
            id = UUID.randomUUID().toString(),
            type = ControlType.JOYSTICK,
            name = name,
            keyCode = KeyEvent.KEYCODE_W,
            xExpression = xExpr,
            yExpression = yExpr,
            widthDp = span,
            heightDp = span,
            opacity = opacityPct,
            bgArgb = bgHex,
            strokeArgb = strokeHex,
            autoSprint = autoSprint,
            sprintKeyCode = KeyEvent.KEYCODE_CTRL_LEFT
        )
        return ParsedItem(control, rawDynX, rawDynY, staticX, staticY)
    }

    // ==================== LANDSCAPE POSITIONING & ANTI-OVERLAP ENGINE ====================

    private fun normalizeLayoutForLandscape(
        items: List<ParsedItem>,
        root: JSONObject,
        landW: Float,
        landH: Float,
        density: Float,
        preferredScale: Float
    ): List<OverlayControl> {
        // 1. Inspect pure numeric / static coordinates to detect source pixel canvases
        val jsonSrcW = readOptionalPositive(root, "mScreenWidth", "screenWidth", "displayWidth")
        val jsonSrcH = readOptionalPositive(root, "mScreenHeight", "screenHeight", "displayHeight")

        var maxStaticRight = 0f
        var maxStaticBottom = 0f
        var staticCount = 0

        items.forEach { item ->
            val xStatic = extractPureNumber(item.rawDynamicX) ?: item.staticX
            val yStatic = extractPureNumber(item.rawDynamicY) ?: item.staticY
            if (xStatic != null) {
                maxStaticRight = max(maxStaticRight, xStatic + item.control.widthDp)
                staticCount++
            }
            if (yStatic != null) {
                maxStaticBottom = max(maxStaticBottom, yStatic + item.control.heightDp)
            }
        }

        val staticExceedsX = maxStaticRight > landW * 1.04f
        val staticExceedsY = maxStaticBottom > landH * 1.04f
        val sourceStaticW = when {
            jsonSrcW != null && jsonSrcW > landW * 1.04f -> jsonSrcW
            staticExceedsX -> maxStaticRight.coerceAtLeast(landW)
            else -> landW
        }
        val sourceStaticH = when {
            jsonSrcH != null && jsonSrcH > landH * 1.04f -> jsonSrcH
            staticExceedsY -> maxStaticBottom.coerceAtLeast(landH)
            else -> landH
        }
        val rescaleStaticCoords = staticCount > 0 && (staticExceedsX || staticExceedsY)

        // 2. Resolve each control's X and Y expressions cleanly onto the landscape viewport
        val resolved = items.map { item ->
            val ctrl = item.control
            val maxX = (landW - ctrl.widthDp).coerceAtLeast(0f)
            val maxY = (landH - ctrl.heightDp).coerceAtLeast(0f)

            val (xExpr, xVal) = resolveAxisForLandscape(
                rawExpr = item.rawDynamicX,
                staticVal = item.staticX,
                controlSpanDp = ctrl.widthDp,
                otherControlSpanDp = ctrl.heightDp,
                isXAxis = true,
                landW = landW,
                landH = landH,
                density = density,
                preferredScale = preferredScale,
                rescaleStatic = rescaleStaticCoords,
                sourceStaticSpan = sourceStaticW
            )
            val (yExpr, yVal) = resolveAxisForLandscape(
                rawExpr = item.rawDynamicY,
                staticVal = item.staticY,
                controlSpanDp = ctrl.heightDp,
                otherControlSpanDp = ctrl.widthDp,
                isXAxis = false,
                landW = landW,
                landH = landH,
                density = density,
                preferredScale = preferredScale,
                rescaleStatic = rescaleStaticCoords,
                sourceStaticSpan = sourceStaticH
            )

            Pair(
                ctrl.copy(xExpression = xExpr, yExpression = yExpr),
                RectDp(xVal.coerceIn(0f, maxX), yVal.coerceIn(0f, maxY), ctrl.widthDp, ctrl.heightDp)
            )
        }.toMutableList()

        // 3. If buttons are crowded on this screen size, gently apply uniform shrink (never grow)
        val initialOverlaps = countSevereOverlaps(resolved.map { it.second })
        if (initialOverlaps >= 2) {
            val bestScale = listOf(0.88f, 0.78f, 0.70f).firstOrNull { scale ->
                val testRects = resolved.map { (ctrl, _) ->
                    val sw = scaledSpan(ctrl, ctrl.widthDp, scale)
                    val sh = scaledSpan(ctrl, ctrl.heightDp, scale)
                    evaluateRectDp(ctrl.copy(widthDp = sw, heightDp = sh), landW, landH, density, preferredScale)
                }
                countSevereOverlaps(testRects) < initialOverlaps
            }
            if (bestScale != null) {
                for (i in resolved.indices) {
                    val ctrl = resolved[i].first
                    val sw = scaledSpan(ctrl, ctrl.widthDp, bestScale)
                    val sh = scaledSpan(ctrl, ctrl.heightDp, bestScale)
                    val scaledCtrl = ctrl.copy(
                        widthDp = sw,
                        heightDp = sh,
                        cornerRadiusDp = min(ctrl.cornerRadiusDp, min(sw, sh) * 0.5f)
                    )
                    val rect = evaluateRectDp(scaledCtrl, landW, landH, density, preferredScale)
                    resolved[i] = Pair(scaledCtrl, rect)
                }
            }
        }

        // 4. Separate any remaining severely overlapping controls (>38% area intersection)
        //    so no buttons are hidden underneath each other after import.
        val placedRects = mutableListOf<RectDp>()
        val finalControls = mutableListOf<OverlayControl>()

        for ((ctrl, rect) in resolved) {
            val hasCollision = placedRects.any { overlapRatio(it, rect) > 0.38f }
            if (!hasCollision) {
                placedRects.add(rect)
                finalControls.add(ctrl)
            } else {
                val safeRect = findNearestNonOverlappingSlot(rect, placedRects, landW, landH)
                placedRects.add(safeRect)
                val newXExpr = ExpressionEvaluator.toResponsiveExpression(
                    posDp = safeRect.x,
                    screenSpanDp = landW,
                    controlSpanDp = ctrl.widthDp,
                    screenVar = "\$screen_width",
                    sizeVar = "\$width"
                )
                val newYExpr = ExpressionEvaluator.toResponsiveExpression(
                    posDp = safeRect.y,
                    screenSpanDp = landH,
                    controlSpanDp = ctrl.heightDp,
                    screenVar = "\$screen_height",
                    sizeVar = "\$height"
                )
                finalControls.add(ctrl.copy(xExpression = newXExpr, yExpression = newYExpr))
            }
        }

        return finalControls
    }

    private fun resolveAxisForLandscape(
        rawExpr: String?,
        staticVal: Float?,
        controlSpanDp: Float,
        otherControlSpanDp: Float,
        isXAxis: Boolean,
        landW: Float,
        landH: Float,
        density: Float,
        preferredScale: Float,
        rescaleStatic: Boolean,
        sourceStaticSpan: Float
    ): Pair<String, Float> {
        val screenSpan = if (isXAxis) landW else landH
        val maxPos = (screenSpan - controlSpanDp).coerceAtLeast(0f)
        val screenVar = if (isXAxis) "\$screen_width" else "\$screen_height"
        val sizeVar = if (isXAxis) "\$width" else "\$height"

        val normalizedExpr = rawExpr?.takeIf { it.isNotBlank() }?.let {
            ExpressionEvaluator.normalizePojavExpression(it, "")
        }

        // Case A: Pure static numeric coordinate (either static x/y or numeric-only dynamicX/Y)
        val pureNum = extractPureNumber(normalizedExpr) ?: if (normalizedExpr.isNullOrBlank()) staticVal else null
        if (pureNum != null) {
            val mappedDp = when {
                rescaleStatic && sourceStaticSpan > 1f -> {
                    val ratio = (pureNum / sourceStaticSpan).coerceIn(0f, 1f)
                    (ratio * screenSpan).coerceIn(0f, maxPos)
                }
                pureNum > maxPos + 4f && pureNum <= screenSpan * density + 32f -> {
                    // Single pixel-authored coordinate on a mixed layout
                    (pureNum / density).coerceIn(0f, maxPos)
                }
                else -> pureNum.coerceIn(0f, maxPos)
            }
            val responsive = ExpressionEvaluator.toResponsiveExpression(
                posDp = mappedDp,
                screenSpanDp = screenSpan,
                controlSpanDp = controlSpanDp,
                screenVar = screenVar,
                sizeVar = sizeVar
            )
            return Pair(responsive, mappedDp)
        }

        // Case B: Dynamic formula expression (contains variables like $screen_width / $screen_height)
        if (!normalizedExpr.isNullOrBlank()) {
            val dpCtx = ExpressionEvaluator.Context(
                screenWidthDp = landW,
                screenHeightDp = landH,
                controlWidthDp = if (isXAxis) controlSpanDp else otherControlSpanDp,
                controlHeightDp = if (isXAxis) otherControlSpanDp else controlSpanDp,
                marginDp = 2f,
                preferredScale = preferredScale,
                density = density
            )
            val dpResult = ExpressionEvaluator.evaluate(normalizedExpr, dpCtx).getOrNull()

            // Also test evaluating in Pojav pixel-space (e.g. "${screen_height} - 420")
            val pxCtx = ExpressionEvaluator.Context(
                screenWidthDp = landW * density,
                screenHeightDp = landH * density,
                controlWidthDp = (if (isXAxis) controlSpanDp else otherControlSpanDp) * density,
                controlHeightDp = (if (isXAxis) otherControlSpanDp else controlSpanDp) * density,
                marginDp = 2f * density,
                preferredScale = preferredScale,
                density = 1f
            )
            val pxResultDp = ExpressionEvaluator.evaluate(normalizedExpr, pxCtx).getOrNull()?.div(density)

            val dpInBounds = dpResult != null && dpResult >= -4f && dpResult <= maxPos + 4f
            val pxInBounds = pxResultDp != null && pxResultDp >= -4f && pxResultDp <= maxPos + 4f

            return when {
                // If dp formula evaluates cleanly inside the landscape screen, preserve the formula!
                dpInBounds && dpResult != null -> {
                    // Check if formula contained a large pixel literal (e.g. > 240 on height axis)
                    // that shifted it away from intended edge while pxResultDp is also in-bounds
                    val hasLargeLiteral = containsLargePixelLiteral(normalizedExpr, screenSpan)
                    if (hasLargeLiteral && pxInBounds && pxResultDp != null && abs(pxResultDp - dpResult) > 36f) {
                        val clamped = pxResultDp.coerceIn(0f, maxPos)
                        Pair(
                            ExpressionEvaluator.toResponsiveExpression(clamped, screenSpan, controlSpanDp, screenVar, sizeVar),
                            clamped
                        )
                    } else {
                        Pair(normalizedExpr, dpResult.coerceIn(0f, maxPos))
                    }
                }
                // Formula evaluated out of bounds in dp, but cleanly in pixel space -> convert to responsive dp!
                pxInBounds && pxResultDp != null -> {
                    val clamped = pxResultDp.coerceIn(0f, maxPos)
                    Pair(
                        ExpressionEvaluator.toResponsiveExpression(clamped, screenSpan, controlSpanDp, screenVar, sizeVar),
                        clamped
                    )
                }
                // Formula evaluated out of bounds in both -> clamp best available result cleanly
                dpResult != null -> {
                    val chosen = if (pxResultDp != null &&
                        outOfBoundsDistance(pxResultDp, maxPos) < outOfBoundsDistance(dpResult, maxPos)
                    ) pxResultDp else dpResult
                    val clamped = chosen.coerceIn(0f, maxPos)
                    Pair(
                        ExpressionEvaluator.toResponsiveExpression(clamped, screenSpan, controlSpanDp, screenVar, sizeVar),
                        clamped
                    )
                }
                else -> {
                    val fallback = (screenSpan * 0.15f).coerceIn(0f, maxPos)
                    Pair(formatNum(fallback), fallback)
                }
            }
        }

        val fallback = (screenSpan * 0.12f).coerceIn(0f, maxPos)
        return Pair(formatNum(fallback), fallback)
    }

    private fun evaluateRectDp(
        ctrl: OverlayControl,
        landW: Float,
        landH: Float,
        density: Float,
        preferredScale: Float
    ): RectDp {
        val ctx = ExpressionEvaluator.Context(
            screenWidthDp = landW,
            screenHeightDp = landH,
            controlWidthDp = ctrl.widthDp,
            controlHeightDp = ctrl.heightDp,
            marginDp = 2f,
            preferredScale = preferredScale,
            density = density
        )
        val x = ExpressionEvaluator.evaluateOrDefault(ctrl.xExpression, ctx, 40f)
            .coerceIn(0f, (landW - ctrl.widthDp).coerceAtLeast(0f))
        val y = ExpressionEvaluator.evaluateOrDefault(ctrl.yExpression, ctx, 40f)
            .coerceIn(0f, (landH - ctrl.heightDp).coerceAtLeast(0f))
        return RectDp(x, y, ctrl.widthDp, ctrl.heightDp)
    }

    private fun scaledSpan(ctrl: OverlayControl, originalDp: Float, scale: Float): Float {
        val minSpan = if (ctrl.type == ControlType.JOYSTICK) 76f else 34f
        return round((originalDp * scale).coerceAtLeast(minSpan))
    }

    private fun overlapRatio(a: RectDp, b: RectDp): Float {
        val ix = min(a.right, b.right) - max(a.x, b.x)
        val iy = min(a.bottom, b.bottom) - max(a.y, b.y)
        if (ix <= 0f || iy <= 0f) return 0f
        val interArea = ix * iy
        val minArea = min(a.w * a.h, b.w * b.h).coerceAtLeast(1f)
        return interArea / minArea
    }

    private fun countSevereOverlaps(rects: List<RectDp>): Int {
        var count = 0
        for (i in rects.indices) {
            for (j in i + 1 until rects.size) {
                if (overlapRatio(rects[i], rects[j]) > 0.38f) count++
            }
        }
        return count
    }

    private fun findNearestNonOverlappingSlot(
        origin: RectDp,
        placed: List<RectDp>,
        landW: Float,
        landH: Float
    ): RectDp {
        val maxX = (landW - origin.w - 4f).coerceAtLeast(0f)
        val maxY = (landH - origin.h - 4f).coerceAtLeast(0f)
        val stepX = (origin.w * 0.55f).coerceAtLeast(16f)
        val stepY = (origin.h * 0.55f).coerceAtLeast(16f)

        var bestCandidate = origin
        var bestOverlap = placed.maxOfOrNull { overlapRatio(it, origin) } ?: 0f

        for (ring in 1..10) {
            for (dx in -ring..ring) {
                for (dy in -ring..ring) {
                    if (abs(dx) != ring && abs(dy) != ring) continue
                    val cx = (origin.x + dx * stepX).coerceIn(4f, maxX)
                    val cy = (origin.y + dy * stepY).coerceIn(4f, maxY)
                    val cand = RectDp(cx, cy, origin.w, origin.h)
                    val worst = placed.maxOfOrNull { overlapRatio(it, cand) } ?: 0f
                    if (worst <= 0.12f) return cand
                    if (worst < bestOverlap) {
                        bestOverlap = worst
                        bestCandidate = cand
                    }
                }
            }
        }
        return bestCandidate
    }

    private fun outOfBoundsDistance(value: Float, maxPos: Float): Float {
        return when {
            value < 0f -> -value
            value > maxPos -> value - maxPos
            else -> 0f
        }
    }

    private fun containsLargePixelLiteral(expr: String, screenSpanDp: Float): Boolean {
        val threshold = screenSpanDp * 0.65f
        val matches = Regex("(?<![a-zA-Z_\\$])\\d+(?:\\.\\d+)?").findAll(expr)
        for (m in matches) {
            val v = m.value.toFloatOrNull() ?: continue
            if (v > threshold) return true
        }
        return false
    }

    private fun extractPureNumber(expr: String?): Float? {
        if (expr.isNullOrBlank()) return null
        val cleaned = expr.trim().removeSuffix("dp").removeSuffix("px").trim()
        return cleaned.toFloatOrNull()
    }

    private fun readDynamicExpr(obj: JSONObject, key: String): String? {
        val raw = obj.optString(key, "").trim()
        if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) return null
        return ExpressionEvaluator.normalizePojavExpression(raw, "")
    }

    private fun readStaticNumber(obj: JSONObject, key: String): Float? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.optDouble(key, Double.NaN)
        return if (v.isFinite()) v.toFloat() else null
    }

    private fun readOptionalPositive(obj: JSONObject, vararg keys: String): Float? {
        for (k in keys) {
            if (obj.has(k) && !obj.isNull(k)) {
                val v = obj.optDouble(k, Double.NaN)
                if (v.isFinite() && v > 100.0) return v.toFloat()
            }
        }
        return null
    }

    private fun resolveDimensionDp(raw: Double, dimDivisor: Float, fallback: Float): Float {
        if (!raw.isFinite() || raw <= 1.0) return fallback
        return round((raw.toFloat() / dimDivisor).coerceIn(28f, 260f))
    }

    private fun formatNum(v: Float): String {
        val r = round(v * 10f) / 10f
        return if (abs(r - r.toInt()) < 0.05f) r.toInt().toString() else String.format(Locale.US, "%.1f", r)
    }

    private fun parseOpacityPercent(raw: Double): Int {
        if (!raw.isFinite()) return 85
        return if (raw <= 1.0) {
            (raw * 100.0).roundToInt().coerceIn(5, 100)
        } else {
            raw.roundToInt().coerceIn(5, 100)
        }
    }

    private fun parseColorToArgbHex(obj: JSONObject, key: String, fallback: String): String {
        if (!obj.has(key) || obj.isNull(key)) return fallback
        val rawVal = obj.opt(key) ?: return fallback
        return when (rawVal) {
            is Number -> {
                val argb = rawVal.toInt()
                if (argb == 0) fallback else String.format(Locale.US, "#%08X", argb)
            }
            is String -> {
                val trimmed = rawVal.trim()
                if (trimmed.startsWith("#") && (trimmed.length == 7 || trimmed.length == 9)) {
                    trimmed.uppercase(Locale.US)
                } else {
                    trimmed.toLongOrNull()?.toInt()?.let { String.format(Locale.US, "#%08X", it) } ?: fallback
                }
            }
            else -> fallback
        }
    }

    private fun parseCornerRadiusDp(raw: Double, widthDp: Float, heightDp: Float): Float {
        if (!raw.isFinite() || raw <= 0.0) return 8f
        val v = raw.toFloat()
        // PojavLauncher stores cornerRadius as 0..100 percentage of half the shortest edge
        val maxRadius = min(widthDp, heightDp) * 0.5f
        return ((v.coerceIn(0f, 100f) / 100f) * maxRadius).coerceIn(2f, maxRadius)
    }

    private fun parseKeycodesArray(arr: JSONArray?, buttonName: String): List<Int> {
        if (arr == null) return emptyList()
        val result = mutableListOf<Int>()
        for (i in 0 until arr.length()) {
            val raw = arr.optInt(i, 0)
            if (raw == 0) continue
            val mapped = mapPojavKeycode(raw, buttonName)
            if (mapped != MouseKeyCodes.KEY_NONE && mapped !in result) {
                result.add(mapped)
            }
        }
        return result
    }

    /**
     * Maps PojavLauncher special button constants & GLFW keycodes into Android KeyEvent /
     * MouseKeyCodes values.
     */
    fun mapPojavKeycode(pojavCode: Int, buttonName: String = ""): Int {
        val upper = buttonName.uppercase(Locale.US)

        // PojavLauncher SPECIALBTN negative constants
        if (pojavCode < 0) {
            val isPrimaryAttackLabel = upper == "PRI" || upper == "LMB" || upper == "LB" || upper == "ATK" ||
                upper.contains("ATTACK") || upper.contains("LEFT") ||
                upper.contains("HIT") || upper.contains("MINE") || upper.contains("BREAK")
            val isSecondaryUseLabel = upper == "SEC" || upper == "RMB" || upper == "RB" || upper == "USE" ||
                upper.contains("PLACE") || upper.contains("RIGHT")
            val isVirtualMouseLabel = upper == "MOUSE" || upper.contains("CURSOR") ||
                upper.contains("POINTER") || upper.contains("VIRT")

            return when (pojavCode) {
                // Official PojavLauncher Android ControlData constants:
                // -1 KEYBOARD, -2 TOGGLECTRL, -3 VIRTUALMOUSE (or MOUSEPRI in v3/fork layouts),
                // -4 MOUSEPRI (or MOUSESEC in forks), -5 MOUSESEC (or VIRTUALMOUSE), -6 MOUSEMID, -7 SCROLLUP, -8 SCROLLDOWN
                -4 -> when {
                    isSecondaryUseLabel && !isPrimaryAttackLabel -> MouseKeyCodes.MOUSE_RMB
                    else -> MouseKeyCodes.MOUSE_LMB
                }
                -5 -> when {
                    isVirtualMouseLabel && !isSecondaryUseLabel -> MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR
                    isPrimaryAttackLabel && !isSecondaryUseLabel -> MouseKeyCodes.MOUSE_LMB
                    else -> MouseKeyCodes.MOUSE_RMB
                }
                -6 -> MouseKeyCodes.MOUSE_MMB
                -7 -> MouseKeyCodes.MOUSE_SCROLL_UP
                -8 -> MouseKeyCodes.MOUSE_SCROLL_DOWN
                // Handle legacy / iOS / custom fork negative numbering gracefully using label hints
                -1 -> when {
                    isPrimaryAttackLabel -> MouseKeyCodes.MOUSE_LMB
                    else -> MouseKeyCodes.KEY_NONE
                }
                -2 -> when {
                    isPrimaryAttackLabel -> MouseKeyCodes.MOUSE_LMB
                    upper.contains("MID") || upper.contains("MMB") -> MouseKeyCodes.MOUSE_MMB
                    else -> MouseKeyCodes.KEY_NONE
                }
                -3 -> when {
                    isPrimaryAttackLabel -> MouseKeyCodes.MOUSE_LMB
                    isSecondaryUseLabel -> MouseKeyCodes.MOUSE_RMB
                    else -> MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR
                }
                else -> MouseKeyCodes.KEY_NONE
            }
        }

        // Standard GLFW keycodes used by PojavLauncher (LwjglGlfwKeycode.java)
        return when (pojavCode) {
            // Printable ASCII range (A-Z, 0-9, Space, punctuation)
            32 -> KeyEvent.KEYCODE_SPACE
            39 -> KeyEvent.KEYCODE_APOSTROPHE
            44 -> KeyEvent.KEYCODE_COMMA
            45 -> KeyEvent.KEYCODE_MINUS
            46 -> KeyEvent.KEYCODE_PERIOD
            47 -> KeyEvent.KEYCODE_SLASH
            in 48..57 -> KeyEvent.KEYCODE_0 + (pojavCode - 48)
            59 -> KeyEvent.KEYCODE_SEMICOLON
            61 -> KeyEvent.KEYCODE_EQUALS
            in 65..90 -> KeyEvent.KEYCODE_A + (pojavCode - 65)
            91 -> KeyEvent.KEYCODE_LEFT_BRACKET
            92 -> KeyEvent.KEYCODE_BACKSLASH
            93 -> KeyEvent.KEYCODE_RIGHT_BRACKET
            96 -> KeyEvent.KEYCODE_GRAVE

            // GLFW control & navigation keys
            256 -> KeyEvent.KEYCODE_ESCAPE
            257 -> KeyEvent.KEYCODE_ENTER
            258 -> KeyEvent.KEYCODE_TAB
            259 -> KeyEvent.KEYCODE_DEL
            260 -> KeyEvent.KEYCODE_INSERT
            261 -> KeyEvent.KEYCODE_FORWARD_DEL
            262 -> KeyEvent.KEYCODE_DPAD_RIGHT
            263 -> KeyEvent.KEYCODE_DPAD_LEFT
            264 -> KeyEvent.KEYCODE_DPAD_DOWN
            265 -> KeyEvent.KEYCODE_DPAD_UP
            266 -> KeyEvent.KEYCODE_PAGE_UP
            267 -> KeyEvent.KEYCODE_PAGE_DOWN
            268 -> KeyEvent.KEYCODE_MOVE_HOME
            269 -> KeyEvent.KEYCODE_MOVE_END
            280 -> KeyEvent.KEYCODE_CAPS_LOCK
            281 -> KeyEvent.KEYCODE_SCROLL_LOCK
            282 -> KeyEvent.KEYCODE_NUM_LOCK
            283 -> KeyEvent.KEYCODE_SYSRQ
            284 -> KeyEvent.KEYCODE_BREAK

            // Function keys F1-F12 (GLFW 290..301)
            in 290..301 -> KeyEvent.KEYCODE_F1 + (pojavCode - 290)

            // Numpad (GLFW 320..335)
            in 320..329 -> KeyEvent.KEYCODE_NUMPAD_0 + (pojavCode - 320)
            330 -> KeyEvent.KEYCODE_NUMPAD_DOT
            331 -> KeyEvent.KEYCODE_NUMPAD_DIVIDE
            332 -> KeyEvent.KEYCODE_NUMPAD_MULTIPLY
            333 -> KeyEvent.KEYCODE_NUMPAD_SUBTRACT
            334 -> KeyEvent.KEYCODE_NUMPAD_ADD
            335 -> KeyEvent.KEYCODE_NUMPAD_ENTER
            336 -> KeyEvent.KEYCODE_NUMPAD_EQUALS

            // Modifiers (GLFW 340..346)
            340 -> KeyEvent.KEYCODE_SHIFT_LEFT
            341 -> KeyEvent.KEYCODE_CTRL_LEFT
            342 -> KeyEvent.KEYCODE_ALT_LEFT
            343 -> KeyEvent.KEYCODE_META_LEFT
            344 -> KeyEvent.KEYCODE_SHIFT_RIGHT
            345 -> KeyEvent.KEYCODE_CTRL_RIGHT
            346 -> KeyEvent.KEYCODE_ALT_RIGHT
            347 -> KeyEvent.KEYCODE_META_RIGHT
            348 -> KeyEvent.KEYCODE_MENU

            else -> MouseKeyCodes.KEY_NONE
        }
    }

    private fun inferKeyFromLabel(label: String): Int {
        val u = label.trim().uppercase(Locale.US)
        return when {
            u == "PRI" || u == "LMB" || u == "ATK" || u == "ATTACK" -> MouseKeyCodes.MOUSE_LMB
            u == "SEC" || u == "RMB" || u == "USE" || u == "PLACE" -> MouseKeyCodes.MOUSE_RMB
            u == "MID" || u == "MMB" || u == "PICK" -> MouseKeyCodes.MOUSE_MMB
            u == "MOUSE" || u == "CURSOR" -> MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR
            u == "JUMP" || u == "SPACE" -> KeyEvent.KEYCODE_SPACE
            u == "SHIFT" || u == "SNEAK" || u == "CROUCH" -> KeyEvent.KEYCODE_SHIFT_LEFT
            u == "SPRINT" || u == "CTRL" -> KeyEvent.KEYCODE_CTRL_LEFT
            u == "INV" || u == "E" -> KeyEvent.KEYCODE_E
            u == "DROP" || u == "Q" -> KeyEvent.KEYCODE_Q
            u == "CHAT" || u == "T" -> KeyEvent.KEYCODE_T
            u == "ESC" || u == "PAUSE" -> KeyEvent.KEYCODE_ESCAPE
            u == "TAB" -> KeyEvent.KEYCODE_TAB
            u == "GUI" || u == "F1" -> KeyEvent.KEYCODE_F1
            u == "DEBUG" || u == "F3" -> KeyEvent.KEYCODE_F3
            u == "3RD" || u == "F5" -> KeyEvent.KEYCODE_F5
            u.length == 1 && u[0] in 'A'..'Z' -> KeyEvent.KEYCODE_A + (u[0] - 'A')
            u.length == 1 && u[0] in '0'..'9' -> KeyEvent.KEYCODE_0 + (u[0] - '0')
            else -> MouseKeyCodes.KEY_NONE
        }
    }

    private fun cleanProfileName(raw: String): String {
        val stripped = raw
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .replace('_', ' ')
            .trim()
        return stripped.ifEmpty { "Pojav Layout" }
    }
}
