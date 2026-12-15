package com.checkin.app.sync

/**
 * The steps of turning sync on, one unbroken flow: email, its 6-digit code, the purchase (skipped
 * when the account already holds it), the recovery key, and on a device joining an account that
 * already holds a record, a preview of the merge. Until the email is submitted the app makes no
 * network call.
 *
 * [storedValue] is persisted so the flow resumes where it stopped, and is frozen.
 */
enum class SetupStep(val storedValue: String) {
    EMAIL("email"),
    CODE("code"),
    PURCHASE("purchase"),

    /** First device on the account: show a new recovery key until the user confirms they saved it. */
    CREATE_KEY("create_key"),

    /** The account holds a record: the user types the recovery key that decrypts it. */
    ENTER_KEY("enter_key"),
    MERGE_PREVIEW("merge_preview"),
    DONE("done"),
    ;

    companion object {
        /** An unknown value starts the flow over. */
        fun fromStored(value: String?): SetupStep = entries.firstOrNull { it.storedValue == value } ?: EMAIL
    }
}

/**
 * Where the flow stands. It holds no secret: the sign-in token and the recovery key live in the
 * platform's keystore or keychain. Signing in to an account that already holds the purchase and a
 * record is how a device restores both.
 */
data class SetupProgress(
    val step: SetupStep = SetupStep.EMAIL,
    /** The address the code went to, shown on the code step. */
    val email: String? = null,
    /** Whether the account held a record when this device signed in, which picks the key step. */
    val accountHasRecord: Boolean = false,
)

sealed interface SetupEvent {
    data class CodeSent(val email: String) : SetupEvent

    data object ChangeEmail : SetupEvent

    data class SignedIn(val entitled: Boolean, val accountHasRecord: Boolean) : SetupEvent

    /** The server verified a purchase, or a "Restore purchase" found one. */
    data object Entitled : SetupEvent

    data object KeySaved : SetupEvent

    /**
     * On [SetupStep.CREATE_KEY]: the account gained a record since sign-in, from a device that set
     * up meanwhile with a key of its own. That key is the one to type instead.
     */
    data object RecordFound : SetupEvent

    data object MergeConfirmed : SetupEvent

    /** Leave the flow: it starts over at the email, and the device signs out. */
    data object Cancel : SetupEvent
}

object SyncSetup {

    /** The progress after [event]. An event the current step does not take leaves it unchanged. */
    fun next(progress: SetupProgress, event: SetupEvent): SetupProgress = when {
        progress.step == SetupStep.DONE -> progress
        event == SetupEvent.Cancel -> SetupProgress()
        else -> forward(progress, event) ?: progress
    }

    private fun forward(progress: SetupProgress, event: SetupEvent): SetupProgress? = when (progress.step) {
        SetupStep.EMAIL -> (event as? SetupEvent.CodeSent)?.let { SetupProgress(SetupStep.CODE, email = it.email) }
        SetupStep.CODE -> when (event) {
            SetupEvent.ChangeEmail -> SetupProgress()
            is SetupEvent.SignedIn -> progress.copy(
                step = if (event.entitled) keyStep(event.accountHasRecord) else SetupStep.PURCHASE,
                accountHasRecord = event.accountHasRecord,
            )
            else -> null
        }
        SetupStep.PURCHASE -> progress.takeIf {
            event == SetupEvent.Entitled
        }?.copy(step = keyStep(progress.accountHasRecord))
        SetupStep.CREATE_KEY -> fromCreateKey(progress, event)
        SetupStep.ENTER_KEY -> progress.takeIf { event == SetupEvent.KeySaved }?.copy(step = SetupStep.MERGE_PREVIEW)
        SetupStep.MERGE_PREVIEW -> progress.takeIf { event == SetupEvent.MergeConfirmed }?.copy(step = SetupStep.DONE)
        SetupStep.DONE -> null
    }

    private fun fromCreateKey(progress: SetupProgress, event: SetupEvent): SetupProgress? = when (event) {
        SetupEvent.KeySaved -> progress.copy(step = SetupStep.DONE)
        SetupEvent.RecordFound -> progress.copy(step = SetupStep.ENTER_KEY, accountHasRecord = true)
        else -> null
    }

    private fun keyStep(accountHasRecord: Boolean) = if (accountHasRecord) SetupStep.ENTER_KEY else SetupStep.CREATE_KEY
}
