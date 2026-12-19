package com.checkin.app.sync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * How [HttpSyncApi] reads a reply, against a local server: why a call got no answer, a 429's
 * refusal, and the device fields sign-in sends.
 */
class HttpSyncApiTest {

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() }
    private val api = HttpSyncApi("http://127.0.0.1:${server.address.port}", deviceName = "Pixel 8")

    /** The body of the last request the server took. */
    private var received = ""

    private fun reply(path: String, status: Int, body: String) {
        server.createContext(path) { exchange ->
            received = exchange.requestBody.bufferedReader().readText()
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun `a server fault and a reply that does not parse are the server's`() = runTest {
        reply("/v1/entitlement", 503, "")
        reply("/v1/batches", 200, "not json")

        assertEquals(ApiResult.Unreachable(NoAnswer.SERVER), api.entitlement("t"))
        assertEquals(ApiResult.Unreachable(NoAnswer.SERVER), api.pull("t", 0))
    }

    @Test
    fun `a port nobody answers on is offline`() = runTest {
        val closed = ServerSocket(0).use { it.localPort }
        val nowhere = HttpSyncApi("http://127.0.0.1:$closed", deviceName = null)

        assertEquals(ApiResult.Unreachable(NoAnswer.OFFLINE), nowhere.sendCode("a@b.c"))
    }

    @Test
    fun `a 429 is rate limited, with the server's own code when it sends one`() = runTest {
        reply("/v1/code", 429, "")
        assertEquals(ApiResult.Refused(ApiErrors.RATE_LIMITED), api.sendCode("a@b.c"))

        reply("/v1/sign-in", 429, """{"error":"slow_down"}""")
        assertEquals(ApiResult.Refused("slow_down"), api.signIn("a@b.c", "123456", "d1"))
    }

    @Test
    fun `sign-in names the device and its platform, and the device list reads back`() = runTest {
        reply("/v1/sign-in", 200, """{"token":"t","accountId":"a","entitled":true,"accountHasRecord":false}""")
        reply(
            "/v1/devices",
            200,
            """{"devices":[{"deviceId":"d1","name":"Pixel 8","platform":"android","lastSeenAt":7}]}""",
        )

        api.signIn("a@b.c", "123456", "d1")
        assertTrue(received, "\"name\":\"Pixel 8\"" in received && "\"platform\":\"android\"" in received)
        assertEquals(
            ApiResult.Ok(listOf(SyncWire.Device("d1", "Pixel 8", "android", 7L))),
            api.devices("t"),
        )
    }
}
