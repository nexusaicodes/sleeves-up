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

    /// The days by `dateKey`, as the shared code keys a record's days.
    static func byDateKey(_ days: [DailyAggregate]) -> [String: DailyAggregate] {
        Dictionary(uniqueKeysWithValues: days.map { ($0.dateKey, $0) })
    }
}
