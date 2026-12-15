package com.checkin.app.notify.nudge.ledger

import com.checkin.app.notify.nudge.Nudge
import com.checkin.app.notify.nudge.NudgeResponse

/**
 * One ring, reduced to what the ladder and the rotation read: which habit, which nudge, when,
 * whether the post reached the tray, and the [NudgeCatalog] keys of its wording.
 *
 * [key] is the stored name rather than a [Nudge] for the reason [NudgeSend.nudge] gives, and
 * [habitUuid] is empty on a row written before habits existed — see [NudgeSend.habitUuid].
 */
data class NudgeSending(
    val habitUuid: String,
    val key: String,
    val atMillis: Long,
    val posted: Boolean,
    val titleKey: String? = null,
    val bodyKey: String? = null,
)

/**
 * One response to a ring, as the ladder reads it: which habit, the stored [NudgeResponse.key], and
 * when. [key] stays a string so a key no build now owns reads as nothing (`NudgeResponse.fromKey`).
 */
data class NudgeResponding(val habitUuid: String, val key: String, val atMillis: Long)

/**
 * The app's whole interface to the reminder ledger, and the ledger's whole purpose: today's rings and
 * the user's responses to them, so the next pass knows when each habit rings next.
 *
 * This is scheduler state, not analytics. **Nothing may be added here that no code path reads**: the
 * app makes no network calls and ships no surface that displays this data, so a row written for
 * someone to look at later is a row nobody looks at.
 */
interface NudgeSendLog {

    /**
     * Records a ring of [nudge] for the habit [habitUuid] at [atMillis], whether [posted] it reached
     * the tray, and the wording it carried. Undefaulted: a caller that forgot [posted] would either
     * end a ladder over a ring that was shown or keep re-ringing into a channel that refuses it, and
     * one that forgot the wording would lose the day's repeated wording and repeat it the next day.
     */
    @Suppress("LongParameterList")
    suspend fun record(
        habitUuid: String,
        nudge: Nudge,
        atMillis: Long,
        posted: Boolean,
        titleKey: String?,
        bodyKey: String?,
    )

    /** Every ring since [since], every habit's, oldest first — the ladder's input from this table. */
    suspend fun attemptsSince(since: Long): List<NudgeSending>

    /** [habitUuid]'s posts since [since], refusals excluded — the input to the wording rotation. */
    suspend fun shownSince(habitUuid: String, since: Long): List<NudgeSending>

    /** Records [response] to [habitUuid]'s reminder at [atMillis]. */
    suspend fun recordResponse(habitUuid: String, response: NudgeResponse, atMillis: Long)

    /** Every habit's responses since [since], oldest first — the ladder's input from the other table. */
    suspend fun responsesSince(since: Long): List<NudgeResponding>

    /**
     * Drops rings older than [sendsBefore] and responses older than [responsesBefore]. The rotation
     * reads rings furthest back, and responses are read for today only; this is just tidying.
     */
    suspend fun prune(sendsBefore: Long, responsesBefore: Long)
}

class RoomNudgeSendLog(private val dao: NudgeSendDao) : NudgeSendLog {

    override suspend fun record(
        habitUuid: String,
        nudge: Nudge,
        atMillis: Long,
        posted: Boolean,
        titleKey: String?,
        bodyKey: String?,
    ) {
        dao.insert(
            NudgeSend(
                nudge = nudge.name,
                at = atMillis,
                posted = posted,
                habitUuid = habitUuid,
                titleKey = titleKey,
                bodyKey = bodyKey,
            ),
        )
    }

    override suspend fun attemptsSince(since: Long): List<NudgeSending> = dao.attemptsSince(since).map {
        it.toSending()
    }

    override suspend fun shownSince(habitUuid: String, since: Long): List<NudgeSending> =
        dao.shownSince(habitUuid, since).map { it.toSending() }

    private fun NudgeSend.toSending() = NudgeSending(habitUuid, nudge, at, posted, titleKey, bodyKey)

    override suspend fun recordResponse(habitUuid: String, response: NudgeResponse, atMillis: Long) {
        dao.insertResponse(NudgeResponseRecord(habitUuid = habitUuid, response = response.key, at = atMillis))
    }

    override suspend fun responsesSince(since: Long): List<NudgeResponding> = dao.responsesSince(since).map {
        NudgeResponding(it.habitUuid, it.response, it.at)
    }

    override suspend fun prune(sendsBefore: Long, responsesBefore: Long) = dao.prune(sendsBefore, responsesBefore)
}
