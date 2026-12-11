package art.calebstew.launcher.search

import java.math.BigDecimal
import java.math.MathContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

/**
 * The drawer search's calculator: evaluates what was typed when it is an arithmetic expression.
 *
 * The grammar is strict, so ordinary searches never turn into sums:
 *
 *     expr    := term (('+' | '-') term)*
 *     term    := unary (('*' | '/') unary)*
 *     unary   := ('+' | '-') unary | power
 *     power   := postfix ('^' unary)?          right-associative, binds tighter than unary minus
 *     postfix := primary '%'*                  percent: divides by 100, as on a calculator
 *     primary := number | '(' expr ')'
 *
 * Numbers are digits with at most one decimal separator: '.' or the locale's own (',' in
 * German, say), except that '.' doesn't count where it is the locale's grouping separator.
 * There are no grouping separators, functions, constants or implicit multiplication. `×`, `÷`
 * and `−` are accepted for `*`, `/` and `-`.
 *
 * A query is only an expression if it has at least one operator besides a leading sign
 * (`2024`, `-5` or `(3)` aren't), and anything else (letters, a second number with only a
 * space between, as in a phone number "555 1234") makes it not one. Division by zero and
 * results that overflow give no result either.
 *
 * Numbers joined by `-` or `/` with no spaces are often phone numbers or dates rather than
 * sums, so these shapes aren't expressions either (see [looksLikePhoneOrDate]): three or
 * more numbers (`2024-12-10`, `12/10/2024`, `1-800-555-1234`), a number of three or more
 * digits then one of four or more (`555-1234`), two two-digit numbers that could be a day and
 * month (`12/10`), and a year from 1900 to 2099 then a two-digit month (`2024-12`). With
 * spaces they are sums (`555 - 1234`, `12 / 10`), and so is anything else (`12/4`, `5-3`,
 * `100-5`, `1000-250`, `1500-12`, `8/4*2`).
 */
object Calculator {
    /** Longer queries aren't evaluated. */
    const val MAX_LENGTH = 200

    /** Deeper nesting isn't evaluated (keeps the recursion bounded). */
    private const val MAX_DEPTH = 32

    /** The value of [query] if it is an expression, else null. */
    fun evaluate(query: String, locale: Locale = Locale.getDefault()): Double? {
        val q = query.trim()
        if (q.isEmpty() || q.length > MAX_LENGTH || looksLikePhoneOrDate(q)) return null
        val tokens = tokenize(q, decimalSeparators(locale)) ?: return null
        val parser = Parser(tokens)
        val value = runCatching { parser.parseAll() }.getOrNull() ?: return null
        if (!parser.sawOperator || !value.isFinite()) return null
        return value
    }

    /** [query]'s value formatted for [locale] (see [format]), or null if it isn't an expression. */
    fun result(query: String, locale: Locale = Locale.getDefault()): String? =
        evaluate(query, locale)?.let { format(it, locale) }

    /**
     * [value] for display and copying: up to 12 significant digits, no grouping, the locale's
     * decimal separator, and scientific notation for very large or small values.
     */
    fun format(value: Double, locale: Locale = Locale.getDefault()): String {
        val symbols = DecimalFormatSymbols.getInstance(locale)
        val rounded = BigDecimal(value).round(MathContext(12)).stripTrailingZeros()
        if (rounded.signum() == 0) return "0"
        val magnitude = abs(rounded.toDouble())
        val pattern = if (magnitude >= 1e15 || magnitude < 1e-9) "0.###########E0" else "0.###############"
        return DecimalFormat(pattern, symbols).format(rounded)
    }

    /** Unspaced numbers joined only by `-` or `/`, with an optional leading `+`. */
    private val JOINED_NUMBERS = Regex("""\+?\d+(?:[-/]\d+)+""")

    /** Whether [q] has a phone number's or a date's shape (see the class docs). */
    internal fun looksLikePhoneOrDate(q: String): Boolean {
        if (!JOINED_NUMBERS.matches(q)) return false
        val parts = q.removePrefix("+").split('-', '/')
        if (parts.size >= 3) return true
        val (a, b) = parts
        return (a.length >= 3 && b.length >= 4) ||
            (q.contains('/') && a.length == 2 && b.length == 2 && couldBeDayAndMonth(a.toInt(), b.toInt())) ||
            (a.length == 4 && a.toInt() in 1900..2099 && b.length == 2 && b.toInt() in 1..12)
    }

    private fun couldBeDayAndMonth(a: Int, b: Int): Boolean = a in 1..31 && b in 1..31 && minOf(a, b) <= 12

    private fun decimalSeparators(locale: Locale): Set<Char> {
        val symbols = DecimalFormatSymbols.getInstance(locale)
        return buildSet {
            add(symbols.decimalSeparator)
            if (symbols.groupingSeparator != '.') add('.')
        }
    }

    private sealed interface Token {
        data class Number(val value: Double) : Token
        data class Op(val op: Char) : Token
    }

    private fun tokenize(s: String, decimal: Set<Char>): List<Token>? {
        val tokens = mutableListOf<Token>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c in '0'..'9' || c in decimal -> {
                    val start = i
                    var separators = 0
                    while (i < s.length && (s[i] in '0'..'9' || s[i] in decimal)) {
                        if (s[i] in decimal) separators++
                        i++
                    }
                    val text = s.substring(start, i)
                    if (separators > 1 || text.none { it in '0'..'9' }) return null
                    val normalized = text.map { if (it in decimal) '.' else it }.joinToString("")
                    tokens += Token.Number(normalized.toDoubleOrNull() ?: return null)
                }
                else -> {
                    val op = when (c) {
                        '+', '-', '*', '/', '^', '%', '(', ')' -> c
                        '×' -> '*'
                        '÷' -> '/'
                        '−' -> '-'
                        else -> return null
                    }
                    tokens += Token.Op(op)
                    i++
                }
            }
        }
        return tokens
    }

    private class Parser(private val tokens: List<Token>) {
        private var pos = 0
        private var depth = 0

        /** Whether a binary operator or percent was used (a leading sign doesn't count). */
        var sawOperator = false
            private set

        fun parseAll(): Double? {
            val value = expr() ?: return null
            return if (pos == tokens.size) value else null
        }

        private fun peekOp(): Char? = (tokens.getOrNull(pos) as? Token.Op)?.op

        private fun expr(): Double? {
            var value = term() ?: return null
            while (true) {
                val op = peekOp()
                if (op != '+' && op != '-') return value
                pos++
                sawOperator = true
                val rhs = term() ?: return null
                value = if (op == '+') value + rhs else value - rhs
            }
        }

        private fun term(): Double? {
            var value = unary() ?: return null
            while (true) {
                val op = peekOp()
                if (op != '*' && op != '/') return value
                pos++
                sawOperator = true
                val rhs = unary() ?: return null
                if (op == '/' && rhs == 0.0) return null
                value = if (op == '*') value * rhs else value / rhs
            }
        }

        private fun unary(): Double? {
            val op = peekOp()
            if (op == '+' || op == '-') {
                pos++
                val value = nested { unary() } ?: return null
                return if (op == '-') -value else value
            }
            return power()
        }

        private fun power(): Double? {
            val base = postfix() ?: return null
            if (peekOp() != '^') return base
            pos++
            sawOperator = true
            val exponent = nested { unary() } ?: return null
            return base.pow(exponent).takeIf { it.isFinite() }
        }

        private fun postfix(): Double? {
            var value = primary() ?: return null
            while (peekOp() == '%') {
                pos++
                sawOperator = true
                value /= 100
            }
            return value
        }

        private fun primary(): Double? = when (val token = tokens.getOrNull(pos)) {
            is Token.Number -> {
                pos++
                token.value
            }
            Token.Op('(') -> {
                pos++
                val value = nested { expr() }
                if (value == null || peekOp() != ')') null else value.also { pos++ }
            }
            else -> null
        }

        private inline fun nested(block: () -> Double?): Double? {
            if (++depth > MAX_DEPTH) return null
            return block().also { depth-- }
        }
    }
}
