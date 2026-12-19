package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncSetupTest {
    private fun run(vararg events: SetupEvent): SetupProgress =
        events.fold(SetupProgress()) { progress, event -> SyncSetup.next(progress, event) }

    private val code = SetupEvent.CodeSent("someone@example.com")

    @Test
    fun `a first device buys and is done`() {
        val signedIn = run(code, SetupEvent.SignedIn(entitled = false, accountHasRecord = false))
        assertEquals(SetupStep.PURCHASE, signedIn.step)
        assertEquals(SetupStep.DONE, SyncSetup.next(signedIn, SetupEvent.Entitled(accountHasRecord = false)).step)
    }

    @Test
    fun `signing in to an account that holds the purchase and no record is done at once`() {
        assertEquals(SetupStep.DONE, run(code, SetupEvent.SignedIn(entitled = true, accountHasRecord = false)).step)
    }

    @Test
    fun `signing in to an account that holds the purchase and a record previews the merge`() {
        val progress = run(code, SetupEvent.SignedIn(entitled = true, accountHasRecord = true))
        assertEquals(SetupStep.MERGE_PREVIEW, progress.step)
        assertEquals(SetupStep.DONE, SyncSetup.next(progress, SetupEvent.MergeConfirmed).step)
    }

    @Test
    fun `a purchase made after sign-in merges into the account's record`() {
        val progress = run(
            code,
            SetupEvent.SignedIn(entitled = false, accountHasRecord = true),
            SetupEvent.Entitled(accountHasRecord = true),
        )
        assertEquals(SetupStep.MERGE_PREVIEW, progress.step)
    }

    @Test
    fun `a record set up by another device during the purchase is merged into`() {
        val progress = run(
            code,
            SetupEvent.SignedIn(entitled = false, accountHasRecord = false),
            SetupEvent.Entitled(accountHasRecord = true),
        )
        assertEquals(SetupProgress(SetupStep.MERGE_PREVIEW, "someone@example.com", accountHasRecord = true), progress)
    }

    @Test
    fun `the code step keeps the email and can go back for another`() {
        val progress = run(code)
        assertEquals(SetupProgress(SetupStep.CODE, "someone@example.com"), progress)
        assertEquals(SetupProgress(), SyncSetup.next(progress, SetupEvent.ChangeEmail))
    }

    @Test
    fun `cancel starts over from any step but done`() {
        assertEquals(SetupProgress(), run(code, SetupEvent.SignedIn(false, false), SetupEvent.Cancel))
        assertEquals(SetupProgress(), run(code, SetupEvent.SignedIn(true, true), SetupEvent.Cancel))
        val done = run(code, SetupEvent.SignedIn(true, false))
        assertEquals(done, SyncSetup.next(done, SetupEvent.Cancel))
    }

    @Test
    fun `an event the step does not take changes nothing`() {
        val atPurchase = run(code, SetupEvent.SignedIn(false, false))
        assertEquals(atPurchase, SyncSetup.next(atPurchase, SetupEvent.MergeConfirmed))
        assertEquals(SetupProgress(), SyncSetup.next(SetupProgress(), SetupEvent.Entitled(false)))
        val previewing = run(code, SetupEvent.SignedIn(true, true))
        assertEquals(previewing, SyncSetup.next(previewing, SetupEvent.Entitled(false)))
    }

    @Test
    fun `a stored step reads back and an unknown one starts over`() {
        SetupStep.entries.forEach { assertEquals(it, SetupStep.fromStored(it.storedValue)) }
        assertEquals(SetupStep.EMAIL, SetupStep.fromStored("create_key"))
        assertEquals(SetupStep.EMAIL, SetupStep.fromStored(null))
    }
}
