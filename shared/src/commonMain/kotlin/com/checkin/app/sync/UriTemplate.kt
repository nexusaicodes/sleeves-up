package com.checkin.app.sync

/**
 * The three URI template forms the contract uses (RFC 6570): simple `{var}` (level 1), and the form
 * query `{?a,b}` and its continuation `{&a,b}` (level 3), with the RFC's encoding. A variable left
 * undefined (null or absent) is dropped. Any other operator is a contract breach and throws
 * [UnsupportedTemplate]: the request is not sent, and the round records a client error.
 */
object UriTemplate {

    class UnsupportedTemplate(message: String) : IllegalArgumentException(message)

    @Throws(IllegalArgumentException::class)
    fun expand(template: String, values: Map<String, String?>): String {
        val out = StringBuilder()
        var i = 0
        while (i < template.length) {
            val open = template.indexOf('{', i)
            if (open < 0) {
                out.append(template, i, template.length)
                break
            }
            out.append(template, i, open)
            val close = template.indexOf('}', open)
            if (close < 0) throw UnsupportedTemplate("unclosed expression in $template")
            out.append(expression(template.substring(open + 1, close), values))
            i = close + 1
        }
        return out.toString()
    }

    private fun expression(body: String, values: Map<String, String?>): String {
        if (body.isEmpty()) throw UnsupportedTemplate("empty expression")
        val operator = body[0]
        return when {
            operator == '?' || operator == '&' -> {
                val defined = names(body.substring(1)).mapNotNull { name -> values[name]?.let { name to it } }
                if (defined.isEmpty()) {
                    ""
                } else {
                    operator + defined.joinToString("&") { (name, value) -> "$name=${encode(value)}" }
                }
            }
            operator.isLetterOrDigit() || operator == '_' -> {
                val parts = names(body).mapNotNull { values[it] }
                parts.joinToString(",") { encode(it) }
            }
            else -> throw UnsupportedTemplate("operator $operator is not one the contract uses")
        }
    }

    private fun names(list: String): List<String> = list.split(',').map { name ->
        if (name.isEmpty() || name.any { !(it.isLetterOrDigit() || it == '_') }) {
            throw UnsupportedTemplate("variable '$name' carries a modifier or is malformed")
        }
        name
    }

    /** Percent-encodes everything but RFC 3986's unreserved characters, UTF-8 bytes as `%XX`. */
    fun encode(value: String): String = buildString {
        value.encodeToByteArray().forEach { byte ->
            val c = byte.toInt() and BYTE
            if (c.toChar().isUnreserved()) {
                append(c.toChar())
            } else {
                append('%')
                append(HEX_DIGITS[c shr NIBBLE])
                append(HEX_DIGITS[c and LOW_NIBBLE])
            }
        }
    }

    private fun Char.isUnreserved() = this in 'A'..'Z' ||
        this in 'a'..'z' ||
        this in '0'..'9' ||
        this == '-' ||
        this == '.' ||
        this == '_' ||
        this == '~'

    private const val HEX_DIGITS = "0123456789ABCDEF"
    private const val BYTE = 0xff
    private const val NIBBLE = 4
    private const val LOW_NIBBLE = 0x0f
}
