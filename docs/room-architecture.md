# Room database (Android)

One Room database, `record.sqlite` (`AppDatabase`, Room version 4), holding the record of schema 3 (`RecordSchema.VERSION`) and sync's two tables of its own. Every id is a UUIDv7 minted once and the same on every device. Foreign keys are declared and deferred, and the triggers of shared `RecordSchema` (the record's invariants and the formats of its columns) are created at every open. Schemas: `android/schemas/`. What each column holds, and every rule on it, is [`app-data.md`](app-data.md); iOS's side is [`grdb-architecture.md`](grdb-architecture.md).

| Table | Holds | Synced |
|---|---|---|
| `habits` | each habit: name, status, reminder time, snooze length | yes |
| `sessions` | each interval: habit, start, end (null while open), zone | yes |
| `session_meta` | how each session started and ended, and on which devices | yes |
| `nudges` | each reminder ring due: habit, day, step | yes |
| `nudge_events` | what became of a ring: shown, refused, snoozed, skipped, tapped | yes |
| `outbox` | change sets written here and not yet pushed | no |
| `sync_position` | this install's place in the account's log | no |

The whole file travels in a cloud backup and a device transfer. A restored `sync_position` names another install's device id, so the open check (`AppDatabase.openCheck`) deletes it and the outbox with it: sync is off on the new device until setup runs there. Local state that is not the record lives in three prefs stores, by backup policy: `settings` travels, `onboarding` and `device` never do (`KeyValues`).

## The record

```mermaid
erDiagram
    habits ||--o{ sessions : "habit_id"
    sessions ||--|| session_meta : "session_id"
    habits ||--o{ nudges : "habit_id"
    nudges ||--o{ nudge_events : "habit_id, day, step"

    habits {
        TEXT id PK "UUIDv7"
        TEXT name "null = owed a name"
        TEXT status "active / archived"
        TEXT reminder_time "HH:MM"
        TEXT snooze_duration "ISO 8601"
        INTEGER created_at
        INTEGER updated_at "last-writer-wins"
    }
    sessions {
        TEXT id PK "UUIDv7"
        TEXT habit_id FK
        INTEGER started_at
        INTEGER ended_at "null while open"
        TEXT time_zone "IANA"
    }
    session_meta {
        TEXT session_id PK
        TEXT start_source "StartSource key"
        TEXT start_device_id
        TEXT end_reason "EndReason key"
        TEXT end_source "EndSource key"
        TEXT end_device_id
    }
    nudges {
        TEXT habit_id PK
        TEXT day PK "yyyy-MM-dd"
        INTEGER step PK
        INTEGER due_at
    }
    nudge_events {
        TEXT id PK "UUIDv7"
        TEXT habit_id FK
        TEXT day FK
        INTEGER step FK
        TEXT kind "NudgeEventKind key"
        TEXT device_id
        TEXT title_key
        TEXT body_key
        INTEGER occurred_at
    }
```

- **Nothing derived is stored.** A session's day, length and close are worked out from its start, zone and meta (`RecordDays`), and a reminder day from its nudges and their events (`NudgeRecord`).
- **Sessions are never deleted and their start never moves**, which triggers hold, and only one may be open. The one write to a closed row is the merge's restamp, when two devices closed the same session apart.
- **Habits are never deleted.** A joining device's unused habit takes the account's id in setup's transaction (`HabitDao.adopt`).
- **Enum columns hold frozen keys** (`RecordValues`), checked by the triggers, so a value one build wrote reads the same in every later one.

## Who reads and writes it

```mermaid
flowchart LR
    subgraph rec["record.sqlite (AppDatabase v4)"]
        H[(habits)]
        S[(sessions + session_meta)]
        N[(nudges + nudge_events)]
        O[(outbox)]
        P[(sync_position)]
    end
    subgraph prefs["prefs stores (not Room)"]
        ST[settings<br/>the habit shown]
        DV[device<br/>id, account, sealed token, links]
    end

    UI["ViewModels"] --> CR["CheckInRepository"] & HR["HabitRepository"]
    SA["SessionActions"] -->|"asks first"| SYS["LeasedSessionSync (shared)<br/>(lease, check-out route)"]
    SA --> CR
    CR & HR & NL["NudgeLog"] --> RW["RecordWriter<br/>one transaction"]
    RW --> S & H & N
    RW -->|"while P exists"| O
    HR --> ST

    SYS --> SR["SyncRunner (shared)"]
    SR <-->|"push / pull change sets<br/>snapshots, lease"| API["SyncApi (shared) → HttpSyncTransport → platform"]
    SR --> LREC["LocalRecord"]
    LREC -- "merge a page<br/>(RecordMerge)" --> H & S & N
    LREC -- "confirm, move anchor" --> O & P
    SR & API --> DV
```

- **Every write is one transaction** through `RecordWriter`, with one outbox entry holding every row it made while sync is on. A write whose rows are refused by a trigger rolls back whole.
- **A pulled page is one transaction**: its rows merged by `RecordMerge`'s per-table rules, `applied_seq` and the anchor moved with them, so a crash leaves the position and the rows it describes together. Habits with an outbox entry not yet pushed keep their local edit.
- **The side effects run after the commit** (the timer, alarms, reminders, the widget), from what the merge reports (`AppliedChanges`).
