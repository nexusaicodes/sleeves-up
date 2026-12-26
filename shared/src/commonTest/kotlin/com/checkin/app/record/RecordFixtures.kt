package com.checkin.app.record

/** Rows for the record's tests: valid by default, with ids that sort by the instant given. */
object RecordFixtures {
    const val DEVICE_A = "019b0000-0000-7000-8000-00000000000a"
    const val DEVICE_B = "019b0000-0000-7000-8000-00000000000b"
    const val HABIT_1 = "019b0000-0000-7000-8000-000000000001"
    const val HABIT_2 = "019b0000-0000-7000-8000-000000000002"
    const val HABIT_3 = "019b0000-0000-7000-8000-000000000003"

    /** 2025-12-21T09:00:00Z */
    const val T0 = 1_766_307_600_000L
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE

    fun id(n: Int): String = "019b0000-0000-7000-8000-" + n.toString(16).padStart(12, '0')

    fun habit(
        id: String = HABIT_1,
        name: String? = "Guitar",
        status: HabitStatus = HabitStatus.ACTIVE,
        minute: Int = 18 * 60 + 30,
        snooze: Int = 10,
        createdAt: Long = T0,
        updatedAt: Long = createdAt,
    ) = HabitRow(
        id,
        name,
        status,
        RecordFormats.reminderTime(minute),
        RecordFormats.snoozeDuration(snooze),
        createdAt,
        updatedAt,
    )

    @Suppress("LongParameterList")
    fun session(
        id: String = id(100),
        habitId: String = HABIT_1,
        startedAt: Long = T0,
        endedAt: Long? = null,
        zone: String = "Asia/Dubai",
        startDevice: String? = DEVICE_A,
        startSource: StartSource? = StartSource.IN_APP,
        endReason: EndReason? = if (endedAt == null) null else EndReason.CHECKED_OUT,
        endSource: EndSource? = if (endReason == EndReason.CHECKED_OUT) EndSource.IN_APP else null,
        endDevice: String? = if (endedAt == null) null else startDevice,
    ) = SessionWithMeta(
        SessionRow(id, habitId, startedAt, endedAt, zone),
        SessionMetaRow(id, startSource, startDevice, endReason, endSource, endDevice),
    )

    fun nudge(habitId: String = HABIT_1, day: String = "2025-12-21", step: Int = 0, dueAt: Long = T0) =
        NudgeRow(habitId, day, step, dueAt)

    @Suppress("LongParameterList")
    fun event(
        id: String = id(500),
        habitId: String = HABIT_1,
        day: String = "2025-12-21",
        step: Int = 0,
        kind: NudgeEventKind = NudgeEventKind.SHOWN,
        device: String = DEVICE_A,
        at: Long = T0,
    ) = NudgeEventRow(
        id, habitId, day, step, kind, device,
        titleKey = if (kind == NudgeEventKind.SHOWN) "t1" else null,
        bodyKey = if (kind == NudgeEventKind.SHOWN) "b1" else null,
        occurredAt = at,
    )
}
