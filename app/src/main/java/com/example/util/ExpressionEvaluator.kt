package com.example.util

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * Lightweight, zero-overhead responsive math expression parser compatible with BOTH
 * Pojav control expressions ($screen_width) and PojavLauncher backup JSON expressions
 * (${screen_width}, ${screen_height}, ${width}, ${height}, ${margin}, ${preferred_scale},
 * ${right}, ${bottom}, ${top}, ${left}, min/max/abs, %, dp).
 */
object ExpressionEvaluator {

    data class Context(
        val screenWidthDp: Float,
        val screenHeightDp: Float,
        val controlWidthDp: Float,
        val controlHeightDp: Float,
        val marginDp: Float = 2f,
        val preferredScale: Float = 1f,
        val density: Float = 2.75f
    )

    fun evaluate(expression: String, context: Context): Result<Float> {
        val cleaned = expression.trim()
        if (cleaned.isEmpty()) return Result.failure(IllegalArgumentException("Empty expression"))
        return runCatching {
            val parser = Parser(cleaned, context)
            val result = parser.parseExpression()
            parser.skipWhitespace()
            if (!parser.isAtEnd()) {
                throw IllegalArgumentException("Unexpected token at '${cleaned.substring(parser.pos)}'")
            }
            if (!result.isFinite()) throw IllegalArgumentException("Result is not finite")
            result
        }
    }

    fun evaluateOrDefault(expression: String, context: Context, fallback: Float = 0f): Float {
        return evaluate(expression, context).getOrDefault(fallback)
    }

    /**
     * Normalizes PojavLauncher `${var}` syntax to clean `$var` expressions while preserving
     * exact mathematical semantics.
     */
    fun normalizePojavExpression(raw: String, fallback: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return fallback
        return trimmed
            .replace("\${", "$")
            .replace("}", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Generates a clean, responsive expression after dragging or normalizing a control so layouts
     * adapt cleanly across landscape screen sizes while remaining easy to read and edit.
     */
    fun toResponsiveExpression(
        posDp: Float,
        screenSpanDp: Float,
        controlSpanDp: Float,
        screenVar: String,
        sizeVar: String
    ): String {
        if (screenSpanDp <= 1f) return formatNumber(posDp)
        val maxStart = (screenSpanDp - controlSpanDp).coerceAtLeast(0f)
        val clamped = posDp.coerceIn(0f, maxStart)
        val distFromEnd = (maxStart - clamped).coerceAtLeast(0f)
        val centerOffset = clamped - (maxStart * 0.5f)

        return when {
            abs(centerOffset) <= 8f -> "($screenVar - $sizeVar) * 0.5"
            distFromEnd < screenSpanDp * 0.35f -> {
                val margin = formatNumber(distFromEnd)
                if (margin == "0") "$screenVar - $sizeVar" else "$screenVar - $sizeVar - $margin"
            }
            clamped > screenSpanDp * 0.32f -> {
                val ratio = round((clamped / screenSpanDp) * 1000f) / 1000f
                "$screenVar * ${formatRatio(ratio)}"
            }
            else -> formatNumber(clamped)
        }
    }

    private fun formatNumber(v: Float): String {
        val rounded = round(v * 10f) / 10f
        return if (abs(rounded - rounded.toInt()) < 0.05f) {
            rounded.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }

    private fun formatRatio(v: Float): String {
        return String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
    }

    private class Parser(
        private val input: String,
        private val ctx: Context
    ) {
        var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= input.length

        fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        fun parseExpression(): Float {
            var left = parseTerm()
            while (true) {
                skipWhitespace()
                when {
                    match('+') -> left += parseTerm()
                    match('-') -> left -= parseTerm()
                    else -> return left
                }
            }
        }

        private fun parseTerm(): Float {
            var left = parseUnary()
            while (true) {
                skipWhitespace()
                when {
                    match('*') -> left *= parseUnary()
                    match('/') -> {
                        val right = parseUnary()
                        if (abs(right) < 1e-6f) throw ArithmeticException("Division by zero")
                        left /= right
                    }
                    // Implicit multiplication: e.g. 0.5$screen_width, 2($width)
                    !isAtEnd() && (input[pos] == '$' || input[pos] == '(') -> {
                        left *= parseUnary()
                    }
                    else -> return left
                }
            }
        }

        private fun parseUnary(): Float {
            skipWhitespace()
            return when {
                match('+') -> parseUnary()
                match('-') -> -parseUnary()
                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Float {
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of expression")

            var value = when {
                match('(') -> {
                    val inner = parseExpression()
                    skipWhitespace()
                    if (!match(')')) throw IllegalArgumentException("Missing closing ')'")
                    inner
                }
                input[pos] == '$' -> parseVariable()
                input[pos].isDigit() || input[pos] == '.' -> parseNumber()
                input[pos].isLetter() -> parseFunctionOrIdentifier()
                else -> throw IllegalArgumentException("Unexpected char '${input[pos]}'")
            }

            // Optional unit suffix: dp, px, or %
            skipWhitespace()
            if (matchWordSuffix("dp")) {
                // Already in dp
            } else if (matchWordSuffix("px")) {
                value /= ctx.density.coerceAtLeast(0.5f)
            } else if (match('%')) {
                value *= 0.01f
            }
            return value
        }

        private fun matchWordSuffix(word: String): Boolean {
            val len = word.length
            if (pos + len > input.length) return false
            for (i in 0 until len) {
                if (input[pos + i].lowercaseChar() != word[i]) return false
            }
            val after = pos + len
            // Don't consume as suffix if it's followed by identifier chars or '(' (function call)
            if (after < input.length && (input[after].isLetterOrDigit() || input[after] == '_' || input[after] == '(')) {
                return false
            }
            pos = after
            return true
        }

        private fun parseVariable(): Float {
            pos++ // skip '$'
            val braced = match('{')
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) {
                pos++
            }
            val rawName = input.substring(start, pos).lowercase(Locale.US)
            if (braced) {
                skipWhitespace()
                if (!match('}')) throw IllegalArgumentException("Missing '}' for variable \${$rawName}")
            }
            return resolveVariable(rawName)
        }

        private fun parseFunctionOrIdentifier(): Float {
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) {
                pos++
            }
            val ident = input.substring(start, pos).lowercase(Locale.US)
            skipWhitespace()
            if (match('(')) {
                val args = ArrayList<Float>(3)
                skipWhitespace()
                if (!match(')')) {
                    while (true) {
                        args.add(parseExpression())
                        skipWhitespace()
                        if (match(',')) continue
                        if (match(')')) break
                        throw IllegalArgumentException("Expected ',' or ')' in $ident(...)")
                    }
                }
                return when (ident) {
                    "min" -> if (args.size >= 2) min(args[0], args[1]) else args.firstOrNull() ?: 0f
                    "max" -> if (args.size >= 2) max(args[0], args[1]) else args.firstOrNull() ?: 0f
                    "clamp" -> if (args.size >= 3) args[0].coerceIn(min(args[1], args[2]), max(args[1], args[2])) else args.firstOrNull() ?: 0f
                    "abs" -> abs(args.firstOrNull() ?: 0f)
                    "dp" -> args.firstOrNull() ?: 0f
                    "px" -> (args.firstOrNull() ?: 0f) / ctx.density.coerceAtLeast(0.5f)
                    "round" -> round(args.firstOrNull() ?: 0f)
                    "floor" -> kotlin.math.floor(args.firstOrNull() ?: 0f)
                    "ceil" -> kotlin.math.ceil(args.firstOrNull() ?: 0f)
                    else -> throw IllegalArgumentException("Unknown function $ident")
                }
            }
            // Bare variable name without '$' (occasionally emitted by older Pojav editors)
            return resolveVariable(ident)
        }

        private fun resolveVariable(name: String): Float {
            return when (name) {
                "screen_width", "screenwidth", "sw", "display_width", "displaywidth" -> ctx.screenWidthDp
                "screen_height", "screenheight", "sh", "display_height", "displayheight" -> ctx.screenHeightDp
                "width", "control_width", "controlwidth", "button_width", "buttonwidth", "w" -> ctx.controlWidthDp
                "height", "control_height", "controlheight", "button_height", "buttonheight", "h" -> ctx.controlHeightDp
                "margin" -> ctx.marginDp
                "preferred_scale", "preferredscale", "scale" -> ctx.preferredScale
                "density", "dpi_scale" -> ctx.density
                "dp" -> 1f
                "px" -> 1f / ctx.density.coerceAtLeast(0.5f)
                "right", "right_edge", "rightedge" -> (ctx.screenWidthDp - ctx.controlWidthDp).coerceAtLeast(0f)
                "bottom", "bottom_edge", "bottomedge" -> (ctx.screenHeightDp - ctx.controlHeightDp).coerceAtLeast(0f)
                "top", "top_edge", "topedge", "left", "left_edge", "leftedge" -> 0f
                else -> throw IllegalArgumentException("Unknown variable \$$name")
            }
        }

        private fun parseNumber(): Float {
            val start = pos
            var hasDot = false
            while (pos < input.length && (input[pos].isDigit() || (input[pos] == '.' && !hasDot))) {
                if (input[pos] == '.') hasDot = true
                pos++
            }
            return input.substring(start, pos).toFloatOrNull()
                ?: throw IllegalArgumentException("Invalid number")
        }

        private fun match(ch: Char): Boolean {
            if (pos < input.length && input[pos] == ch) {
                pos++
                return true
            }
            return false
        }
    }
}
