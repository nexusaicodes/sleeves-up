# GRDB databases (iOS)

**The move to the record of schema 3 is under way and not yet built.** `GRDBMigrationSQL` (in `Record/RecordMigrationSQL.swift`) runs the shared `RecordMigration`, `RecordTables` and `RecordSchema` over GRDB, so iOS's record will be Android's SQL by construction. Until the stores and the sync client are ported to it, what follows describes the v3 record iOS still reads, and the iOS target does not build against this branch's `Shared`.

Three SQLite files, each opened by its own [GRDB](https://github.com/groue/GRDB.swift) `DatabaseQueue` and migrated by its own `DatabaseMigrator`. No table has a foreign-key constraint; the links below are by id or uuid, and the dashed ones cross a file. Each database is drawn on its own, where a one-column box stands in for a record table it names, then all three together. Android's side is [`room-architecture.md`](room-architecture.md).

| File | Owner | Migrations | Holds | Where | Android twin |
|---|---|---|---|---|---|
| `record.sqlite` | `RecordDatabase` | v1–v3 | the record: sessions, habits, the selected habit | app group container (`RecordLocation`), read-only to the widget | `_app`, table for table less `habits.channel_id` |
| `nudges.sqlite` | `NudgeLedger` | v1–v2 | the habit reminders' scheduler state | app's Application Support | `nudges.db` in role only: its own tables |
| `sync.sqlite` | `SyncStore` | v1 | paid sync: the server's last copy, device id, setup progress | app's Application Support, excluded from backup | `sync.db`, table for table |

`RecordSchemaParityTests` reads Android's exported Room schemas and fails if `record.sqlite` or `sync.sqlite` drifts from them.

## `record.sqlite`: the record

```mermaid
erDiagram
    habits {
        INTEGER id PK
        TEXT uuid UK "permanent identity"
        TEXT name "null: unnamed seed"
        INTEGER archived
        INTEGER created_at
    }
    sessions {
        INTEGER id PK
        TEXT uuid UK "permanent identity (v3)"
        INTEGER habit_id "indexed"
        INTEGER started_at
        INTEGER stopped_at "null: open"
        INTEGER duration
        TEXT date_key "ISO day of the check-in"
        TEXT closed_by "ClosedBy: in_app, widget, handover..."
    }
    app_state {
        INTEGER id PK "single row, id 0"
        INTEGER selected_habit_id
    }

    habits ||--o{ sessions : "habit_id = id"
    habits ||--|| app_state : "selected_habit_id = id"
```

- Android's `_app` without `channel_id`: iOS has no notification channels. v1 is `habits` and `sessions`, v2 `app_state`, v3 `sessions.uuid` (as Android's `MIGRATION_2_3`).
- Every open inserts the unnamed seed habit (id 1) into a record with no habit, and a selection into one with none.
- At most one row in `sessions` has a null `stopped_at`, across all habits.

## `nudges.sqlite`: the reminder ledger

```mermaid
erDiagram
    planned {
        TEXT identifier PK "notification request id"
        TEXT habit_uuid
        INTEGER fire_at
        TEXT title_key
        TEXT body_key
    }
    shown {
        TEXT habit_uuid "index (habit_uuid, at)"
        INTEGER at
        TEXT title_key
        TEXT body_key
    }
    responses {
        TEXT habit_uuid "index (habit_uuid, at), v2"
        INTEGER at
        TEXT response "snooze, skip today"
    }
    plan_meta {
        INTEGER id PK "single row, id 1, v2"
        INTEGER cut_ms "the plan's cut"
    }
    habits {
        TEXT uuid "in record.sqlite"
    }

    habits ||..o{ planned : "habit_uuid = uuid"
    habits ||..o{ shown : "habit_uuid = uuid"
    habits ||..o{ responses : "habit_uuid = uuid"
```

- Not Android's tables: iOS plans each habit's ladder ahead as notification requests (`planned`), where Android posts each ring as it comes (`nudge_sends`). `shown` feeds the wording rotation and the ladder's anchor; `responses` is Android's `nudge_responses`.
- `shown` and `responses` have no key column; the tables do not link to each other.

## `sync.sqlite`: paid sync

```mermaid
erDiagram
    synced_habits {
        TEXT uuid PK
        TEXT name
        INTEGER archived
        INTEGER created_at
        INTEGER reminder_minute
        INTEGER snooze_minutes
        INTEGER edited_at "last-writer-wins"
        TEXT edited_by "device id"
    }
    synced_sessions {
        TEXT uuid PK
        TEXT habit_uuid
        INTEGER started_at
        TEXT date_key
        TEXT zone "check-in zone"
        TEXT started_on "origin device id"
        INTEGER stopped_at
        TEXT closed_by
        TEXT closed_on "closing device id"
    }
    sync_meta {
        TEXT key PK "frozen names, below"
        TEXT value
    }
    habits {
        TEXT uuid "in record.sqlite"
    }
    sessions {
        TEXT uuid "in record.sqlite"
    }

    synced_habits ||--o{ synced_sessions : "habit_uuid = uuid"
    habits ||..o| synced_habits : "uuid = uuid"
    sessions ||..o| synced_sessions : "uuid = uuid"
```

- A `synced_*` row is the server's last copy of one uuid. A record row with no copy here is owed a push.
- `sync_meta` keys: `device_id`, `cursor`, `setup_step`, `setup_email`, `setup_account_has_record`, `account_id`, `leased_session`. Unlike Android, the secret is not a row: `token` is a Keychain item (`SyncSecrets`), this device only.
- Signing out empties `sync.sqlite` but for `device_id`, and removes all three secrets. A `sync.sqlite` with no `device_id` (a fresh install: the Keychain outlives a deletion) removes all three secrets.

## All three databases

```mermaid
erDiagram
    %% ── record.sqlite (RecordDatabase v3): the record ──
    habits {
        INTEGER id PK
        TEXT uuid UK "permanent identity"
        TEXT name "null: unnamed seed"
        INTEGER archived
        INTEGER created_at
    }
    sessions {
        INTEGER id PK
        TEXT uuid UK "permanent identity"
        INTEGER habit_id "indexed"
        INTEGER started_at
        INTEGER stopped_at "null: open"
        INTEGER duration
        TEXT date_key "ISO day of the check-in"
        TEXT closed_by "ClosedBy: in_app, widget, handover..."
    }
    app_state {
        INTEGER id PK "single row, id 0"
        INTEGER selected_habit_id
    }

    %% ── nudges.sqlite (NudgeLedger v2): reminder ledger ──
    planned {
        TEXT identifier PK "notification request id"
        TEXT habit_uuid
        INTEGER fire_at
        TEXT title_key
        TEXT body_key
    }
    shown {
        TEXT habit_uuid "index (habit_uuid, at)"
        INTEGER at
        TEXT title_key
        TEXT body_key
    }
    responses {
        TEXT habit_uuid "index (habit_uuid, at)"
        INTEGER at
        TEXT response "snooze, skip today"
    }
    plan_meta {
        INTEGER id PK "single row, id 1"
        INTEGER cut_ms "the plan's cut"
    }

    %% ── sync.sqlite (SyncStore v1): paid sync ──
    synced_habits {
        TEXT uuid PK
        TEXT name
        INTEGER archived
        INTEGER created_at
        INTEGER reminder_minute
        INTEGER snooze_minutes
        INTEGER edited_at "last-writer-wins"
        TEXT edited_by "device id"
    }
    synced_sessions {
        TEXT uuid PK
        TEXT habit_uuid
        INTEGER started_at
        TEXT date_key
        TEXT zone "check-in zone"
        TEXT started_on "origin device id"
        INTEGER stopped_at
        TEXT closed_by
        TEXT closed_on "closing device id"
    }
    sync_meta {
        TEXT key PK "device_id, cursor, setup_*, account_id, leased_session"
        TEXT value "secrets live in the Keychain"
    }

    habits ||--o{ sessions : "habit_id = id"
    habits ||--|| app_state : "selected_habit_id = id"
    habits ||..o{ planned : "habit_uuid = uuid"
    habits ||..o{ shown : "habit_uuid = uuid"
    habits ||..o{ responses : "habit_uuid = uuid"
    habits ||..o| synced_habits : "uuid = uuid"
    sessions ||..o| synced_sessions : "uuid = uuid"
    synced_habits ||--o{ synced_sessions : "habit_uuid = uuid"
```

## Who reads and writes them

```mermaid
flowchart LR
    subgraph record["record.sqlite (app group)"]
        S[(sessions)]
        H[(habits)]
        A[(app_state)]
    end
    subgraph nudges["nudges.sqlite"]
        PL[(planned)]
        SH[(shown)]
        RS[(responses)]
        PM[(plan_meta)]
    end
    subgraph sync["sync.sqlite - off backup"]
        SS[(synced_sessions)]
        SYH[(synced_habits)]
        SM[(sync_meta)]
    end
    subgraph defaults["UserDefaults (not GRDB)"]
        RP[ReminderSettings<br/>minute, snooze, on/off]
        ZP[SessionZones<br/>open session's zone]
    end
    KC["Keychain (SyncSecrets)<br/>sign-in token"]

    UI["Views / models"] --> SST["SessionStore"] & HS["HabitStore"] & RD["HistoryStore / ReportsStore"]
    SST -->|"asks first"| SYS["SyncSessions<br/>(lease, check-out route)"]
    SST --> S & ZP
    HS --> H & A
    RD -. reads .-> S
    W["Widget extension"] -. "reads, read-only queue" .-> S & H
    BR["BackgroundRefresh"] --> HR["HabitReminders"]
    HR --> NL["NudgeLedger"] --> PL & SH & RS & PM
    HR -. reads .-> S & H & RP

    SYS --> SR["SyncRunner"]
    SR <-->|"pull / push<br/>record batches"| API["HTTPSyncAPI → server"]
    SR --> LREC["LocalRecord"]
    LREC -. "read: record + zones<br/>+ reminder settings" .-> S & H & RP & ZP
    LREC -- "apply merge" --> SST
    LREC -- "apply habits" --> H & RP
    SR --> ST["SyncStore"] --> SS & SYH & SM
    ST --- KC
```

- **`record.sqlite` is the record.** Every session write goes through `SessionStore`; sync writes another device's sessions through `SessionStore.adoptSynced` / `closeSynced`, and `restampClose` is the one write to a closed row. The app and its background refresh share one queue (`RecordDatabase.sharedOnDisk`); the widget opens its own, read-only.
- **`sync.sqlite` is what the server last held**, per uuid, plus the provenance the record has no column for. `LocalRecord.read` joins it with the record to build this device's `SyncRecord`; a round's diff against it is what gets pushed.
- **`nudges.sqlite` keys by habit uuid**, never by row id, as Android's `nudges.db` does.
