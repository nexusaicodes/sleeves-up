package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
