package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HypermediaTest {

    /** RFC 6570's own examples for the three forms the contract uses (§1.2, §3.2). */
    private val rfcValues = mapOf(
        "var" to "value",
        "hello" to "Hello World!",
        "x" to "1024",
        "y" to "768",
        "empty" to "",
        "undef" to null,
    )

    @Test
    fun `simple expansion follows RFC 6570's examples`() {
        assertEquals("value", UriTemplate.expand("{var}", rfcValues))
        assertEquals("Hello%20World%21", UriTemplate.expand("{hello}", rfcValues))
        assertEquals("1024,768", UriTemplate.expand("{x,y}", rfcValues))
        assertEquals("", UriTemplate.expand("{undef}", rfcValues))
        assertEquals("/parts/3", UriTemplate.expand("/parts/{part_no}", mapOf("part_no" to "3")))
    }

    @Test
    fun `form query expansion follows RFC 6570's examples`() {
        assertEquals("?x=1024&y=768", UriTemplate.expand("{?x,y}", rfcValues))
        assertEquals("?x=1024&y=768&empty=", UriTemplate.expand("{?x,y,empty}", rfcValues))
        assertEquals("?x=1024", UriTemplate.expand("{?x,undef}", rfcValues))
        assertEquals("", UriTemplate.expand("{?undef}", rfcValues))
    }

    @Test
    fun `form continuation expansion follows RFC 6570's examples`() {
        assertEquals("&x=1024", UriTemplate.expand("{&x}", rfcValues))
        assertEquals("?fixed=yes&x=1024&y=768", UriTemplate.expand("?fixed=yes{&x,y}", rfcValues))
        assertEquals("/log?after=1843", UriTemplate.expand("/log?after=1843{&anchor_seq,anchor_id}", emptyMap()))
    }

    @Test
    fun `other operators and modifiers are a contract breach`() {
        listOf("{+var}", "{#var}", "{/var}", "{;x}", "{.x}", "{var:3}", "{list*}", "{var").forEach {
            assertFailsWith<UriTemplate.UnsupportedTemplate>(it) { UriTemplate.expand(it, rfcValues) }
        }
    }

    private val account = """
        {"id":"019b2a7e-0000-7000-8000-000000000001","email":"someone@example.com","entitlement":"lifetime",
         "has_record":true,"latest_seq":1843,"created_at":"2025-12-17T19:33:20.000Z",
         "_links":{
           "self":{"href":"/accounts/a"},
           "curies":[{"name":"sync","href":"https://nexusai.world/sleeves-up/sync/rels/{rel}","templated":true}],
           "sync:log":{"href":"/accounts/a/log{?after,anchor_seq,anchor_id,limit}","templated":true},
           "sync:latest-snapshot":{"href":"/accounts/a/snapshots/s"},
           "sync:lease":{"href":"/accounts/a/lease"}
         },
         "_embedded":{"sync:deletion-request":{"requested_at":"2025-12-21T09:40:00.000Z","due_at":"2025-12-28T09:40:00.000Z"}}}
    """.trimIndent()

    @Test
    fun `relations are matched by their expanded URI`() {
        val doc = HalDocument.parse(account)
        val log = assertNotNull(doc.link(SyncRelations.LOG))
        assertTrue(log.templated)
        assertEquals("/accounts/a/log{?after,anchor_seq,anchor_id,limit}", log.href)
        assertNull(doc.link("sync:log"))
        assertFalse(doc.has(SyncRelations.PURCHASES))
    }

    @Test
    fun `the account reads its facts and pending deletion`() {
        val rep = assertNotNull(AccountRep.of(HalDocument.parse(account)))
        assertTrue(rep.entitled)
        assertTrue(rep.hasRecord)
        assertEquals(1843, rep.latestSeq)
        assertEquals(SyncInstants.parse("2025-12-28T09:40:00.000Z"), rep.deletionDueAt)
    }

    @Test
    fun `kept links drop the latest snapshot and follow the account`() {
        val doc = HalDocument.parse(account)
        val links = SyncLinks().with(doc, { "https://sync.example$it" }, replaceAccount = true)
        assertEquals("https://sync.example/accounts/a/lease", links[SyncRelations.LEASE]?.href)
        assertEquals("https://sync.example/accounts/a", links[SyncRelations.ACCOUNT]?.href)
        assertNull(links[SyncRelations.LATEST_SNAPSHOT])
        val refunded = HalDocument.parse(
            account.replace("\"sync:lease\":{\"href\":\"/accounts/a/lease\"}", "\"x\":{\"href\":\"/\"}"),
        )
        assertNull(links.with(refunded, { it }, replaceAccount = true)[SyncRelations.LEASE])
        assertEquals(links, SyncLinks.decode(links.encode()))
    }

    @Test
    fun `embedded resources inherit the parent's curies`() {
        val page = """
            {"latest_seq":2,"_links":{"curies":[{"name":"sync","href":"https://nexusai.world/sleeves-up/sync/rels/{rel}","templated":true}],
              "next":{"href":"/log?after=1{&anchor_seq,anchor_id}","templated":true}},
             "_embedded":{"sync:entries":[{"seq":1,"entry_id":"e1","device_id":"d1","record_schema_version":3,"change_set":"{}"}]}}
        """.trimIndent()
        val rep = LogPageRep.of(HalDocument.parse(page))
        assertEquals(1, rep.entries.single().seq)
        assertTrue(rep.next?.templated == true)
    }

    @Test
    fun `problems read their code and held lease`() {
        val body = """{"type":"https://nexusai.world/sleeves-up/sync/problems/lease_held","status":409,"code":"lease_held",
            "held":{"session_id":"s1","device_id":"d2","expires_at":"2025-12-21T20:00:00.000Z"}}"""
        val problem = SyncProblem.of(409, body, null, null)
        assertEquals(SyncProblem.Code.LEASE_HELD, problem.code)
        assertEquals("d2", problem.held?.deviceId)
        assertEquals(SyncProblem.Code.RATE_LIMITED, SyncProblem.of(429, "busy", 30, null).code)
        assertEquals(SyncProblem.Code.UNKNOWN, SyncProblem.of(400, null, null, null).code)
        val typeOnly = """{"type":"https://nexusai.world/sleeves-up/sync/problems/log_trimmed","status":410}"""
        assertEquals(SyncProblem.Code.LOG_TRIMMED, SyncProblem.of(410, typeOnly, null, null).code)
    }

    @Test
    fun `an unknown code's message is its detail in the language the reply names`() {
        val body = """{"code":"a_new_code","title":"For logs","detail":" Vuelve a intentarlo mañana. "}"""
        val message = SyncProblem.of(400, body, null, "es").message
        assertEquals(ServerMessage("Vuelve a intentarlo mañana.", "es"), message)
        assertEquals("Vuelve a intentarlo mañana.", message?.textIn("es-MX"))
        assertNull(message?.textIn("en"))
        assertEquals("x", ServerMessage("x", "HI-in").textIn("hi"))

        assertNull(SyncProblem.of(400, body, null, null).message, "no language named")
        assertNull(SyncProblem.of(400, """{"code":"a_new_code","detail":" "}""", null, "es").message, "blank")
        assertNull(SyncProblem.of(400, """{"code":"a_new_code","title":"For logs"}""", null, "en").message, "title")
        assertNull(SyncProblem.of(502, "<html>", null, "en").message)
    }

    @Test
    fun `a known code keeps no message since the app words it`() {
        val body = """{"code":"bad_code","detail":"Ese código no es correcto."}"""
        assertNull(SyncProblem.of(400, body, null, "es").message)
        val limited = SyncProblem.of(429, """{"code":"a_new_code","detail":"Espera."}""", 30, "es")
        assertEquals(SyncProblem.Code.RATE_LIMITED, limited.code)
        assertNull(limited.message, "a 429 reads as a known code")
    }

    @Test
    fun `instants round-trip with milliseconds`() {
        val ms = 1_766_310_000_123L
        assertEquals("2025-12-21T09:40:00.123Z", SyncInstants.format(ms))
        assertEquals(ms, SyncInstants.parse(SyncInstants.format(ms)))
        assertEquals("2025-12-21T09:40:00.000Z", SyncInstants.format(ms - 123))
    }

    @Test
    fun `a push reply reads each entry's seq and the snapshot ask`() {
        val body = """{"entries":[{"entry_id":"e1","seq":7}],"latest_seq":7,"_links":{
            "curies":[{"name":"sync","href":"https://nexusai.world/sleeves-up/sync/rels/{rel}","templated":true}],
            "sync:snapshot-due":{"href":"/s{?anchor_seq,anchor_id}","templated":true}}}"""
        val reply = PushReplyRep.of(HalDocument.parse(body))
        assertEquals(mapOf("e1" to 7L), reply.seqs)
        assertNotNull(reply.snapshotDue)
    }
}
