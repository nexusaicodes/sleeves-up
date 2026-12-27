package com.checkin.buildlogic

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue

/** Runs [check], which must fail, and requires its message to name every one of [parts]. */
internal fun assertFailsNaming(vararg parts: String, check: () -> Unit) {
    val message = assertThrows(RuntimeException::class.java) { check() }.message.orEmpty()
    parts.forEach { assertTrue("Expected \"$it\" in: $message", it in message) }
}
