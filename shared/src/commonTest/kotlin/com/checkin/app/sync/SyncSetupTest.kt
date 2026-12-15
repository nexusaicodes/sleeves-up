package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncSetupTest {
    private fun run(vararg events: SetupEvent): SetupProgress =
        events.fold(SetupProgress()) { progress, event -> SyncSetup.next(progress, event) }

    private val code = SetupEvent.CodeSent("someone@example.com")

    @Test
    fun `a first device buys then saves a new key`() {
        val signedIn = run(code, SetupEvent.SignedIn(entitled = false, accountHasRecord = false))
        assertEquals(SetupStep.PURCHASE, signedIn.step)
        assertEquals(SetupStep.CREATE_KEY, SyncSetup.next(signedIn, SetupEvent.Entitled).step)
        assertEquals(
            SetupStep.DONE,
            run(code, SetupEvent.SignedIn(false, false), SetupEvent.Entitled, SetupEvent.KeySaved).step,
        )
    }

    @Test
    fun `signing in to an account that holds the purchase and a record restores both`() {
        val progress = run(code, SetupEvent.SignedIn(entitled = true, accountHasRecord = true))
        assertEquals(SetupStep.ENTER_KEY, progress.step)
        val previewed = SyncSetup.next(progress, SetupEvent.KeySaved)
        assertEquals(SetupStep.MERGE_PREVIEW, previewed.step)
        assertEquals(SetupStep.DONE, SyncSetup.next(previewed, SetupEvent.MergeConfirmed).step)
    }

    @Test
    fun `a purchase made after sign-in keeps the account's record`() {
        val progress = run(code, SetupEvent.SignedIn(entitled = false, accountHasRecord = true), SetupEvent.Entitled)
        assertEquals(SetupStep.ENTER_KEY, progress.step)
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
        val done = run(code, SetupEvent.SignedIn(true, false), SetupEvent.KeySaved)
        assertEquals(done, SyncSetup.next(done, SetupEvent.Cancel))
    }

    @Test
    fun `an event the step does not take changes nothing`() {
        val atPurchase = run(code, SetupEvent.SignedIn(false, false))
        assertEquals(atPurchase, SyncSetup.next(atPurchase, SetupEvent.KeySaved))
        assertEquals(atPurchase, SyncSetup.next(atPurchase, SetupEvent.MergeConfirmed))
        assertEquals(SetupProgress(), SyncSetup.next(SetupProgress(), SetupEvent.Entitled))
    }

    @Test
    fun `a stored step reads back and an unknown one starts over`() {
        SetupStep.entries.forEach { assertEquals(it, SetupStep.fromStored(it.storedValue)) }
        assertEquals(SetupStep.EMAIL, SetupStep.fromStored("gone"))
        assertEquals(SetupStep.EMAIL, SetupStep.fromStored(null))
    }

    @Test
    fun `a record found before the new key is kept moves to typing the account's key`() {
        val creating = run(code, SetupEvent.SignedIn(true, false))
        assertEquals(SetupStep.CREATE_KEY, creating.step)
        val found = SyncSetup.next(creating, SetupEvent.RecordFound)
        assertEquals(SetupProgress(SetupStep.ENTER_KEY, creating.email, accountHasRecord = true), found)
        assertEquals(SetupStep.MERGE_PREVIEW, SyncSetup.next(found, SetupEvent.KeySaved).step)
    }
}
