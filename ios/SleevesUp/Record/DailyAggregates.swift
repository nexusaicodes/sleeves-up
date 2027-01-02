import GRDB
import Shared

/// A habit's days as the shared `DailyAggregate`: completed sessions only, one per day that holds
/// one, so a key is present exactly when the day counts.
enum DailyAggregates {

    static func fetch(
        _ db: Database, habitId: String,
        from first: Kotlinx_datetimeLocalDate, through last: Kotlinx_datetimeLocalDate
    ) throws -> [DailyAggregate] {
        RecordDays.shared.aggregates(
            sessions: try Sessions.onDays(db, habitId: habitId, from: first, through: last).map(\.shared)
        )
    }

    /// The last day the habit's record counts through at `now`: today while it holds a session, else
    /// yesterday; for an archived habit, the end of its counting (`ConsistencyStats.countedThroughArchived`).
    static func countedThrough(
        _ db: Database, habitId: String, now: Date, zone: TimeZone
    ) throws -> Kotlinx_datetimeLocalDate {
        let today = Clock.localDate(now, in: zone)
        guard let archivedAt = try Habits.byId(db, habitId)?.archivedAt else {
            let days = try fetch(db, habitId: habitId, from: today, through: today)
            return ConsistencyStats.shared.countedThrough(summaries: byDateKey(days), today: today)
        }
        // Never after today, which a changed clock could make it.
        let archivedOn = Clock.localDate(min(Clock.date(ms: archivedAt), now), in: zone)
        let days = try fetch(db, habitId: habitId, from: archivedOn, through: today)
        return ConsistencyStats.shared.countedThroughArchived(summaries: byDateKey(days), archivedOn: archivedOn)
    }

    /// The days by `dateKey`, as the shared code keys a record's days.
    static func byDateKey(_ days: [DailyAggregate]) -> [String: DailyAggregate] {
        Dictionary(uniqueKeysWithValues: days.map { ($0.dateKey, $0) })
    }
}
