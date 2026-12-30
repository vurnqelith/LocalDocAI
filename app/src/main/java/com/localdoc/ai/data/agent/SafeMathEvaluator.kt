package com.localdoc.ai.data.agent

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure Kotlin recursive-descent arithmetic evaluator (no scripting engine, no reflection).
 * Helps compact on-device LLMs (0.5B–4B) compute exact math reliably.
 */
object SafeMathEvaluator {

    fun evaluate(rawExpression: String): Result<Double> = runCatching {
        val cleaned = rawExpression
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace(",", "")
            .trim()
        require(cleaned.isNotEmpty()) { "Expression is empty." }
        val parser = Parser(cleaned)
        val value = parser.parseExpression()
        parser.skipWhitespace()
        require(parser.isAtEnd()) { "Unexpected token at position ${parser.pos}: '${parser.peekChar()}'" }
        require(value.isFinite()) { "Result is not a finite number." }
        value
    }

    fun formatResult(value: Double): String {
        val roundedInt = round(value)
        if (abs(value - roundedInt) < 1e-10 && abs(value) < 1e15) {
            return roundedInt.toLong().toString()
        }
        val df = DecimalFormat("0.########", DecimalFormatSymbols(Locale.US))
        return df.format(value)
    }

    private class Parser(private val input: String) {
        var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= input.length
        fun peekChar(): Char = if (pos < input.length) input[pos] else '\u0000'

        fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun match(ch: Char): Boolean {
            skipWhitespace()
            if (pos < input.length && input[pos] == ch) {
                pos++
                return true
            }
            return false
        }

        fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    match('+') -> x + parseTerm()
                    match('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (true) {
                x = when {
                    match('*') -> x * parsePower()
                    match('/') -> {
                        val divisor = parsePower()
                        require(divisor != 0.0) { "Division by zero." }
                        x / divisor
                    }
                    match('%') -> {
                        val divisor = parsePower()
                        require(divisor != 0.0) { "Modulo by zero." }
                        x % divisor
                    }
                    else -> return x
                }
            }
        }

        private fun parsePower(): Double {
            var x = parseUnary()
            if (match('^')) {
                x = x.pow(parsePower())
            }
            return x
        }

        private fun parseUnary(): Double = when {
            match('+') -> parseUnary()
            match('-') -> -parseUnary()
            else -> parsePrimary()
        }

        private fun parsePrimary(): Double {
            skipWhitespace()
            if (match('(')) {
                val inner = parseExpression()
                require(match(')')) { "Missing closing parenthesis ')'." }
                return inner
            }

            if (peekChar().isDigit() || peekChar() == '.') {
                val start = pos
                while (!isAtEnd() && (input[pos].isDigit() || input[pos] == '.')) pos++
                if (!isAtEnd() && (input[pos] == 'e' || input[pos] == 'E')) {
                    val expStart = pos
                    pos++
                    if (!isAtEnd() && (input[pos] == '+' || input[pos] == '-')) pos++
                    val digitsStart = pos
                    while (!isAtEnd() && input[pos].isDigit()) pos++
                    if (digitsStart == pos) pos = expStart
                }
                val numStr = input.substring(start, pos)
                val base = numStr.toDoubleOrNull() ?: error("Invalid number '$numStr'.")
                skipWhitespace()
                // Support trailing percentage literal like 15%
                return if (!isAtEnd() && input[pos] == '%' && isTrailingPercent()) {
                    pos++
                    base / 100.0
                } else {
                    base
                }
            }

            if (peekChar().isLetter()) {
                val start = pos
                while (!isAtEnd() && input[pos].isLetterOrDigit()) pos++
                val name = input.substring(start, pos).lowercase(Locale.US)
                if (name == "pi") return Math.PI
                if (name == "e") return Math.E
                require(match('(')) { "Unknown identifier '$name'." }
                val arg = parseExpression()
                require(match(')')) { "Missing ')' after function '$name'." }
                return when (name) {
                    "sqrt" -> {
                        require(arg >= 0.0) { "Square root of negative number." }
                        sqrt(arg)
                    }
                    "abs" -> abs(arg)
                    "round" -> round(arg)
                    "sin" -> sin(arg)
                    "cos" -> cos(arg)
                    "tan" -> tan(arg)
                    "ln" -> {
                        require(arg > 0.0) { "ln() requires positive input." }
                        ln(arg)
                    }
                    "log", "log10" -> {
                        require(arg > 0.0) { "log() requires positive input." }
                        log10(arg)
                    }
                    else -> error("Unsupported function '$name'.")
                }
            }

            error("Unexpected character '${peekChar()}' at position $pos.")
        }

        private fun isTrailingPercent(): Boolean {
            var next = pos + 1
            while (next < input.length && input[next].isWhitespace()) next++
            if (next >= input.length) return true
            val ch = input[next]
            return ch == '+' || ch == '-' || ch == '*' || ch == '/' || ch == ')' || ch == '^'
        }
    }
}
