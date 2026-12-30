package com.checkin.app.data.local

import com.checkin.app.data.HabitDraft
import com.checkin.app.data.HabitFacts
import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.record.HabitRow
import com.checkin.app.record.HabitStatus
import com.checkin.app.record.RecordFormats

/**
 * A habit as the app reads it: its `habits` row ([HabitRow]) with the formatted columns parsed. The
 * id is a UUIDv7, permanent and the same on every device; nothing else names a habit.
 *
 * The reminder time and snooze length live on the row now, so they sync with the habit. Its
 * notification channel is derived from the id ([channelId]), never stored.
 */
data class Habit(
    override val id: String,
    override val name: String?,
    override val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    /** Minute of the day (0–1439, local) its reminder ladder starts. */
    val reminderMinute: Int = NudgeSchedule.DEFAULT_MINUTE,
    val snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
) : HabitFacts {

    /** This habit's reminder channel: `nudge_h_<id>`. */
    val channelId: String get() = CHANNEL_PREFIX + id

    /**
     * When it was archived, null while active: its last write, since the record keeps no date of its own
     * for the archive and nothing edits an archived habit.
     */
    val archivedAt: Long? get() = updatedAt.takeIf { archived }

    /** The habit as its form opens on it, an unnamed one with an empty name. */
    val draft: HabitDraft get() = HabitDraft(name.orEmpty(), reminderMinute, snoozeMinutes)

    fun row() = HabitRow(
        id = id,
        name = name,
        status = if (archived) HabitStatus.ARCHIVED else HabitStatus.ACTIVE,
        reminderTime = RecordFormats.reminderTime(NudgeSchedule.clampMinute(reminderMinute)),
        snoozeDuration = RecordFormats.snoozeDuration(NudgeConfig.snoozeMinutes(snoozeMinutes)),
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        /** Every habit reminder channel's id starts with this; the reconcile drops any other habit's. */
        const val CHANNEL_PREFIX = "nudge_h_"

        fun of(row: HabitRow) = Habit(
            id = row.id,
            name = row.name,
            archived = !row.isActive,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt,
            reminderMinute = row.reminderMinute,
            snoozeMinutes = row.snoozeMinutes,
        )

        fun of(entity: HabitEntity) = of(entity.row())

        /** The order every device agrees on: creation, then id. */
        fun inSharedOrder(habits: List<Habit>): List<Habit> = habits.sortedWith(compareBy({ it.createdAt }, { it.id }))
    }
}
