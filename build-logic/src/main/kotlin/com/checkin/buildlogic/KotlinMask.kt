package com.checkin.buildlogic

/**
 * [source] with every comment, string and character literal blanked, line breaks kept, so that the
 * brackets left are the code's own.
 */
internal fun maskKotlin(source: String): String = KotlinMask(source).mask()

private const val RAW_QUOTE = "\"\"\""

private class KotlinMask(private val source: String) {
    private val out = StringBuilder(source)
    private var at = 0

    fun mask(): String {
        code(inTemplate = false)
        return out.toString()
    }

    /** Skips code up to the end of the source, or up to the brace that closes a string's template. */
    private fun code(inTemplate: Boolean) {
        var depth = 0
        while (at < source.length) {
            when (source[at]) {
                '/' -> comment()
                '\'' -> blank(after("'", from = if (sees("'\\")) at + 3 else at + 2))
                '"' -> string(if (sees(RAW_QUOTE)) RAW_QUOTE else "\"")
                '{' -> depth++.also { at++ }
                '}' -> if (inTemplate && depth == 0) return else depth--.also { at++ }
                else -> at++
            }
        }
    }

    private fun comment() = when {
        sees("//") -> blank(source.indexOf('\n', at).takeIf { it >= 0 } ?: source.length)
        sees("/*") -> blank(after("*/", from = at + 2))
        else -> at++
    }

    private fun string(quote: String) {
        blank(at + quote.length)
        while (at < source.length && !closes(quote)) {
            when {
                sees("\${") -> template()
                quote != RAW_QUOTE && sees("\\") -> blank(at + 2)
                else -> blank(at + 1)
            }
        }
        blank(at + quote.length)
    }

    /** A raw string may end in more than three quotes, and the extra ones come first. */
    private fun closes(quote: String) = sees(quote) && !(quote == RAW_QUOTE && sees("$RAW_QUOTE\""))

    private fun template() {
        blank(at + 2)
        code(inTemplate = true)
        blank(at + 1)
    }

    private fun sees(token: String) = source.startsWith(token, at)

    /** The position past the next [token] at or after [from], or the end of the source. */
    private fun after(token: String, from: Int): Int =
        source.indexOf(token, from).let { if (it < 0) source.length else it + token.length }

    private fun blank(end: Int) {
        while (at < minOf(end, source.length)) {
            if (source[at] != '\n') out[at] = ' '
            at++
        }
    }
}
