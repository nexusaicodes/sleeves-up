# GRDB databases (iOS)

Two SQLite files, each opened by its own [GRDB](https://github.com/groue/GRDB.swift) `DatabaseQueue`. The record's tables, keys and triggers are Android's by construction: `GRDBMigrationSQL` runs the shared `RecordTables` and `RecordSchema` over GRDB, and `RecordSchemaParityTests` reads Android's exported Room schema and fails if `record.sqlite` drifts from it. They are drawn in [`room-architecture.md`](room-architecture.md), and what each column holds is in [`app-data.md`](app-data.md).

| File | Owner | Holds | Where |
|---|---|---|---|
| `record.sqlite` | `RecordDatabase` | the record of schema 3 | app group container (`RecordLocation`), read-only to the widget |
| `reminder-plan.sqlite` | `ReminderPlan` | the rings scheduled with iOS | app's Application Support, excluded from backup |

## `record.sqlite`: the record

- Neither file has a migration: no released iOS build holds an earlier one. The first schema change after a release adds a `DatabaseMigrator`, with today's tables as its `v1`.
- Every open creates the tables that are missing and runs the triggers, the seed habit on a record with none, and the open check, which deletes another install's `sync_position` and the outbox with it.

## `reminder-plan.sqlite`: the reminder plan

```mermaid
erDiagram
    planned {
        TEXT habit_id PK
        TEXT day PK "YYYY-MM-DD"
        INTEGER step PK
        INTEGER fire_at
        TEXT title_key
        TEXT body_key
    }
    plan_cut {
        INTEGER id PK "always 1"
        INTEGER cut_at "null: nothing left out"
    }
```

- iOS plans each habit's ladder ahead as notification requests, where Android posts each ring as it comes. A `planned` row is one request, under the key its `nudges` row will have; `habit_id` names a habit in the record, with no constraint across the files.
- Nothing runs when a ring fires, so the next replan settles every ring whose instant has passed: a `nudges` row and a `shown` event in the record, then the ring leaves the plan. Losing the file forgets only rings not yet settled.

## Who reads and writes them

```mermaid
flowchart LR
    subgraph record["record.sqlite (app group)"]
        H[(habits)]
        S[(sessions + session_meta)]
        N[(nudges + nudge_events)]
        O[(outbox)]
        P[(sync_position)]
    end
    subgraph plan["reminder-plan.sqlite - off backup"]
        PL[(planned)]
        PC[(plan_cut)]
    end
    subgraph stores["key-value stores (not GRDB)"]
        ST[settings<br/>the habit shown, reminders off]
        DV[device<br/>id, account, links - off backup]
    end
    KC["Keychain<br/>sign-in token"]

    UI["Views / models"] --> SST["SessionStore"] & HS["HabitStore"] & RD["HistoryStore / ReportsStore"]
    SST -->|"asks first"| SYS["LeasedSessionSync (shared)<br/>(lease, check-out route)"]
    SST & HS & HR["HabitReminders"] --> RW["RecordWriter<br/>one transaction"]
    RW --> H & S & N
    RW -->|"while P exists"| O
    HS --> ST
    RD -. reads .-> S
    W["Widget extension"] -. "reads, read-only queue" .-> S & H
    BR["BackgroundRefresh"] --> HR
    HR --> PL & PC
    HR -. reads .-> ST

    SYS --> SR["SyncRunner (shared)"]
    SR <-->|"push / pull change sets<br/>snapshots, lease"| API["SyncApi (shared) → HTTPSyncTransport → platform"]
    SR --> LREC["LocalRecord"]
    LREC -- "merge a page<br/>(RecordMerge)" --> H & S & N
    LREC -- "confirm, move anchor" --> O & P
    SR & API --> DV
    DV --- KC
```

- **`RecordStores` holds the record's queue and the two key-value stores**, one set per process (`RecordStores.sharedOnDisk`), which the app and its background refresh share; the widget opens the record by itself, read-only.
- **Transactions are Android's**: a write is one through `RecordWriter`, a pulled page one through `LocalRecord`, and what follows a page (the Live Activity, reminders, the widget) runs after it commits.
