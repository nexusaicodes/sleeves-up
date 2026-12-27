package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test

private const val Q = "\"\"\""

class VerifyComposableLengthTest {
    private val composables = listOf(ComposableLength("A.kt: Long", 121), ComposableLength("A.kt: Short", 120))

    private fun lengths(source: String) = composablesIn("A.kt", source).associate {
        it.name.removePrefix("A.kt: ") to
            it.lines
    }

    @Test
    fun `only top-level composables are measured`() {
        val source = """
            fun plain() {
            }

            @Composable
            private fun One() {
                Text("x")
            }

            object Holder {
                @Composable
                fun Nested() {
                }
            }

            val size: Int
                @Composable get() = 1
        """.trimIndent()
        assertEquals(mapOf("One" to 3), lengths(source))
    }

    @Test
    fun `annotations and modifiers before fun are not counted, parameters are`() {
        val source = """
            @Composable
            @OptIn(ExperimentalApi::class)
            internal fun <T> RowScope.Two(
                a: @Composable () -> Unit = {},
                b: T,
            ) {
                a()
            }
        """.trimIndent()
        assertEquals(mapOf("Two" to 6), lengths(source))
    }

    @Test
    fun `brackets in strings, characters and comments do not end a function`() {
        val source = """
            @Composable
            fun Three(x: Map<String, String>) {
                // }
                /* } */
                Text("} ${'$'}{x["}"]} \"}")
                Text($Q}
                "}$Q)
                Text('}'.toString() + '\'' + '{')
            }

            @Composable
            fun Four() {
            }
        """.trimIndent()
        assertEquals(mapOf("Three" to 8, "Four" to 2), lengths(source))
    }

    @Test
    fun `an expression body ends with its expression`() {
        val source = """
            @Composable
            fun five(): Int =
                remember {
                    1
                }.also {
                }

            @Composable
            fun six() = 6
            val after = 1
        """.trimIndent()
        assertEquals(mapOf("five" to 5, "six" to 1), lengths(source))
    }

    @Test
    fun `the limit is inclusive and an exception lifts it`() {
        assertFailsNaming("A.kt: Long (121 lines)") { compareComposableLengths(composables, 120, emptySet()) }
        assertEquals(
            "Composable length: 2 functions, all within 120 lines but 1 listed exceptions.",
            compareComposableLengths(composables, 120, setOf("A.kt: Long")),
        )
    }

    @Test
    fun `an exception for a short or absent function fails`() {
        listOf("A.kt: Short", "A.kt: Gone").forEach { unneeded ->
            assertFailsNaming("cover no function", unneeded) {
                compareComposableLengths(composables, 120, setOf("A.kt: Long", unneeded))
            }
        }
    }

    @Test
    fun `measuring nothing fails`() = assertFailsNaming("measuring nothing") {
        compareComposableLengths(emptyList(), 120, emptySet())
    }
}
