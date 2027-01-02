package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the sign-in code field keeps of what is typed or pasted into it. */
class SignInCodeTest {

    @Test
    fun `every digit of each script becomes its ASCII digit`() {
        listOf("0123456789", "٠١٢٣٤٥٦٧٨٩", "۰۱۲۳۴۵۶۷۸۹", "०१२३४५६७८९").forEach { digits ->
            assertEquals("012345", SignInCode.digitsOf(digits.take(6)), digits)
            assertEquals("6789", SignInCode.digitsOf(digits.drop(6)), digits)
        }
    }

    @Test
    fun `scripts mix in one code`() {
        assertEquals("123456", SignInCode.digitsOf("1٢۳४56"))
    }

    @Test
    fun `spaces and dashes in a pasted code are dropped`() {
        assertEquals("123456", SignInCode.digitsOf(" 123 456\n"))
        assertEquals("123456", SignInCode.digitsOf("123-456"))
    }

    @Test
    fun `any other number is dropped`() {
        assertEquals("12", SignInCode.digitsOf("1½²Ⅷ৩１2"))
        assertEquals("", SignInCode.digitsOf("code"))
    }

    @Test
    fun `the seventh digit on is dropped`() {
        assertEquals("123456", SignInCode.digitsOf("1234567"))
        assertEquals("123456", SignInCode.digitsOf("१२३४५६७"))
    }

    @Test
    fun `only a whole code left unsent for no fault of its own can be sent again`() {
        fun canRetry(
            code: String = "481000",
            isRefused: Boolean = false,
            isBusy: Boolean = false,
            needsUpdate: Boolean = false,
        ) = SignInCode.canRetry(code, isRefused, isBusy, needsUpdate)

        assertTrue(canRetry())
        assertFalse(canRetry(code = "48100"))
        assertFalse(canRetry(isRefused = true))
        assertFalse(canRetry(isBusy = true))
        assertFalse(canRetry(needsUpdate = true))
    }
}
