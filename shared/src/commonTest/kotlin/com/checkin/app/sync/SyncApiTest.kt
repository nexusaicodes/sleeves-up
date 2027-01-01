package com.checkin.app.sync

import com.checkin.app.testing.FakeSyncServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The HAL client's link keeping, redirects and refusals, against [FakeSyncServer]. */
class SyncApiTest {
    private val server = FakeSyncServer().apply { entitled = true }
    private val store = MemorySyncStore("0197a000-0000-7000-8000-0000000000aa")
    private val recorded = mutableListOf<String>()
    private val api = apiOver(server.transport())

    private fun apiOver(transport: SyncTransport, platform: SyncPlatform = SyncPlatform.ANDROID) =
        SyncApi(transport, FakeSyncServer.ROOT, store, platform) { place, _ -> recorded += place }

    private suspend fun signIn() {
        api.refreshLinks()
        assertIs<ApiResult.Ok<Unit>>(api.requestCode("a@example.com"))
        store.token = assertNotNull(api.token("a@example.com", FakeSyncServer.CODE, "Test phone").answer).token
        assertIs<ApiResult.Ok<AccountRep?>>(api.refreshLinks())
    }

    private fun href(rel: String) = store.links[rel]?.href

    @Test
    fun `the root's CURIE links are kept resolved and the account appears once signed in`() = runTest {
        api.refreshLinks()
        assertEquals("https://sync.test/tokens", href(SyncRelations.TOKENS))
        assertNull(store.links[SyncRelations.LOG])

        signIn()

        assertEquals("https://sync.test/account", href(SyncRelations.ACCOUNT))
        val log = store.links[SyncRelations.LOG]
        assertEquals("https://sync.test/log{?after,anchor_seq,anchor_id,limit}", log?.href)
        assertEquals(true, log?.templated)
    }

    @Test
    fun `an account read that drops the log drops the kept link`() = runTest {
        signIn()
        server.entitled = false

        api.account()

        assertNull(store.links[SyncRelations.LOG])
        assertEquals("https://sync.test/tokens", href(SyncRelations.TOKENS))
    }

    @Test
    fun `a 308 is followed once and the kept link replaced`() = runTest {
        signIn()
        server.intercept = { request ->
            when (request.url) {
                "https://sync.test/account" ->
                    SyncReply.Answered(308, mapOf("location" to "/v2/account"), ByteArray(0))
                // The moved resource answers as the account.
                "https://sync.test/v2/account" ->
                    server.answer(SyncRequest("GET", "https://sync.test/account", token = request.token))
                else -> null
            }
        }

        assertTrue(api.account().isOk)

        // Kept at the new URI: the redirect replaced it, and the account's self, read there, agrees.
        assertEquals("https://sync.test/v2/account", href(SyncRelations.ACCOUNT))
        assertEquals(1, server.requests.count { it.url == "https://sync.test/v2/account" })
    }

    @Test
    fun `a redirect that redirects again is not followed further`() = runTest {
        signIn()
        val before = server.requests.size
        server.intercept = { SyncReply.Answered(308, mapOf("location" to "/account?moved=1"), ByteArray(0)) }

        assertEquals(ApiResult.Unreachable(NoAnswer.SERVER), api.account())
        assertEquals(before + 2, server.requests.size)
    }

    @Test
    fun `a problem document reads as its code and no answer as unreachable`() = runTest {
        api.refreshLinks()
        assertEquals("https://sync.test/sign-in-codes", href(SyncRelations.SIGN_IN_CODES))
        api.requestCode("a@example.com")

        val refused = api.token("a@example.com", "000000", "Test phone")
        assertEquals(SyncProblem.Code.BAD_CODE, refused.refusal?.code)

        server.goDown(NoAnswer.TIMEOUT)
        assertEquals(ApiResult.Unreachable(NoAnswer.TIMEOUT), api.refreshLinks())

        server.intercept = { SyncReply.Answered(503, emptyMap(), ByteArray(0)) }
        assertEquals(ApiResult.Unreachable(NoAnswer.SERVER), api.refreshLinks())
        assertTrue(recorded.isEmpty(), "an ordinary failure to reach the server is none of the app's")
    }

    @Test
    fun `a success that does not read is a server failure and is recorded`() = runTest {
        server.intercept = { SyncReply.Answered(200, emptyMap(), "<html>".encodeToByteArray()) }

        assertEquals(ApiResult.Unreachable(NoAnswer.SERVER), api.refreshLinks())
        assertEquals(listOf("SyncApi.parsed"), recorded)
    }

    @Test
    fun `a template the contract does not use sends nothing and is recorded`() = runTest {
        signIn()
        store.links = SyncLinks(mapOf(SyncRelations.LOG to StoredLink("https://sync.test/log{+after}", true)))
        val before = server.requests.size

        assertEquals(SyncProblem.Code.BAD_REQUEST, api.pull(0, null).refusal?.code)
        assertEquals(before, server.requests.size)
        assertEquals(listOf("SyncApi.expand"), recorded)
    }

    @Test
    fun `a call whose link is not held sends nothing`() = runTest {
        assertEquals(SyncProblem.Code.BAD_REQUEST, api.devices().refusal?.code)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `each app names its own platform and store`() = runTest {
        for (platform in SyncPlatform.entries) {
            store.forgetAccount(null)
            server.entitled = false
            val api = apiOver(server.transport(), platform)
            api.refreshLinks()
            store.token = api.token("a@example.com", FakeSyncServer.CODE, "Test phone").answer?.token
            assertTrue("\"platform\":\"${platform.key}\"" in sentLast())
            assertTrue(api.purchase("sync_lifetime", "proof").isOk)
            assertEquals("""{"store":"${platform.store}","product_id":"sync_lifetime","proof":"proof"}""", sentLast())
        }
    }

    private fun sentLast() = server.requests.last().body?.decodeToString().orEmpty()

    @Test
    fun `a push token goes to the link on this device's own representation`() = runTest {
        signIn()

        assertTrue(api.registerPush("0aff01").isOk)

        assertEquals(listOf("0aff01"), server.pushTokens)
        assertEquals("https://sync.test/devices/current/push", server.requests.last().url)
    }

    @Test
    fun `a wait that ends cancels the request sent and drops its late reply`() = runTest {
        var cancelled = 0
        var reply: ((SyncReply) -> Unit)? = null
        val api = apiOver(
            SenderTransport { _, onReply ->
                reply = onReply
                SyncCancel { cancelled++ }
            },
        )

        assertNull(withTimeoutOrNull(5_000) { api.refreshLinks() })

        assertEquals(1, cancelled)
        reply?.invoke(SyncReply.Unanswered(NoAnswer.OFFLINE))
    }

    @Test
    fun `a sender's reply reaches the call that waits on it`() = runTest {
        val replies = CompletableDeferred<(SyncReply) -> Unit>()
        val api = apiOver(
            SenderTransport { _, onReply ->
                replies.complete(onReply)
                SyncCancel { error("answered, not cancelled") }
            },
        )
        var read: ApiResult<AccountRep?>? = null
        val reading = launch { read = api.refreshLinks() }

        replies.await().invoke(SyncReply.Unanswered(NoAnswer.TIMEOUT))
        reading.join()

        assertEquals(ApiResult.Unreachable(NoAnswer.TIMEOUT), read)
    }
}
