package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncWireTest {

    @Test
    fun `requests carry the contract's field names`() {
        assertEquals(
            """{"email":"a@b.c","code":"123456","deviceId":"d1"}""",
            SyncWire.encode(SyncWire.SignInRequest("a@b.c", "123456", "d1")),
        )
        assertEquals(
            """{"lease":{"sessionUuid":"s1","holder":"d1","expiresAt":5},"replacing":null}""",
            SyncWire.encode(SyncWire.LeaseRequest(SyncWire.Lease("s1", "d1", 5L))),
        )
        assertEquals("""{"record":"{\"format\":1}"}""", SyncWire.encode(SyncWire.PushRequest("""{"format":1}""")))
    }

    @Test
    fun `replies read with unknown fields ignored`() {
        assertEquals(
            SyncWire.SignInReply("t", "acc", entitled = true, accountHasRecord = false),
            SyncWire.decode<SyncWire.SignInReply>(
                """{"token":"t","accountId":"acc","entitled":true,"accountHasRecord":false,"x":1}""",
            ),
        )
        assertEquals(
            SyncWire.LeaseReply(false, SyncWire.Lease("s1", "d2", 9L)),
            SyncWire.decode<SyncWire.LeaseReply>(
                """{"granted":false,"held":{"sessionUuid":"s1","holder":"d2","expiresAt":9}}""",
            ),
        )
        assertEquals(
            SyncWire.BatchesReply(listOf(SyncWire.Batch(3, """{"format":1}""")), more = false),
            SyncWire.decode<SyncWire.BatchesReply>("""{"batches":[{"seq":3,"record":"{\"format\":1}"}]}"""),
        )
    }

    @Test
    fun `a body of the wrong shape reads as null`() {
        assertNull(SyncWire.decode<SyncWire.SignInReply>("""{"token":"t"}"""))
        assertNull(SyncWire.decode<SyncWire.PushReply>("not json"))
    }
}
