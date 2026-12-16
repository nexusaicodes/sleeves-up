# Room databases (Android)

Three Room databases, each in its own file. No table has a foreign-key constraint; the links below are by id or uuid, and the dashed ones cross a database. Each database is drawn on its own, where a one-column box stands in for an `_app` table it names, then all three together. Schemas: `android/schemas/`. iOS's side is [`grdb-architecture.md`](grdb-architecture.md).

| File | Class | Version | Holds | Travels in backup / transfer |
|---|---|---|---|---|
| `_app` | `AppDatabase` | 3 | the record: sessions, habits, the selected habit | yes |
| `nudges.db` | `NudgeSendDatabase` | 5 | the reminder ledger | yes |
| `sync.db` | `SyncDatabase` | 1 | paid sync: the server's last copy, device id, sealed secrets | no (names one install) |

## `_app`: the record

```mermaid
erDiagram
    habits {
        INTEGER id PK
        TEXT uuid UK "permanent identity"
        TEXT name "null: unnamed seed"
        INTEGER archived
        INTEGER created_at
        TEXT channel_id "nudge_h_ + uuid"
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
        INTEGER id PK "single row"
        INTEGER selected_habit_id
    }

    habits ||--o{ sessions : "habit_id = id"
    habits ||--|| app_state : "selected_habit_id = id"
```

- Links are by row id, and stay inside the one file. Other databases reach a habit or session only by its `uuid`, which a restore or another device keeps.
- At most one row in `sessions` has a null `stopped_at`, across all habits.

## `nudges.db`: the reminder ledger

```mermaid
erDiagram
    nudge_sends {
        INTEGER id PK
        TEXT habit_uuid "index (habit_uuid, at)"
        TEXT nudge
        INTEGER at
        INTEGER posted
        TEXT title_key
        TEXT body_key
    }
    nudge_responses {
        INTEGER id PK
        TEXT habit_uuid
        TEXT response "snooze, skip today"
        INTEGER at "indexed"
    }
    habits {
        TEXT uuid "in _app"
    }

    habits ||..o{ nudge_sends : "habit_uuid = uuid"
    habits ||..o{ nudge_responses : "habit_uuid = uuid"
```

- The two tables do not link to each other; each keys by habit uuid alone (the `habits` box is `_app`'s).

## `sync.db`: paid sync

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
        TEXT uuid "in _app"
    }
    sessions {
        TEXT uuid "in _app"
    }

    synced_habits ||--o{ synced_sessions : "habit_uuid = uuid"
    habits ||..o| synced_habits : "uuid = uuid"
    sessions ||..o| synced_sessions : "uuid = uuid"
```

- A `synced_*` row is the server's last copy of one uuid. An `_app` row with no copy here is owed a push.
- `sync_meta` keys: `device_id`, `cursor`, `setup_step`, `setup_email`, `setup_account_has_record`, `account_id`, `leased_session`, and the three sealed by Keystore: `token`, `record_key`, `pending_record_key`. Signing out empties `sync.db` but for `device_id`.

## All three databases

```mermaid
erDiagram
    %% ── _app (AppDatabase v3): the record ──
    habits {
        INTEGER id PK
        TEXT uuid UK "permanent identity"
        TEXT name "null: unnamed seed"
        INTEGER archived
        INTEGER created_at
        TEXT channel_id "nudge_h_ + uuid"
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
        INTEGER id PK "single row"
        INTEGER selected_habit_id
    }

    %% ── nudges.db (NudgeSendDatabase v5): reminder ledger ──
    nudge_sends {
        INTEGER id PK
        TEXT habit_uuid "index (habit_uuid, at)"
        TEXT nudge
        INTEGER at
        INTEGER posted
        TEXT title_key
        TEXT body_key
    }
    nudge_responses {
        INTEGER id PK
        TEXT habit_uuid
        TEXT response "snooze, skip today"
        INTEGER at "indexed"
    }

    %% ── sync.db (SyncDatabase v1): paid sync ──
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
        TEXT key PK "device_id, cursor, setup_*, account_id, leased_session, token, record_key, pending_record_key"
        TEXT value "token, record_key, pending_record_key sealed by Keystore"
    }

    habits ||--o{ sessions : "habit_id = id"
    habits ||--|| app_state : "selected_habit_id = id"
    habits ||..o{ nudge_sends : "habit_uuid = uuid"
    habits ||..o{ nudge_responses : "habit_uuid = uuid"
    habits ||..o| synced_habits : "uuid = uuid"
    sessions ||..o| synced_sessions : "uuid = uuid"
    synced_habits ||--o{ synced_sessions : "habit_uuid = uuid"
```

## Who reads and writes them

```mermaid
flowchart LR
    subgraph app["_app (AppDatabase v3)"]
        S[(sessions)]
        H[(habits)]
        A[(app_state)]
    end
    subgraph nudges["nudges.db (v5)"]
        NS[(nudge_sends)]
        NR[(nudge_responses)]
    end
    subgraph sync["sync.db (v1) - off backup"]
        SS[(synced_sessions)]
        SH[(synced_habits)]
        SM[(sync_meta)]
    end
    subgraph prefs["SharedPreferences (not Room)"]
        RP[reminder_prefs<br/>reminder minute, snooze]
        ZP[session_zone_prefs<br/>open session's zone]
    end

    UI["ViewModels"] --> CR["CheckInRepository"] & HR["HabitRepository"]
    SA["SessionActions"] -->|"asks first"| SYS["SyncSessions<br/>(lease, check-out route)"]
    SA --> SL["SessionLifecycle"] --> CR
    SL --> ZP
    CR --> S
    HR --> H & A
    ND["NudgeDispatcher / NudgeSendLog"] --> NS & NR
    ND -. reads .-> RP

    SYS --> SR["SyncRunner"]
    SR <-->|"pull / push<br/>sealed batches"| API["HttpSyncApi → server"]
    SR --> LREC["LocalRecord"]
    LREC -. "read: record + zones<br/>+ reminder prefs" .-> S & H & RP & ZP
    LREC -- "apply merge" --> SL
    LREC -- "apply habits" --> H & RP
    SR --> ST["SyncStore"] --> SS & SH & SM
    ST --- KB["KeystoreSecretBox<br/>seals token, record key"]
```

- **`_app` is the record.** Every session write goes through `CheckInRepository`; sync writes another device's sessions through `SessionLifecycle.adoptSynced` / `closeSynced`, and `restampClose` is the one write to a closed row.
- **`sync.db` is what the server last held**, per uuid, plus the provenance `_app` has no column for (zone, origin and closing device, habit edit time). `LocalRecord.read` joins it with `_app` to build this device's `SyncRecord`; a round's diff against it is what gets pushed.
- **`nudges.db` keys by habit uuid**, never by row id, so it survives a restore.
