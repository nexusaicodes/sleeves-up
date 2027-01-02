package com.checkin.app.sync

/** The mailed sign-in code as its field holds it: ASCII digits, the only ones the server accepts. */
object SignInCode {

    /** How many digits a code has. */
    const val LENGTH = 6

    // The zero of each script whose digits a user may type: ASCII, Arabic-Indic, Eastern Arabic and
    // Devanagari. Each script's ten digits are consecutive.
    private val ZEROS = listOf('0', '\u0660', '\u06F0', '\u0966')

    /**
     * The code in [typed]: its digits in the scripts above as 0-9, at most [LENGTH] of them. Everything
     * else is dropped, a fraction, a superscript or another script's digit included.
     */
    fun digitsOf(typed: String): String = typed.mapNotNull(::asciiDigit).take(LENGTH).joinToString("")

    /**
     * Whether sending [code] again can help: it is whole, nothing is under way, the server has not refused
     * it, and it is not this build that the server refuses.
     */
    fun canRetry(code: String, isRefused: Boolean, isBusy: Boolean, needsUpdate: Boolean): Boolean =
        code.length == LENGTH && !isRefused && !isBusy && !needsUpdate

    private fun asciiDigit(char: Char): Char? =
        ZEROS.firstOrNull { char in it..it + LAST_DIGIT }?.let { zero -> '0' + (char - zero) }

    private const val LAST_DIGIT = 9
}
