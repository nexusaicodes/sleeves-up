package com.checkin.app.sync

import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The HAL client's link keeping, redirects and refusals. */
class SyncApiTest {
    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON).apply { entitled = true }
    private val phone = SyncDevice(server, time)

    @Test
    fun `the root's CURIE links are kept resolved and the account appears once signed in`() = runTest {
        phone.api.refreshLinks()
        assertEquals("https://sync.test/tokens", phone.store.links[SyncRelations.TOKENS]?.href)
        assertNull(phone.store.links[SyncRelations.LOG])

        phone.signIn()

        assertEquals("https://sync.test/account", phone.store.links[SyncRelations.ACCOUNT]?.href)
        val log = phone.store.links[SyncRelations.LOG]
        assertEquals("https://sync.test/log{?after,anchor_seq,anchor_id,limit}", log?.href)
        assertTrue(log?.templated == true)
    }

    @Test
    fun `an account read that drops the log drops the kept link`() = runTest {
        phone.signIn()
        server.entitled = false

        phone.api.account()

        assertNull(phone.store.links[SyncRelations.LOG])
        assertEquals("https://sync.test/tokens", phone.store.links[SyncRelations.TOKENS]?.href)
    }

    @Test
    fun `a 308 is followed once and the kept link replaced`() = runTest {
        phone.signIn()
        val transport = server.transport()
        server.intercept = { request ->
            if (request.url == "https://sync.test/account") {
                SyncReply.Answered(308, mapOf("location" to "/v2/account"), ByteArray(0))
            } else if (request.url == "https://sync.test/v2/account") {
                server.intercept = { null }
                // The moved resource answers as the account.
                kotlinx.coroutines.runBlocking {
                    transport.exchange(SyncRequest("GET", "https://sync.test/account", token = request.token))
                }
            } else {
                null
            }
        }

        val read = phone.api.account()

        assertTrue(read is ApiResult.Ok)
        // Kept at the new URI: the redirect replaced it, and the account's self, read there, agrees.
        assertEquals("https://sync.test/v2/account", phone.store.links[SyncRelations.ACCOUNT]?.href)
        assertTrue(server.requests.any { it.url == "https://sync.test/v2/account" })
    }

    @Test
    fun `a problem document reads as its code and no answer as unreachable`() = runTest {
        phone.api.refreshLinks()
        assertEquals(phone.store.links[SyncRelations.SIGN_IN_CODES]?.href, "https://sync.test/sign-in-codes")
        phone.api.requestCode("a@example.com")

        val refused = phone.api.token("a@example.com", "000000", SyncApi.PLATFORM, "Test")
        assertEquals(SyncProblem.Code.BAD_CODE, (refused as ApiResult.Refused).problem.code)

        server.intercept = { SyncReply.NoAnswer(NoAnswer.TIMEOUT) }
        assertEquals(ApiResult.Unreachable(NoAnswer.TIMEOUT), phone.api.refreshLinks())

        server.intercept = { SyncReply.Answered(503, emptyMap(), ByteArray(0)) }
        assertEquals(ApiResult.Unreachable(NoAnswer.SERVER), phone.api.refreshLinks())
    }
}
