package com.keelmobile.harness

import java.util.Locale
import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Instant offline calculator and unit converter for both Chat and Work modes.
 * Pure Kotlin/JVM (no WebView, no network, no permissions), bounded in
 * input length, token count, and recursion depth.
 */
object CalculateTool {
    const val NAME = "calculate"
    const val MAX_EXPRESSION_CHARACTERS = 256
    const val MAX_TOKENS = 256
    const val MAX_DEPTH = 32

    val tool: String =
        """{"type":"function","function":{"name":"calculate","description":"Evaluate a math expression (+, -, *, /, ^, %, parentheses, sqrt, abs, round, sin, cos, tan, ln, log10, pi, e) or convert units (length, weight, temperature, volume, area, speed, time, data). Offline and exact.","parameters":{"type":"object","properties":{"expression":{"type":"string"},"value":{"type":"number"},"from":{"type":"string"},"to":{"type":"string"}},"required":[]}}}"""

    sealed class Problem(message: String) : Exception(message) {
        data object BadArguments : Problem("Invalid tool call: pass expression, or value with from and to units.")
        data object EmptyInput : Problem("Expected a math expression or a unit conversion (value, from, to).")
        data object TooLong : Problem("Expression is at most $MAX_EXPRESSION_CHARACTERS characters.")
        data class Syntax(val detail: String) : Problem("Could not parse expression: $detail")
        data object DivisionByZero : Problem("Cannot divide by zero.")
        data object MathDomain : Problem("Math result is undefined or out of range.")
        data class UnknownUnit(val unit: String) : Problem(
            "Unknown unit '$unit'. Supported: mm, cm, m, km, in, ft, yd, mi, mg, g, kg, oz, lb, C, F, K, ml, l, tsp, tbsp, cup, fl oz, pt, qt, gal, m2, km2, ft2, acre, ha, m/s, km/h, mph, kn, ms, s, min, h, d, wk, B, KB, MB, GB, TB."
        )
        data class IncompatibleUnits(val from: String, val to: String) : Problem(
            "Cannot convert between '$from' and '$to' (different unit categories)."
        )
    }

    private val MENTION_CUES = listOf(
        "calculate", "compute", "convert", "how many ", "how much is",
        "percent", "%", "sqrt", "square root",
        "celsius", "fahrenheit", "kelvin",
        "miles", "kilometers", "kilometres", "km ", "mph", "km/h",
        "pounds", "lbs", "kilograms", "kg ", "ounces", "grams",
        "inches", "feet", "meters", "metres", "centimeters",
        "liters", "litres", "gallons", "cups", "tablespoons", "teaspoons",
        "acres", "hectares", "gigabytes", "megabytes", "terabytes",
        " + ", " - ", " * ", " / ", " ^ ", " × ", " ÷ "
    )

    private val DIGIT_OP_DIGIT = Regex("""\d\s*[+\-*/^×÷]\s*\d""")

    private val ALLOWED_KEYS = setOf("expression", "value", "from", "to")

    /**
     * Offered in Chat mode when the user's message involves math or unit conversion,
     * so plain writing chats keep the short prompt.
     */
    fun isMentioned(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        if (MENTION_CUES.any { it in lower }) return true
        return DIGIT_OP_DIGIT.containsMatchIn(lower)
    }

    fun execute(arguments: Map<String, String>): String {
        if (!arguments.keys.all { it in ALLOWED_KEYS }) {
            throw Problem.BadArguments
        }
        val expr = arguments["expression"]?.trim().orEmpty()
        val rawValue = arguments["value"]?.trim().orEmpty()
        val fromUnit = arguments["from"]?.trim().orEmpty()
        val toUnit = arguments["to"]?.trim().orEmpty()

        if (fromUnit.isNotEmpty() || toUnit.isNotEmpty()) {
            if (fromUnit.isEmpty() || toUnit.isEmpty()) throw Problem.BadArguments
            val inputNumber = when {
                rawValue.isNotEmpty() -> {
                    val parsed = rawValue.replace(",", "").toDoubleOrNull()
                    if (parsed == null || !parsed.isFinite()) {
                        throw Problem.Syntax("invalid number '$rawValue'")
                    }
                    parsed
                }
                expr.isNotEmpty() -> evaluate(expr)
                else -> throw Problem.EmptyInput
            }
            val (converted, fromLabel, toLabel) = convert(inputNumber, fromUnit, toUnit)
            return "${formatNumber(inputNumber)} $fromLabel = ${formatNumber(converted)} $toLabel"
        }

        if (expr.isEmpty()) throw Problem.EmptyInput
        val result = evaluate(expr)
        return "$expr = ${formatNumber(result)}"
    }

    // --- Math Evaluator ---

    fun evaluate(expression: String): Double {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) throw Problem.EmptyInput
        if (trimmed.length > MAX_EXPRESSION_CHARACTERS) throw Problem.TooLong
        val tokens = tokenize(trimmed)
        if (tokens.isEmpty()) throw Problem.EmptyInput
        val parser = Parser(tokens)
        val value = parser.parseExpression(depth = 0)
        if (!parser.isAtEnd) {
            throw Problem.Syntax("unexpected trailing token")
        }
        if (!value.isFinite()) throw Problem.MathDomain
        return value
    }

    private sealed interface Token {
        data class Num(val value: Double) : Token
        data class Ident(val name: String) : Token
        data object Plus : Token
        data object Minus : Token
        data object Star : Token
        data object Slash : Token
        data object Caret : Token
        data object Percent : Token
        data object LParen : Token
        data object RParen : Token
        data object Comma : Token
    }

    private fun tokenize(input: String): List<Token> {
        val normalized = input
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace("–", "-")
            .replace("π", "pi")
        val tokens = mutableListOf<Token>()
        var i = 0
        val len = normalized.length
        while (i < len) {
            if (tokens.size >= MAX_TOKENS) throw Problem.TooLong
            val c = normalized[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            if (c.isDigit() || (c == '.' && i + 1 < len && normalized[i + 1].isDigit())) {
                val sb = StringBuilder()
                var hasDot = false
                while (i < len) {
                    val ch = normalized[i]
                    when {
                        ch.isDigit() -> {
                            sb.append(ch)
                            i++
                        }
                        ch == '.' && !hasDot -> {
                            hasDot = true
                            sb.append(ch)
                            i++
                        }
                        ch == ',' && i + 3 < len &&
                            normalized[i + 1].isDigit() &&
                            normalized[i + 2].isDigit() &&
                            normalized[i + 3].isDigit() -> {
                            // Thousands separator like 1,000
                            i++
                        }
                        (ch == 'e' || ch == 'E') && i + 1 < len -> {
                            val next = normalized[i + 1]
                            if (next.isDigit() || ((next == '+' || next == '-') && i + 2 < len && normalized[i + 2].isDigit())) {
                                sb.append(ch)
                                i++
                                if (normalized[i] == '+' || normalized[i] == '-') {
                                    sb.append(normalized[i])
                                    i++
                                }
                            } else {
                                break
                            }
                        }
                        else -> break
                    }
                }
                val numStr = sb.toString()
                val value = numStr.toDoubleOrNull()
                if (value == null || !value.isFinite()) {
                    throw Problem.Syntax("invalid number '$numStr'")
                }
                tokens += Token.Num(value)
                continue
            }
            if (c.isLetter() || c == '_') {
                val sb = StringBuilder()
                while (i < len && (normalized[i].isLetterOrDigit() || normalized[i] == '_')) {
                    sb.append(normalized[i])
                    i++
                }
                val lower = sb.toString().lowercase(Locale.ROOT)
                if (lower == "of") {
                    tokens += Token.Star
                } else {
                    tokens += Token.Ident(lower)
                }
                continue
            }
            tokens += when (c) {
                '+' -> Token.Plus
                '-' -> Token.Minus
                '*' -> Token.Star
                '/' -> Token.Slash
                '^' -> Token.Caret
                '%' -> Token.Percent
                '(' -> Token.LParen
                ')' -> Token.RParen
                ',' -> Token.Comma
                else -> throw Problem.Syntax("unexpected character '$c'")
            }
            i++
        }
        return tokens
    }

    private class Parser(private val tokens: List<Token>) {
        private var index = 0
        val isAtEnd: Boolean get() = index >= tokens.size
        private val current: Token? get() = if (index < tokens.size) tokens[index] else null

        fun parseExpression(depth: Int): Double {
            if (depth > MAX_DEPTH) throw Problem.Syntax("expression nested too deeply")
            var left = parseTerm(depth + 1)
            while (current == Token.Plus || current == Token.Minus) {
                val tok = current!!
                index++
                val startIndex = index
                val right = parseTerm(depth + 1)
                // Natural percentage add/subtract: "100 + 25.5%" -> 125.5, "80 - 20%" -> 64.
                // Only triggers when the right-hand term is a plain percentage (ends in `%` without `*`/`/`).
                val isDirectPercent = index > startIndex &&
                    tokens[index - 1] == Token.Percent &&
                    tokens.subList(startIndex, index).none { it == Token.Star || it == Token.Slash }
                left = if (isDirectPercent) {
                    if (tok == Token.Plus) left * (1.0 + right) else left * (1.0 - right)
                } else {
                    if (tok == Token.Plus) left + right else left - right
                }
            }
            return left
        }

        private fun parseTerm(depth: Int): Double {
            var left = parsePower(depth + 1)
            while (true) {
                when (val tok = current) {
                    Token.Star, Token.Slash -> {
                        index++
                        val right = parsePower(depth + 1)
                        if (tok == Token.Slash) {
                            if (right == 0.0) throw Problem.DivisionByZero
                            left /= right
                        } else {
                            left *= right
                        }
                    }
                    Token.LParen, is Token.Ident -> {
                        // Implicit multiplication: 2(3+4) or 2pi
                        val right = parsePower(depth + 1)
                        left *= right
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parsePower(depth: Int): Double {
            val base = parseUnary(depth + 1)
            if (current == Token.Caret) {
                index++
                val exponent = parsePower(depth + 1)
                val result = base.pow(exponent)
                if (!result.isFinite()) throw Problem.MathDomain
                return result
            }
            return base
        }

        private fun parseUnary(depth: Int): Double {
            if (current == Token.Minus) {
                index++
                return -parseUnary(depth + 1)
            }
            if (current == Token.Plus) {
                index++
                return parseUnary(depth + 1)
            }
            var value = parsePrimary(depth + 1)
            while (current == Token.Percent) {
                index++
                value /= 100.0
            }
            return value
        }

        private fun parsePrimary(depth: Int): Double {
            if (depth > MAX_DEPTH) throw Problem.Syntax("expression nested too deeply")
            val tok = current ?: throw Problem.Syntax("unexpected end of expression")
            return when (tok) {
                is Token.Num -> {
                    index++
                    tok.value
                }
                Token.LParen -> {
                    index++
                    val value = parseExpression(depth + 1)
                    if (current != Token.RParen) throw Problem.Syntax("missing ')'")
                    index++
                    value
                }
                is Token.Ident -> {
                    index++
                    if (tok.name == "pi") return PI
                    if (tok.name == "e") return E
                    if (current != Token.LParen) {
                        throw Problem.Syntax("unknown identifier '${tok.name}'")
                    }
                    index++
                    val args = mutableListOf<Double>()
                    if (current != Token.RParen) {
                        args += parseExpression(depth + 1)
                        while (current == Token.Comma) {
                            index++
                            args += parseExpression(depth + 1)
                        }
                    }
                    if (current != Token.RParen) throw Problem.Syntax("missing ')' after ${tok.name}")
                    index++
                    applyFunction(tok.name, args)
                }
                else -> throw Problem.Syntax("unexpected token")
            }
        }

        private fun applyFunction(name: String, args: List<Double>): Double {
            fun one(): Double {
                if (args.size != 1) throw Problem.Syntax("$name expects 1 argument")
                return args[0]
            }
            fun two(): Pair<Double, Double> {
                if (args.size != 2) throw Problem.Syntax("$name expects 2 arguments")
                return args[0] to args[1]
            }
            val result = when (name) {
                "sqrt" -> {
                    val x = one()
                    if (x < 0.0) throw Problem.MathDomain
                    sqrt(x)
                }
                "abs" -> abs(one())
                "round" -> round(one())
                "floor" -> floor(one())
                "ceil" -> ceil(one())
                "sin" -> sin(one())
                "cos" -> cos(one())
                "tan" -> tan(one())
                "asin" -> asin(one())
                "acos" -> acos(one())
                "atan" -> atan(one())
                "ln" -> {
                    val x = one()
                    if (x <= 0.0) throw Problem.MathDomain
                    ln(x)
                }
                "log", "log10" -> {
                    val x = one()
                    if (x <= 0.0) throw Problem.MathDomain
                    log10(x)
                }
                "log2" -> {
                    val x = one()
                    if (x <= 0.0) throw Problem.MathDomain
                    log2(x)
                }
                "exp" -> exp(one())
                "pow" -> {
                    val (a, b) = two()
                    a.pow(b)
                }
                "min" -> args.minOrNull() ?: throw Problem.Syntax("min expects arguments")
                "max" -> args.maxOrNull() ?: throw Problem.Syntax("max expects arguments")
                else -> throw Problem.Syntax("unknown function '$name'")
            }
            if (!result.isFinite()) throw Problem.MathDomain
            return result
        }
    }

    // --- Unit Conversion ---

    private enum class Dimension {
        LENGTH, MASS, TEMPERATURE, VOLUME, AREA, SPEED, TIME, DATA
    }

    private data class UnitSpec(
        val dimension: Dimension,
        val label: String,
        val toBase: Double
    )

    data class ConversionResult(
        val value: Double,
        val fromLabel: String,
        val toLabel: String
    )

    fun convert(value: Double, rawFrom: String, rawTo: String): ConversionResult {
        val from = resolveUnit(rawFrom) ?: throw Problem.UnknownUnit(rawFrom)
        val to = resolveUnit(rawTo) ?: throw Problem.UnknownUnit(rawTo)
        if (from.dimension != to.dimension) {
            throw Problem.IncompatibleUnits(rawFrom, rawTo)
        }
        val converted = if (from.dimension == Dimension.TEMPERATURE) {
            convertTemperature(value, from.label, to.label)
        } else {
            (value * from.toBase) / to.toBase
        }
        if (!converted.isFinite()) throw Problem.MathDomain
        return ConversionResult(converted, from.label, to.label)
    }

    private fun convertTemperature(value: Double, from: String, to: String): Double {
        val celsius = when (from) {
            "°C" -> value
            "°F" -> (value - 32.0) * 5.0 / 9.0
            "K" -> value - 273.15
            else -> value
        }
        return when (to) {
            "°C" -> celsius
            "°F" -> celsius * 9.0 / 5.0 + 32.0
            "K" -> celsius + 273.15
            else -> celsius
        }
    }

    private fun resolveUnit(raw: String): UnitSpec? {
        val key = raw.trim()
            .lowercase(Locale.ROOT)
            .replace("°", "")
            .replace("²", "2")
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        return when (key) {
            // Length (base: meter)
            "mm", "millimeter", "millimeters", "millimetre", "millimetres" -> UnitSpec(Dimension.LENGTH, "mm", 0.001)
            "cm", "centimeter", "centimeters", "centimetre", "centimetres" -> UnitSpec(Dimension.LENGTH, "cm", 0.01)
            "m", "meter", "meters", "metre", "metres" -> UnitSpec(Dimension.LENGTH, "m", 1.0)
            "km", "kilometer", "kilometers", "kilometre", "kilometres" -> UnitSpec(Dimension.LENGTH, "km", 1000.0)
            "in", "inch", "inches" -> UnitSpec(Dimension.LENGTH, "in", 0.0254)
            "ft", "foot", "feet" -> UnitSpec(Dimension.LENGTH, "ft", 0.3048)
            "yd", "yard", "yards" -> UnitSpec(Dimension.LENGTH, "yd", 0.9144)
            "mi", "mile", "miles" -> UnitSpec(Dimension.LENGTH, "mi", 1609.344)
            "nmi", "nautical mile", "nautical miles" -> UnitSpec(Dimension.LENGTH, "nmi", 1852.0)

            // Mass (base: kilogram)
            "mg", "milligram", "milligrams" -> UnitSpec(Dimension.MASS, "mg", 1e-6)
            "g", "gram", "grams" -> UnitSpec(Dimension.MASS, "g", 0.001)
            "kg", "kilogram", "kilograms" -> UnitSpec(Dimension.MASS, "kg", 1.0)
            "t", "tonne", "tonnes", "metric ton", "metric tons" -> UnitSpec(Dimension.MASS, "t", 1000.0)
            "oz", "ounce", "ounces" -> UnitSpec(Dimension.MASS, "oz", 0.028349523125)
            "lb", "lbs", "pound", "pounds" -> UnitSpec(Dimension.MASS, "lb", 0.45359237)
            "st", "stone", "stones" -> UnitSpec(Dimension.MASS, "st", 6.35029318)

            // Temperature
            "c", "celsius", "centigrade" -> UnitSpec(Dimension.TEMPERATURE, "°C", 1.0)
            "f", "fahrenheit" -> UnitSpec(Dimension.TEMPERATURE, "°F", 1.0)
            "k", "kelvin" -> UnitSpec(Dimension.TEMPERATURE, "K", 1.0)

            // Volume (base: liter)
            "ml", "milliliter", "milliliters", "millilitre", "millilitres" -> UnitSpec(Dimension.VOLUME, "mL", 0.001)
            "cl", "centiliter", "centiliters" -> UnitSpec(Dimension.VOLUME, "cL", 0.01)
            "dl", "deciliter", "deciliters" -> UnitSpec(Dimension.VOLUME, "dL", 0.1)
            "l", "liter", "liters", "litre", "litres" -> UnitSpec(Dimension.VOLUME, "L", 1.0)
            "tsp", "teaspoon", "teaspoons" -> UnitSpec(Dimension.VOLUME, "tsp", 0.00492892159375)
            "tbsp", "tablespoon", "tablespoons" -> UnitSpec(Dimension.VOLUME, "tbsp", 0.01478676478125)
            "fl oz", "floz", "fluid ounce", "fluid ounces" -> UnitSpec(Dimension.VOLUME, "fl oz", 0.0295735295625)
            "cup", "cups" -> UnitSpec(Dimension.VOLUME, "cup", 0.2365882365)
            "pt", "pint", "pints" -> UnitSpec(Dimension.VOLUME, "pt", 0.473176473)
            "qt", "quart", "quarts" -> UnitSpec(Dimension.VOLUME, "qt", 0.946352946)
            "gal", "gallon", "gallons" -> UnitSpec(Dimension.VOLUME, "gal", 3.785411784)

            // Area (base: square meter)
            "mm2", "sq mm" -> UnitSpec(Dimension.AREA, "mm²", 1e-6)
            "cm2", "sq cm" -> UnitSpec(Dimension.AREA, "cm²", 1e-4)
            "m2", "sq m", "sqm", "square meter", "square meters", "square metre", "square metres" -> UnitSpec(Dimension.AREA, "m²", 1.0)
            "km2", "sq km", "square kilometer", "square kilometers" -> UnitSpec(Dimension.AREA, "km²", 1e6)
            "ha", "hectare", "hectares" -> UnitSpec(Dimension.AREA, "ha", 10_000.0)
            "in2", "sq in", "square inch", "square inches" -> UnitSpec(Dimension.AREA, "in²", 0.00064516)
            "ft2", "sq ft", "sqft", "square foot", "square feet" -> UnitSpec(Dimension.AREA, "ft²", 0.09290304)
            "yd2", "sq yd" -> UnitSpec(Dimension.AREA, "yd²", 0.83612736)
            "acre", "acres" -> UnitSpec(Dimension.AREA, "acre", 4046.8564224)
            "mi2", "sq mi", "square mile", "square miles" -> UnitSpec(Dimension.AREA, "mi²", 2_589_988.110336)

            // Speed (base: m/s)
            "m/s", "mps" -> UnitSpec(Dimension.SPEED, "m/s", 1.0)
            "km/h", "kph", "kmh" -> UnitSpec(Dimension.SPEED, "km/h", 1.0 / 3.6)
            "mph" -> UnitSpec(Dimension.SPEED, "mph", 0.44704)
            "kn", "kt", "knot", "knots" -> UnitSpec(Dimension.SPEED, "kn", 1852.0 / 3600.0)

            // Time (base: second)
            "ms", "millisecond", "milliseconds" -> UnitSpec(Dimension.TIME, "ms", 0.001)
            "s", "sec", "second", "seconds" -> UnitSpec(Dimension.TIME, "s", 1.0)
            "min", "minute", "minutes" -> UnitSpec(Dimension.TIME, "min", 60.0)
            "h", "hr", "hour", "hours" -> UnitSpec(Dimension.TIME, "h", 3600.0)
            "d", "day", "days" -> UnitSpec(Dimension.TIME, "d", 86_400.0)
            "wk", "week", "weeks" -> UnitSpec(Dimension.TIME, "wk", 604_800.0)
            "yr", "year", "years" -> UnitSpec(Dimension.TIME, "yr", 31_557_600.0)

            // Data (base: byte; decimal SI + binary IEC)
            "b", "byte", "bytes" -> UnitSpec(Dimension.DATA, "B", 1.0)
            "kb", "kilobyte", "kilobytes" -> UnitSpec(Dimension.DATA, "KB", 1e3)
            "mb", "megabyte", "megabytes" -> UnitSpec(Dimension.DATA, "MB", 1e6)
            "gb", "gigabyte", "gigabytes" -> UnitSpec(Dimension.DATA, "GB", 1e9)
            "tb", "terabyte", "terabytes" -> UnitSpec(Dimension.DATA, "TB", 1e12)
            "kib" -> UnitSpec(Dimension.DATA, "KiB", 1024.0)
            "mib" -> UnitSpec(Dimension.DATA, "MiB", 1_048_576.0)
            "gib" -> UnitSpec(Dimension.DATA, "GiB", 1_073_741_824.0)
            "tib" -> UnitSpec(Dimension.DATA, "TiB", 1_099_511_627_776.0)

            else -> null
        }
    }

    internal fun formatNumber(value: Double): String {
        if (value == 0.0) return "0"
        val roundedInt = round(value)
        if (abs(value - roundedInt) < 1e-11 && abs(value) < 1e15) {
            return roundedInt.toLong().toString()
        }
        val formatted = String.format(Locale.US, "%.10g", value)
        // Strip trailing zeros after decimal point when not in scientific notation.
        if ('.' in formatted && 'e' !in formatted && 'E' !in formatted) {
            return formatted.trimEnd('0').trimEnd('.')
        }
        return formatted
    }
}
