# App data architecture (target)

**Status: proposed, not built.** The data layer of both apps, designed from scratch. The current one is in [`../room-architecture.md`](../room-architecture.md) (Android) and [`../grdb-architecture.md`](../grdb-architecture.md) (iOS); [§11](#11-migration-from-today) says how to get from there to here. The decisions behind this page are listed in [`README.md`](README.md).

## Contents

- [1. Principles](#1-principles)
- [2. Naming](#2-naming)
- [3. Stores](#3-stores)
- [4. The record schema](#4-the-record-schema)
  - [`habits`](#habits)
  - [`sessions`](#sessions)
  - [`session_meta`](#session_meta)
  - [`nudges`](#nudges)
  - [`nudge_events`](#nudge_events)
  - [Retention](#retention)
- [5. Integrity](#5-integrity)
  - [Invariants](#invariants)
  - [Schema as SQL](#schema-as-sql)
  - [Types and formats](#types-and-formats)
- [6. Derived values](#6-derived-values)
- [7. Writes](#7-writes)
- [8. Local key-value stores](#8-local-key-value-stores)
  - [`settings`: backed up with the record](#settings-backed-up-with-the-record)
  - [`onboarding`: the prompts this device has raised](#onboarding-the-prompts-this-device-has-raised)
  - [`device`: never leaves this install](#device-never-leaves-this-install)
- [9. Sync on the device](#9-sync-on-the-device)
  - [The outbox](#the-outbox)
  - [Sync position](#sync-position)
  - [A round](#a-round)
  - [Merge rules, per table](#merge-rules-per-table)
  - [The lease](#the-lease)
  - [Setup](#setup)
  - [Joining](#joining)
  - [Leaving](#leaving)
  - [Catching up](#catching-up)
  - [Rejoining after a server restore](#rejoining-after-a-server-restore)
  - [What never syncs](#what-never-syncs)
- [10. Platform differences](#10-platform-differences)
- [11. Migration from today](#11-migration-from-today)
  - [Android record 2 → 3](#android-record-2--3)
  - [The other stores](#the-other-stores)
  - [iOS](#ios)
  - [Proving it](#proving-it)

## 1. Principles

1. **Three core entities: habits, sessions, nudges.** Everything a screen, widget, notification or CSV shows is derived from them.
2. **Nothing derived is stored.** A session's duration, a session's day, a day's total, the days counted, a nudge's state and the selection shown are computed when read ([§6](#6-derived-values)).
3. **Identity is a UUIDv7, the same on every device** ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)). There is no local row number. Anything that names a row, from another table, another store or another device, names its `id`. A nudge is the one row with a natural identity, a habit's ring on a day, so it is keyed by that, `(habit_id, day, step)`, and has no `id`. An `id` never changes once the record holds it (the migration from today mints every habit's afresh, before any leaves the device), with one exception: on joining an account, a device's unused habits can take the ids of the account's habits ([§9](#joining)).
4. **Meta is first-class but kept apart.** How and where something happened (source, device, reason) lives in `*_meta` tables, so the core tables hold no field that exists for sync's sake, and replacing the sync algorithm never changes their shape. Meta is written in the same transaction as its core row, and a failed meta write fails the whole write, so the two never disagree. One exception: `nudge_events` keeps the device on each event, since that table is itself a log of what happened where.
5. **The record is one database file.** Every synced table, the outbox that carries their changes, and sync's position in the server's log commit together. Cross-file transactions do not exist in Room or GRDB, so the outbox pattern needs one file.
6. **Local-only state is key-value**, split into stores by who may receive them in a backup ([§8](#8-local-key-value-stores)). The one exception is sync's position in the server's log, a one-row table in the record database, because it must commit with the rows it describes ([§9](#sync-position)).
7. **Both apps have the same schema**, table for table and column for column. Android is the reference; a parity test holds iOS to Android's exported schema, as `RecordSchemaParityTests` does today. The triggers, which Room's exported schema does not hold, come from one text in `:shared` that both apps run ([§5](#schema-as-sql)).
8. **The record is immutable where the product says so.** Sessions and habits are never deleted; a session's start never changes; its end is written once, and rewritten only by a sync merge ([§9](#9-sync-on-the-device)).

## 2. Naming

The rules every table, column and key on this page follows, with examples; [`README.md`](README.md#naming-conventions) states them for all three pages.

| Rule | Example |
|---|---|
| Tables: plural `snake_case` nouns | `habits`, `sessions`, `nudges` |
| Except the logs, named for the container | `outbox` here, `oplog` on the server |
| And a one-row table, named in the singular for what its row holds | `sync_position` |
| Meta: `<entity>_meta`, one row per row | `session_meta` |
| Append-only: `<entity>_events` | `nudge_events` |
| Primary key `id`, a lowercase UUIDv7 as text, minted by whoever creates the row | every table but `session_meta`, keyed by its session's `session_id`; `nudges`, whose key is the ring itself, `(habit_id, day, step)`; and `sync_position`, keyed by the `device_id` that wrote it |
| Local dates: ISO 8601 `YYYY-MM-DD` text, named `day` | `nudges.day` |
| References `<entity>_id`; a set of them `<entity>_ids` | `habit_id`, `device_id`; `reminders_off_habit_ids` |
| Instants `<verb>_at`, epoch ms UTC | `started_at`, `occurred_at`, never a bare `at` |
| Times of day and durations are ISO 8601 text, named for what they measure | `reminder_time` (`18:30`), `snooze_duration` (`PT15M`) |
| Counts `<thing>_count`, sizes in bytes `<thing>_bytes` | `session_reminder_count` |
| Enums: lowercase `snake_case` text, frozen once shipped | `checked_out`, `day_boundary` |
| No booleans where a state can grow | `status` rather than `archived` |
| Key-value keys follow the same rules; the store's name does the grouping | `selected_habit_id`, `pending_sign_in_email` |
| One word per concept, one concept per word ([`README.md`](README.md#naming-conventions) lists them) | `account`, never `user`; `start_source`, never a channel |

## 3. Stores

| Store | Android | iOS | Holds | Synced | Travels in backup |
|---|---|---|---|---|---|
| **Record database** | Room, file `record.sqlite` | GRDB, file `record.sqlite` in the app group container (the widget reads it read-only) | `habits`, `sessions`, `session_meta`, `nudges`, `nudge_events`, `outbox`, `sync_position` | yes, all but `outbox` and `sync_position` | yes |
| **`settings`** | DataStore | UserDefaults suite in the app group | the stored selection; on iOS, the habits whose reminders are off | no | yes |
| **`onboarding`** | DataStore | A file in Application Support marked `isExcludedFromBackup` (UserDefaults is always backed up, so it cannot hold this store) | one-time prompts already raised | no | never ([§8](#onboarding-the-prompts-this-device-has-raised)) |
| **`device`** | DataStore + Android Keystore | A file in Application Support marked `isExcludedFromBackup` + the Keychain (`ThisDeviceOnly`) for `auth_token` | this install's identity, the account, sync's bookkeeping, the timer notification's state | no | never |
| **Reminder plan** (iOS only) | — | GRDB, a file excluded from backup | the notification requests planned ahead (`planned`, each with its nudge key and wording; the plan's cut) | no | never |

- **One file name on both platforms: `record.sqlite`.** iOS already uses it. Android's file is `_app` today, and Room opens only the name it is given, so without a move it would create an empty record beside the old one. So once, before Room first opens the record, Android renames `_app`, with nothing holding it open, together with any `-wal`, `-shm` or `-journal` file beside it ([§11](#the-other-stores)). "The record database" is the name everywhere else.
- **Today's `nudges.db` and `sync.db` disappear** (Android). On iOS, `sync.sqlite` disappears, and `nudges.sqlite`'s `shown` and `responses` tables give way to the record's `nudges` and `nudge_events`; its `planned` table and the plan's cut are dropped, and the plan is rebuilt in the reminder plan file the first time code runs. Nudges are now part of the record; sync's shadow copy is replaced by the outbox and the server's `oplog`.
- **iOS's reminder plan is not the record.** iOS hands a habit's coming rings to the system ahead of time as notification requests. Which requests are pending is this device's scheduling state and never syncs. Each planned ring stores its nudge key, `habit_id`, `day` and `step`, as the planner computed them, so settling writes the key Android would. Once a planned ring's time has passed, the next time the app runs it records the ring as a `nudges` row and a `shown` event, and those sync like Android's ([§10](#10-platform-differences)).

## 4. The record schema

```mermaid
erDiagram
    habits ||--o{ sessions : "habit_id"
    sessions ||--|| session_meta : "session_id"
    habits ||--o{ nudges : "habit_id"
    nudges ||--o{ nudge_events : "habit_id, day, step"

    habits {
        TEXT id PK "UUIDv7"
        TEXT name "null: not yet named"
        TEXT status "active | archived"
        TEXT reminder_time "HH:MM, local"
        TEXT snooze_duration "ISO 8601, PT15M"
        INTEGER created_at
        INTEGER updated_at
    }
    sessions {
        TEXT id PK "UUIDv7"
        TEXT habit_id FK
        INTEGER started_at
        INTEGER ended_at "null: open"
        TEXT time_zone "IANA id"
    }
    session_meta {
        TEXT session_id PK, FK
        TEXT start_source
        TEXT start_device_id
        TEXT end_reason
        TEXT end_source
        TEXT end_device_id
    }
    nudges {
        TEXT habit_id PK, FK
        TEXT day PK "YYYY-MM-DD, local"
        INTEGER step PK
        INTEGER due_at
    }
    nudge_events {
        TEXT id PK "UUIDv7"
        TEXT habit_id FK "with day, step"
        TEXT day FK
        INTEGER step FK
        TEXT kind
        TEXT device_id
        TEXT title_key "shown only"
        TEXT body_key "shown only"
        INTEGER occurred_at
    }
    outbox {
        TEXT id PK "entry UUIDv7"
        TEXT change_set "change set, JSON"
        INTEGER record_schema_version
    }
    sync_position {
        TEXT device_id PK "the install that wrote it"
        INTEGER applied_seq
        INTEGER anchor_seq
        TEXT anchor_id "entry or snapshot UUIDv7"
    }
```

`outbox` and `sync_position` link to no table on purpose: the outbox holds copies, not references, and the position names the server's log. Both belong to sync and are described there ([§9](#the-outbox), [§9](#sync-position)).

### `habits`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key. UUIDv7, minted when the habit is created; a habit from before this schema gets one from the migration ([§11](#11-migration-from-today)). |
| `name` | TEXT | yes | Null means the habit is owed a name (the seed habit before the naming step). Stored trimmed; at most 16 code points when typed; unique, ignoring case, among active habits. The same comparison is the key that matches a joining device's unused habits to the account's ([§9](#joining)). |
| `status` | TEXT | no | `active` or `archived`. Default `active`. |
| `reminder_time` | TEXT | no | The local time of day the reminder rings, as ISO 8601 `HH:MM`: 24-hour, zero-padded, no seconds, no offset (`18:30`). Written only through `LocalTime`'s ISO format, never a locale formatter, so the digits are always Latin. Zero-padding makes text order time order. Unique among active habits (the scheduling rule; a merge can break it, and the existing clash rule then moves one habit a minute, with `LocalTime` arithmetic). |
| `snooze_duration` | TEXT | no | The snooze length as an ISO 8601 duration (`PT15M`), one of the snooze choices (`NudgeConfig`). Written only through `Duration.toIsoString()`, which picks one spelling (`PT1H`, never `PT60M`); read with `Duration.parseIsoString()`, and compared as parsed values, never as text. |
| `created_at` | INTEGER | no | Instant. With `id`, the order every device shares for the clash rule. |
| `updated_at` | INTEGER | no | Instant of the last edit; equals `created_at` until one. |

- **Never deleted.** Archiving is the only removal. A trigger refuses a `DELETE`.
- **An edit writes the whole row.** The Edit dialog holds every field, so there is no partial update to merge.
- **No `account_id`.** The whole file belongs to the account in `device.account_id` once setup completes, or to nobody before; the column would hold one value forever.
- **No reminders on/off.** iOS's per-habit switch is this device's choice, kept in `settings.reminders_off_habit_ids` ([§8](#settings-backed-up-with-the-record)); Android's is the habit's channel, in system settings. Neither belongs to the habit, so the row holds neither, and no field exists for one platform's sake.
- **No channel id.** Android derives it from `id` for every habit, the channel prefix plus `id` (`nudge_h_<id>`), so when a habit's `id` changes (the migration, [§11](#the-other-stores); joining, [§9](#joining)), its reminders move to the new id's channel. **The channel reconcile deletes every habit reminder channel that is not a current active habit's**, read from the channels the system holds, so a channel left under an old id goes without anyone keeping the old id. It never syncs; iOS has no channels.
- **Time values are standard text.** SQLite has no time or duration type, so both are TEXT in their ISO 8601 forms; `:shared` parses them for both apps (Foundation has no ISO 8601 duration parser).
- **What leaves this table:** the integer `id` (a UUIDv7 becomes the key, replacing today's v4 `uuid`), `archived` (becomes `status`), `channel_id`.

### `sessions`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key. UUIDv7 minted at check-in. |
| `habit_id` | TEXT | no | References `habits.id`. |
| `started_at` | INTEGER | no | Instant of check-in. Never changes after insert. |
| `ended_at` | INTEGER | yes | Instant of the end; null while open. `ended_at >= started_at`: a write clamps an end that a changed clock puts before the start to `started_at`, a zero duration, as today's repository floors one. |
| `time_zone` | TEXT | no | IANA zone id the OS reported at check-in (`Asia/Dubai`, never an offset). Fixes the session's day and its midnight. |

- **At most one open session across all habits.** A trigger refuses a second row with a null `ended_at` (a backstop under the repository's lock, [§5](#invariants)).
- **Never deleted; the start never changes.** Triggers refuse a `DELETE` and an update of `started_at`, `habit_id` or `time_zone`.
- **The end is written once**, open to closed, guarded in the statement (`WHERE ended_at IS NULL`). The one rewrite of a closed end is a sync merge settling two closes made apart ([§9](#9-sync-on-the-device)).
- **What leaves this table:** the integer `id`, `duration` and `date_key` (both derived), `closed_by` (split into `session_meta`), `stopped_at` (renamed `ended_at`; the interval is `started_at`–`ended_at`, and check-in and check-out stay the words for the actions).

### `session_meta`

One row per session, inserted with it and updated with its end, in the same transaction.

| Column | Type | Null | Values and rules |
|---|---|---|---|
| `session_id` | TEXT | no | Primary key; references `sessions.id`. |
| `start_source` | TEXT | yes | `in_app`, `widget`, `nudge`. Null only on a session recorded before this table existed. |
| `start_device_id` | TEXT | yes | `device.device_id` of the device that checked in. `device_id` is minted at first launch, so this is null only on a session recorded before this table existed. |
| `end_reason` | TEXT | yes | `checked_out`, `day_boundary`, `handover`. Null exactly while the session is open. |
| `end_source` | TEXT | yes | `in_app`, `widget`, `timer_notification`, `session_reminder`. Set only when `end_reason` is `checked_out`, and null on a legacy row whose close predates the column. |
| `end_device_id` | TEXT | yes | The device that wrote the end; null for a close the merge derived (`handover`, or a `day_boundary` written while applying a merge). |

- **`widget`** covers every door outside the app: the home-screen widget, the Quick Settings tile, iOS's Control Center control. Product rules record them as one.
- **`nudge`** is new: a check-in that began from a habit reminder's tap. Nothing records it today, so the presence gate now carries where the check-in began, and the check-in's write records it.
- **`end_reason`** says *why* a session ended and **`end_source`** *which control* ended it; today's `closed_by` held both in one value.
  - `checked_out`: the user passed the gate and checked out.
  - `day_boundary`: the session reached its own midnight, in `time_zone`, still open.
  - `handover`: two devices each checked in while unable to reach the server; when they synced, the merge closed the earlier session at the later one's start ([§9](#9-sync-on-the-device)). It is not a check-out made on another device: that is `checked_out`, with an `end_device_id` that differs from `start_device_id`.

### `nudges`

One row per reminder ring, as the reminder schedule (the ladder) defines it. Written once, by the dispatcher on Android and by settling the reminder plan on iOS ([§10](#10-platform-differences)), and never updated (a trigger refuses it); deleted only by the retention prune and by joining ([§9](#joining)). **The key is the ring itself**, `(habit_id, day, step)`: two devices ringing the same reminder write the same key, so a merge holds one row, not two contradicting ones. No hash and no id stands in for it, so no two rings can collide. The key is all two devices must agree on: `due_at` is worked out from the habit's settings, the day and the ring's answers as the writing device knew them, so a device behind on sync (not yet holding a reminder-time edit or another device's snooze) can work out a different one. The first copy wins and the other is dropped; only retention reads `due_at` (the prune, and the drop on apply), and the ladder reads events, so that loses nothing.

| Column | Type | Null | Rules |
|---|---|---|---|
| `habit_id` | TEXT | no | Primary key with `day` and `step`. References `habits.id`. |
| `day` | TEXT | no | The local date the ring belongs to, ISO 8601 `YYYY-MM-DD`, in the ringing device's zone. |
| `step` | INTEGER | no | 0 for the day's first ring, then 1, 2… for each re-ring. |
| `due_at` | INTEGER | no | Instant the ladder made this ring due. |

- **`day` is stored, not derived.** It is the date in the ringing device's zone, and that zone is kept nowhere, so it cannot be worked out from `due_at` again; it is part of what the ring is. Two devices in different zones on one account can name the day differently around midnight and so write two rows; that edge is accepted as rare.
- **A day's rings are read by key**: `WHERE habit_id = ? AND day = ?`, through the primary key.
- **No kind column.** `Nudge` has one value (`NOT_CHECKED_IN`) today. A second kind adds the column.
- **No wording here.** What a ring said is a fact about the device that showed it, so it is on that device's `shown` event. Wording is chosen deterministically (`NudgeVoice.word`: the voice from the habit's last session day, the least recently shown title and body over 60 days, ties broken by a seed of the habit's id and the date, one wording per day), so devices that are up to date pick the same words. A device behind on sync can pick different ones, and its `shown` event records what it really displayed. The tie-break seed is the habit id's `String.hashCode()` folded with the day (`NudgeVoice.seedFor`). Kotlin does not formally promise the same hash on the JVM and on Kotlin/Native, so `NudgeVoiceTest` pins its value for a known id and day, and runs on the JVM in the required CI check and on an iOS simulator in the macOS job: a platform that hashed differently fails that test.

### `nudge_events`

Append-only: what happened to a nudge. **Each event has one author**: the device it happened on, which writes it once; every other device only copies it. So a ring shown on two devices holds two `shown` events, one per device, both true, and the minted `id` is all that keeps a copy from being inserted twice. Contrast `nudges`, where two devices write the same fact and need the natural key to land on one row.

| Column | Type | Null | Values and rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key, UUIDv7. |
| `habit_id`, `day`, `step` | TEXT, TEXT, INTEGER | no | Together, the nudge it happened to: they reference `nudges`' key. |
| `kind` | TEXT | no | `shown` (reached the tray), `refused` (the system refused the post; ends the habit's ladder for the day), `snoozed` (Snooze), `skipped` (Skip today; ends the habit's ladder for the day), `tapped` (the ring or its Check In opened the presence gate; the ladder reads it as a snooze). |
| `device_id` | TEXT | no | The device it happened on; every event is written after `device_id` exists, since today's ledger is not migrated. Kept on the event rather than in a meta table: this table is itself a log of what happened where. |
| `title_key` | TEXT | yes | `NudgeCatalog` key of the title this device displayed. Set on `shown` only, null on every other kind. |
| `body_key` | TEXT | yes | `NudgeCatalog` key of the body this device displayed. Set on `shown` only, null on every other kind. |
| `occurred_at` | INTEGER | no | Instant. |

- **Nothing updates an event** (a trigger refuses it), and only two writes delete one: the retention prune ([§4](#retention)) and joining, for a habit about to take an account habit's id ([§9](#joining)).
- **The wording rotation reads `shown` events**: every device's, over the last 60 days.
- **`tapped` counts as a snooze until a check-in.** A tap opens the gate; it checks nothing in. If the gate passes, the session records it (`start_source` `nudge`) and the day is Done, which outranks every event. If the gate is abandoned, no session is written, and the ladder rings again one snooze length after the tap, as today, rather than over the gate or wherever its backoff falls. The tap is recorded because it is the one moment the app reliably sees: an abandoned gate can end with the process killed, writing nothing. It stays its own kind, not `snoozed`, so the record never says Snooze when the user did not press it.
- **No `dismissed`.** A swipe or Clear all runs no code on either platform (Android sets no delete intent on a reminder; iOS leaves out `.customDismissAction`), so the ladder reads it as a ring left alone and keeps backing off, as today. Recording one would need a rule for what a swipe does to the ladder, a product decision.
- **A nudge's state** is the latest of its events, from every device, read with the record ([§6](#6-derived-values)). Neither the dispatcher nor the worker writes a state.
- **A ring answered on another device leaves this device's tray.** Every device rings on its own, so one ring can be posted on several. Applying a pulled page clears, from this device's tray, each posted ring whose habit's reminder day is no longer ringing: the ring was snoozed, skipped or tapped anywhere, or the habit was checked into today. Android cancels the notification; iOS removes the delivered notification by the ring's key and redoes the plan. Clearing writes no event, since the answer is already recorded on the device that gave it. A ring answered on this device is cleared by the answer itself, as today.
- **Writers:** the dispatcher (`shown`, `refused`) on Android, settling the reminder plan (`shown`) on iOS, the response receiver (`snoozed`, `skipped`), a tap or its Check In (`tapped`). The hourly worker runs the dispatcher's pass and the prune; it records nothing of its own.
- **An answer names its nudge by the key.** Every posted ring carries `habit_id`, `day` and `step`: Android in its tap and response intents (today's carry the habit and the day, not the step), iOS in the request's `userInfo`. On iOS an answer can come before the ring is settled, so answering settles that ring in the same transaction, and the event's nudge exists at commit.

### Retention

Nudges older than the wording history (60 days, `NudgeVoice.HISTORY_MS`) and their events are pruned on each device by the hourly worker. A prune writes no outbox entry: every device prunes the same window itself, and the server drops them at compaction ([`platform.md`](platform.md#retention)). Pulled rows already past the window are dropped on apply ([§9](#merge-rules-per-table)).

## 5. Integrity

What holds the record's rules: each invariant and what keeps it, the schema as SQL with its triggers, and how every type and format is held.

### Invariants

| Invariant | Held by |
|---|---|
| One open session across all habits | The repository's lock on this device; the `sessions_one_open` trigger; the server lease across devices; the merge's handover for two offline check-ins |
| Sessions never deleted; a session's start never changes | No delete in any DAO; the `sessions_no_delete` and `sessions_start_fixed` triggers |
| A session's end written once | The `WHERE ended_at IS NULL` guard; only the merge's restamp rewrites a closed end |
| Habits never deleted | No delete in any DAO; the `habits_no_delete` trigger |
| Nudges and events never updated | No update in any DAO; the `nudges_no_update` and `nudge_events_no_update` triggers |
| One sync position, written by this install | The `sync_position_one_row` trigger; the open check deletes a row another install wrote ([§9](#sync-position)) |
| Every session has its meta, and they agree | The same transaction, and so the same outbox entry, which the receiving device applies in one transaction |
| Active habits have unique names and reminder times | `HabitRules` and the clash rule, in code. A save reads the active habits from the record, checks the name and time, and writes, in one transaction, so two saves landing together cannot both pass the check (today's repository reads and writes in two steps). A merge may break either. The clash rule repairs the time. A joining device's unused habits are folded into the account's by name ([§9](#joining)); a habit with sessions cannot be, so two active habits with one name can remain, and the user renames or archives one. Not an index, since a unique index would refuse the merge that has to happen first. |
| Two devices ringing one reminder write one nudge | The nudge's key, `(habit_id, day, step)` |
| A row is never orphaned | Deferred foreign keys |
| Every value has its column's type and format | Typed code, strict decoding both ways, and the validation triggers ([§5](#types-and-formats)) |

### Schema as SQL

What Room generates for the tables of [§4](#4-the-record-schema) and the iOS migration creates, plus the triggers and foreign keys neither declares on its own.

```sql
CREATE TABLE habits (
  id TEXT NOT NULL PRIMARY KEY,
  name TEXT,
  status TEXT NOT NULL DEFAULT 'active',
  reminder_time TEXT NOT NULL,
  snooze_duration TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE sessions (
  id TEXT NOT NULL PRIMARY KEY,
  habit_id TEXT NOT NULL REFERENCES habits(id) DEFERRABLE INITIALLY DEFERRED,
  started_at INTEGER NOT NULL,
  ended_at INTEGER,
  time_zone TEXT NOT NULL
);
CREATE INDEX index_sessions_habit_id_started_at ON sessions (habit_id, started_at);
CREATE INDEX index_sessions_ended_at ON sessions (ended_at);

CREATE TABLE session_meta (
  session_id TEXT NOT NULL PRIMARY KEY REFERENCES sessions(id) DEFERRABLE INITIALLY DEFERRED,
  start_source TEXT,
  start_device_id TEXT,
  end_reason TEXT,
  end_source TEXT,
  end_device_id TEXT
);

CREATE TABLE nudges (
  habit_id TEXT NOT NULL REFERENCES habits(id) DEFERRABLE INITIALLY DEFERRED,
  day TEXT NOT NULL,
  step INTEGER NOT NULL,
  due_at INTEGER NOT NULL,
  PRIMARY KEY (habit_id, day, step)
);
CREATE INDEX index_nudges_due_at ON nudges (due_at);

CREATE TABLE nudge_events (
  id TEXT NOT NULL PRIMARY KEY,
  habit_id TEXT NOT NULL,
  day TEXT NOT NULL,
  step INTEGER NOT NULL,
  kind TEXT NOT NULL,
  device_id TEXT NOT NULL,
  title_key TEXT,
  body_key TEXT,
  occurred_at INTEGER NOT NULL,
  FOREIGN KEY (habit_id, day, step) REFERENCES nudges (habit_id, day, step) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX index_nudge_events_habit_id_day_step ON nudge_events (habit_id, day, step);
CREATE INDEX index_nudge_events_occurred_at ON nudge_events (occurred_at);

CREATE TABLE outbox (
  id TEXT NOT NULL PRIMARY KEY,
  change_set TEXT NOT NULL,
  record_schema_version INTEGER NOT NULL
);

CREATE TABLE sync_position (
  device_id TEXT NOT NULL PRIMARY KEY,
  applied_seq INTEGER NOT NULL,
  anchor_seq INTEGER NOT NULL,
  anchor_id TEXT NOT NULL
);

-- The record's invariants, held by the database under the code that already keeps them.
CREATE TRIGGER sessions_one_open BEFORE INSERT ON sessions
  WHEN NEW.ended_at IS NULL AND EXISTS (SELECT 1 FROM sessions WHERE ended_at IS NULL)
  BEGIN SELECT RAISE(ABORT, 'a session is already open'); END;
CREATE TRIGGER sessions_no_delete BEFORE DELETE ON sessions
  BEGIN SELECT RAISE(ABORT, 'sessions are never deleted'); END;
CREATE TRIGGER sessions_start_fixed BEFORE UPDATE OF started_at, habit_id, time_zone ON sessions
  WHEN OLD.started_at IS NOT NEW.started_at OR OLD.habit_id IS NOT NEW.habit_id
    OR OLD.time_zone IS NOT NEW.time_zone
  BEGIN SELECT RAISE(ABORT, 'a session''s start never changes'); END;
CREATE TRIGGER habits_no_delete BEFORE DELETE ON habits
  BEGIN SELECT RAISE(ABORT, 'habits are never deleted'); END;
CREATE TRIGGER nudges_no_update BEFORE UPDATE ON nudges
  BEGIN SELECT RAISE(ABORT, 'nudges are never updated'); END;
CREATE TRIGGER nudge_events_no_update BEFORE UPDATE ON nudge_events
  BEGIN SELECT RAISE(ABORT, 'events are never updated'); END;
CREATE TRIGGER sync_position_one_row BEFORE INSERT ON sync_position
  WHEN EXISTS (SELECT 1 FROM sync_position)
  BEGIN SELECT RAISE(ABORT, 'one sync position'); END;
```

- **Foreign keys are declared now** because every table is created fresh. Today's tables leave them out because adding one to an existing table means rebuilding it; that reason goes away here. They are **deferred**: checked at commit, so a page of pulled entries applies in one transaction whatever order its rows arrive in. A row still orphaned at commit fails the commit, and Room and GRDB roll the whole transaction back, so nothing from it is stored: an orphan is refused, never kept, and a pulled page holding one stops sync at that entry, as a bad format does. Both platforms turn enforcement on when they open the file (`PRAGMA foreign_keys = ON`).
- **Triggers are not part of Room's schema validation**, so Room tolerates them, and its exported schema does not hold them either, so the parity test cannot compare them. **Their SQL is defined once, as text in `:shared`**, and both apps run that same text: Android in its migration and its open callback, iOS through GRDB in its migrator and at open. The two platforms' triggers are identical by construction, and the schema test holds the text against the migration.
- **`sessions_start_fixed` fires only on a real change** (`OLD … IS NOT NEW …`): Room's `@Update` and GRDB's `update` write every column, so a whole-row write of a session's end names the start columns too.
- **Triggers are not deferred.** Unlike the foreign keys, each runs at its statement, so a write that passes through a refused state between statements fails. The one place this matters is a second open session arriving by sync; the merge orders its writes for it ([§9](#merge-rules-per-table)).
- **No stored day.** `date_key` is gone ([§6](#6-derived-values)); the `(habit_id, started_at)` index serves the day-range reads.

### Types and formats

**SQLite enforces no column type.** A declared type is only an affinity: an `INTEGER` column stores `'abc'` as text, and a `TEXT` column takes any text, so nothing in the schema above stops a `day` of `2025-2-1` or a `due_at` that is not a number. Every type and format is held by three guards on the devices, each catching what the one before misses; the server, by design, is not one.

1. **Typed code.** No raw string reaches a DAO or a GRDB record for a column with a format. `day` is a `LocalDate`, `reminder_time` a `LocalTime`, `snooze_duration` a `Duration`, every id a UUID type, every instant an integer, every enum its frozen key. One converter per type turns it into text, in `:shared`, so both apps write the same spelling (`LocalDate.toString()` is always ISO with Latin digits). A DAO parameter for a formatted column is never a `String`.
2. **Strict decoding, both ways.** `SyncCodec` parses every field of a change set into its type: `LocalDate.parse`, a UUID with its version checked, an enum by its key, an integer only where one is expected. A pulled entry that fails is not applied: the device keeps `applied_seq` short of it, writes `last_sync_problem` and stops, as it does for a newer schema version ([`api.md`](api.md#schema-versions)), and never skips it. The writing device runs the same check on each change set before writing it to the outbox, so a bad one fails the local transaction instead of reaching the log.
3. **Triggers in the database.** A `BEFORE INSERT` and a `BEFORE UPDATE` trigger on each table (on `nudges`, `nudge_events` and `outbox`, which are never updated, the insert one alone: the first two are refused every update by their invariant triggers, and an outbox entry is only inserted and deleted) abort a row that breaks a rule below, inside the transaction that tried to write it. This is the only guard that covers what never passes through sync: the free app's whole record, both platforms' migrations, and iOS's own Swift converters.

| Columns | Rule, in SQL |
|---|---|
| Every `INTEGER` column | `typeof(x) = 'integer'` |
| Every id: `habits.id`, `sessions.id` and `habit_id`, `session_meta.session_id` and both device ids, `nudges.habit_id`, `nudge_events.id`, `habit_id` and `device_id`, `outbox.id`, `sync_position.device_id` and `anchor_id` | A lowercase UUIDv7: `x GLOB` eight, four, `7` and three, `[89ab]` and three, then twelve of `[0-9a-f]`, joined by `-` |
| `nudges.day`, `nudge_events.day` | `date(x) IS x`, which refuses `2025-02-30` (SQLite rolls it to `2025-03-02`), `2025-13-01`, `2025-2-1` and `20251221` |
| `habits.reminder_time` | `time(x) IS x \|\| ':00' AND x < '24'`: `HH:MM`, zero-padded, a real time |
| `habits.snooze_duration` | `IN ('PT10M', 'PT15M', 'PT20M', 'PT30M', 'PT45M')`, the snooze choices (`NudgeConfig`) as `toIsoString()` spells them |
| `habits.status`, `session_meta.start_source`, `end_reason`, `end_source`, `nudge_events.kind` | `IN` the column's values, as its table lists them |
| `habits.name` | Null, or not empty |
| `sessions.time_zone` | Not empty. Whether it names a real IANA zone is checked by decoding, since SQL holds no zone list |
| `sessions.ended_at` | Null, or not before `started_at` |
| `nudge_events.title_key`, `body_key` | Null unless `kind` is `shown` |

A nullable column passes when null (`x IS NULL OR …`). One table's pair, in full:

```sql
CREATE TRIGGER nudges_valid_insert BEFORE INSERT ON nudges
  WHEN NOT (
    NEW.habit_id GLOB '[0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]-[0-9a-f][0-9a-f][0-9a-f][0-9a-f]-7[0-9a-f][0-9a-f][0-9a-f]-[89ab][0-9a-f][0-9a-f][0-9a-f]-[0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]'
    AND date(NEW.day) IS NEW.day
    AND typeof(NEW.step) = 'integer' AND NEW.step >= 0
    AND typeof(NEW.due_at) = 'integer')
  BEGIN SELECT RAISE(ABORT, 'nudges: a value breaks its format'); END;
-- No update trigger: nudges_no_update refuses every update.
```

- **Why triggers, not `CHECK` or `STRICT`.** Room cannot declare a `CHECK` constraint or a `STRICT` table on an entity, so a fresh install, whose tables Room creates from its entities, would get neither; and changing a `CHECK` means rebuilding the table. `STRICT` needs SQLite 3.37, and Android 12, the minimum, ships 3.32; even `STRICT` converts `'5'` to 5 and checks no format, so the formats would still need triggers. Triggers are created in the migration and in the open callback, like the invariant triggers, on the platform's own SQLite.
- **A new enum value** drops and recreates its table's triggers in the migration that adds it. That migration bumps the record schema version, so a device that has not updated stops at the first entry carrying the value rather than failing on it.
- **Tested on both platforms.** For each rule, a test writes one row that breaks it and expects the abort. The triggers' SQL is the one text in `:shared`; the parity test also compares foreign keys, each table's `PRAGMA foreign_key_list` against the `foreignKeys` Room exports. The migration's install-over check ([§11](#proving-it)) fails if a migrated row breaks a rule. Shared fixtures of valid and invalid change sets run through `SyncCodec` on the JVM and on iOS.

**Not the server.** It never reads the record ([`platform.md`](platform.md#1-principles)), so it checks no entry and no snapshot: validating would mean parsing every change set and would close the door to end-to-end encryption. Guard 2 on the writing device is the last check before the log, and it runs the same decoder every receiving device runs, so an entry it accepts, every device on that schema version accepts. What slips past it stops the other devices at that entry until a release that reads it ships, or an operator removes it.

## 6. Derived values

Computed in `:shared` where both apps need them; none is stored.

| Value | Derived from |
|---|---|
| A session's **duration** | `ended_at − started_at`, closed sessions only. Nothing is ever subtracted. |
| A session's **day** | The local date of `started_at` in the session's `time_zone`. |
| A session's **midnight** (the day boundary) | The start of the day after its day, in its `time_zone`. |
| A day's **net time** for a habit | The sum of the durations of that habit's closed sessions whose day is that day. Open sessions are excluded. |
| A **counted day** | A day on which the habit has a session. No target, no tier. |
| A habit's **tracking start** | The earliest day of its sessions, open ones included. |
| A day's **closes by source** (Reports, CSV) | `session_meta.end_reason` and `end_source` of that day's closed sessions. |
| A habit **owed a name** | `name IS NULL`. |
| The **selection shown** | The open session's habit if one is open; else `settings.selected_habit_id` if that habit is active; else the first active habit in shared order (`created_at`, `id`). |
| A nudge's **state** | Its latest event from any device, by `occurred_at`, then `id`. |
| A habit's **wording history** (the rotation's input) | The keys on its nudges' `shown` events over the last 60 days, from every device. |
| A habit's **reminder day** (Done, Skipped, Refused, Held, Ringing…) | The habit's nudges whose `day` is today, their events and the habit's sessions, by the rules `NudgeDay` holds today. |
| An Android habit's **channel id** | The channel prefix plus `id` (`nudge_h_<id>`), for every habit. |
| An iOS habit's **reminders on** | Its `id` is not in `settings.reminders_off_habit_ids`. |

**Reading by day without a stored day.** A habit's sessions for the local days D1 to D2 are read through the `(habit_id, started_at)` index over a window widened by the largest zone offsets, from D1's start at UTC+14 to the end of D2 at UTC−12, and then kept or dropped by their derived day. The day totals that SQL grouped by `date_key` until now are summed in `:shared` from those rows. A habit's record is small (one row per session), so the read stays cheap.

## 7. Writes

Every write is one transaction. While sync is on, it also writes **one outbox entry** holding every row it wrote; the last column lists the tables in that entry.

| Operation | Precondition | Rows written | Outbox |
|---|---|---|---|
| **Check in** | The gate passed. No session open (repository lock, then the trigger). With sync on, the lease asked first ([§9](#9-sync-on-the-device)). | `sessions` insert (open); `session_meta` insert (`start_source`, `start_device_id`) | `sessions`, `session_meta` |
| **Check out** | The gate passed. The session is open. With sync on and the session checked in on another device, the close is pushed first and committed only once confirmed, with no outbox entry ([§9](#the-lease)). | `sessions.ended_at` = now, or `started_at` if a changed clock reads earlier, where still null; `session_meta` end fields (`checked_out`, source, device) | `sessions`, `session_meta` |
| **Day boundary** | The open session's midnight has passed. | `ended_at` = its midnight; `end_reason` `day_boundary`, `end_device_id` this device | `sessions`, `session_meta` |
| **Create, edit, archive, restore a habit** | Name and reminder rules (`HabitRules`, the clash rule) | `habits` whole row, `updated_at` = now | `habits` |
| **Ring a nudge** | Android: the ladder says ring. iOS: a planned ring's time has passed, found when code next runs. | `nudges` insert, ignored if the key exists; `nudge_events` `shown`, or on Android `refused` | `nudges` (when inserted), `nudge_events` |
| **Answer a nudge** | The ring's key, carried by the notification | `nudge_events` `snoozed`, `skipped` or `tapped`; on iOS, first the ring's `nudges` row and `shown` event if it is not yet settled | `nudge_events` (and `nudges` when settled here) |
| **Select a habit** | Not locked by an open session of another habit | `settings.selected_habit_id` only | none |
| **Turn a habit's reminders off or on** (iOS) | — | `settings.reminders_off_habit_ids` only; the plan is redone | none |
| **Prune old reminders** | The hourly worker; past the 60-day window ([§4](#retention)) | `nudges` and their `nudge_events` deleted | none |
| **Join an account** | Setup's transaction ([§9](#setup)) | Matched habits' nudges and events deleted, then the habit takes the account habit's `id` and fields; the downloaded rows applied; `sync_position` inserted | this record's rows, as setup splits them |
| **Set up an account with no record** | The snapshot upload accepted ([§9](#setup)) | `sync_position` inserted | none |
| **Apply a pulled page** | — | Rows as the merge rules decide ([§9](#9-sync-on-the-device)); `sync_position` moved. Then posted rings answered elsewhere leave the tray ([`nudge_events`](#nudge_events)) | none |
| **Confirm a push** | The server returned each entry's `seq` | The confirmed `outbox` entries deleted; `sync_position`'s anchor moved | none |
| **Rejoin after a server restore** | `log_diverged` ([§9](#rejoining-after-a-server-restore)) | The downloaded rows applied; `sync_position` replaced whole, even with a lower position | this record's sessions and nudges, and its habits the server lacks or holds older |
| **Forget the account** | `signed_out`, or Cancel ([§9](#leaving)) | `sync_position` deleted; `outbox` emptied | none |
| **Open check** | Every open of the record | A `sync_position` row another install wrote deleted; the `outbox` emptied when no row is left ([§9](#sync-position)) | none |

Side effects (alarms, the service, notification channels, the widget, the reminder pass) follow the committed write, as `SessionActions` and `HabitSync` order them today.

## 8. Local key-value stores

Android's backup rules apply per file, so each store is one file with one policy. Key names follow [the naming rules](#2-naming).

### `settings`: backed up with the record

| Key | Type | Holds |
|---|---|---|
| `selected_habit_id` | string, UUIDv7 | The habit last chosen in the switcher or by a tap. A hint: what is shown is derived ([§6](#6-derived-values)). |
| `reminders_off_habit_ids` | set of strings, UUIDv7 | iOS only: the habits whose reminders the user turned off in the habit's editor on this iPhone (iOS rule 1). Absent means on. A choice of this device, not of the habit, as Android's per-habit channel is: it never syncs, so another iPhone or iPad on the account keeps its own, and an Android device keeps ringing until its channel is muted. Backed up with the record, so a restore keeps it. A habit with its reminders off still holds its reminder minute, so turning them back on never lands on another habit's. An id naming no habit is ignored. |

Both keys name habits, so both are rewritten wherever a habit's `id` changes: the migration ([§11](#11-migration-from-today)) and joining ([§9](#joining)).

### `onboarding`: the prompts this device has raised

Today's `prompt_prefs` keys, renamed to the naming rules: the tour seen, the camera disclosure seen, notifications asked, the widget page shown, the update last offered. **Never backed up or transferred, on either platform.** Each key says what this device has been shown, and a restore carries no permission grants: a restored "notifications asked" would suppress the ask and leave every notification silent, and a restored "camera disclosure seen" would skip the disclosure before the camera is asked for again. Without the store, a restored or transferred install shows the tour and the widget page once more; the naming step is still skipped, since it reads `name IS NULL` from the restored habits. Today Android lets `prompt_prefs` travel in a device-to-device transfer, on the claim that a transfer moves the grants too; nothing here depends on that claim. Today's iOS keeps these flags in `UserDefaults.standard`, which iCloud backs up and which cannot be excluded, so a restored iPhone carries them; the target keeps them in a file marked `isExcludedFromBackup`.

### `device`: never leaves this install

| Key | Type | Holds |
|---|---|---|
| `device_id` | string, UUIDv7 | This install's identity to the server and in `*_meta`. Minted at first launch; survives sign-out, never a reinstall. Not a secret, so kept in this store's file on both platforms, never in the Keychain: the file is removed with the app. |
| `account_id` | string, UUIDv7 | The signed-in account, stored at sign-in: the purchase carries it (Play's `obfuscatedAccountId`, Apple's `appAccountToken`). The record database is that account's record once setup completes ([§9](#setup)). |
| `auth_token` | string | The server's bearer token. Android: sealed under a Keystore key. iOS: a Keychain item. |
| `pending_sign_in_email` | string | The address a sign-in code was last sent to, so the code step survives the app being closed while the user reads their mail. Removed at sign-in and when setup is cancelled. Every other step of an unfinished setup is worked out, not stored ([§9](#setup)). |
| `lease_session_id` | string, UUIDv7 | The session this device was last granted the lease for. A note, not the lease: compared with the open session to know whether to ask again ([§9](#the-lease)). |
| `sync_links` | string, JSON | The root's and the account's links as last read: relation URI to `href` and `templated`. Refreshed at each launch, replaced from every account representation the device receives (the account read, the one embedded in a new token, a purchase's reply), and updated when a kept link answers `308`; rounds started in the background use it as it stands ([`api.md`](api.md#8-client-side)). Never the source of `sync:latest-snapshot`, which names one snapshot and goes stale with every new one: a device reads the account just before following it. |
| `deletion_due_at` | integer, instant | The account's pending deletion's `due_at`, as last read from the account; removed when the account shows none. Kept so a device that then meets `signed_out` can tell the user the account was deleted ([Leaving](#leaving)). |
| `last_synced_at` | integer, instant | When a round last succeeded, for the Sync screen. |
| `last_sync_problem` | string | Why the last round failed, as a stable code (`no_network`, `server_failure`, `rate_limited`, `client_error`, `snapshot_too_large`, `undecodable_entry`, `update_needed`, `not_entitled`, `signed_out`, `account_deleted`…), never words: the Sync screen words it. `signed_out` and `account_deleted` alone outlive the account they came from ([Leaving](#leaving)). Removed by the next success. |
| `timer_session_id`, `timer_started_at`, `timer_habit_name` | string UUIDv7, integer instant, string | Android only: the timer notification's cache. When Android restarts the killed foreground service, it must post within the platform's deadline, so it posts from these at once and then overwrites them from the record, which is authoritative. |
| `session_reminder_count` | integer | Android only: "Still checked in?" reminders posted for the open session. Only the first alerts; a refused post is not counted, so the reminders resume once notifications are allowed again. |
| `session_reminder_due_at` | integer, instant | Android only: when the next session reminder is armed. `AlarmManager` cannot say what is armed, so a repair puts back this instant rather than re-deriving one, which would push the reminder a full interval later. Android keeps this rule and iOS its fixed slots ([§10](#10-platform-differences)), so both session reminder keys stay. |

The day-boundary alarm needs no key: its instant is the open session's midnight, derived from `started_at` and `time_zone` ([§6](#6-derived-values)), so a repair re-arms it exactly.

`device_id` and `auth_token` must never be copied: two installs holding one device id would look like one device to every other device's merge.

**A reinstall is a new device, on iOS too.** `device_id` goes with the app's files, so a reinstall mints a new one on both platforms. The token needs one step more on iOS: Keychain items outlive the app's deletion, so a reinstalled iPhone could find its previous install's `auth_token` and come back signed in on an empty record. So at launch, a `device` store without `device_id` is a fresh install: the app removes any Keychain token before anything reads it, then mints the id, as today's `SyncStore` does. An erase-and-restore onto the same iPhone takes the same path, since this store is excluded from backup. Android needs no such step: the token's Keystore key is deleted with the app, so leftover sealed bytes could never be opened. Verify the Keychain's survival on a device before building on it.

**Verify too that a direct iPhone-to-iPhone transfer leaves the `device` file behind.** `isExcludedFromBackup` is documented for iCloud and computer backups; whether Quick Start's direct transfer honours it is unchecked. If the file travels, the new iPhone carries the old one's `device_id`, two installs look like one device to every merge, and the open check cannot tell, since the ids match. Should a device show that, `device_id` is minted alongside a Keychain item marked `ThisDeviceOnly`, which Apple documents as never moving to another device, and a `device` file without that item is treated as a fresh install: the id is minted again and the token removed. The `onboarding` file's claim to stay behind rests on the same check.

## 9. Sync on the device

The server's side is in [`platform.md`](platform.md), the calls in [`api.md`](api.md). The device finds every target by following the API's links, decoded and expanded by `:shared`'s hypermedia layer ([`api.md`](api.md#8-client-side)); it never builds a path.

### The outbox

The local changes not yet acknowledged by the server, written in the same transaction as the change they carry (the outbox pattern). **One entry is one local transaction**: its `change_set` holds every row that transaction wrote, from any table.

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key: the entry's UUIDv7. Makes a replayed push harmless. |
| `change_set` | TEXT | no | The change set as JSON, keyed by table, each holding the full rows the transaction wrote ([`api.md`](api.md#6-change-sets) gives the shape). Self-describing: nothing outside it says what it holds. |
| `record_schema_version` | INTEGER | no | The record schema version of the writer. |

- **Example.** A check-out writes one entry: `{"sessions": [ {…S1, ended…} ], "session_meta": [ {…S1's end…} ]}`. A nudge ring: `{"nudges": [ … ], "nudge_events": [ {…shown…} ]}`. A habit edit: `{"habits": [ … ]}`.
- **Rows are whole, never diffs.** Two entries for one row each carry its full state at their moment.
- **A receiving device applies an entry in one transaction**, so it replays exactly what the sending device committed: a session never arrives without its meta, a nudge never without its `shown` event.
- Read oldest first (UUIDv7 sorts by time, so the id's own time is the entry's creation and no `created_at` repeats it); deleted when the server confirms the entry.
- **Written only while sync is on.** Before setup the record has no outbox entries. **At open, unless `sync_position` holds this install's row, the outbox is emptied** ([Sync position](#sync-position)): the record file, outbox and all, travels in a backup and a device transfer, so a restored install can hold another install's unsent entries, and pushing them at its setup could put old habit copies after other devices' edits. Setup sends the record as a snapshot when the account has none, or as outbox entries when it does ([§9](#setup)).
- **An entry's change set is at most 160 KiB** ([`api.md`](api.md#4-limits)). An ordinary transaction is far smaller; only setup's push of a whole record is split across entries, never between rows that apply together ([§9](#setup)).
- Applying a change pulled from the server writes no outbox entry.

An entry's life:

```mermaid
stateDiagram-v2
    [*] --> Pending: a local write commits, sync on
    Pending --> Sent: a round pushes it
    Sent --> [*]: confirmed with its seq, deleted
    Sent --> Pending: no answer, sent again (the id makes a repeat a no-op)
    Sent --> Pending: too_large, the page is split and sent again
    Sent --> Held: not_entitled or update_needed
    Sent --> Pending: log_diverged, kept until the rejoin commits
    Held --> Pending: entitled again, or the app updated
    Pending --> [*]: the account forgotten, emptied
    Held --> [*]: the account forgotten, emptied
    Sent --> [*]: signed_out, the account forgotten, emptied
```

### Sync position

Where this device stands in the server's log: one row, in the record database, so it commits in the same transaction as the rows a page or setup writes and the outbox entries a push confirms. A crash can never leave the position ahead of or behind the rows.

| Column | Type | Null | Rules |
|---|---|---|---|
| `device_id` | TEXT | no | Primary key: the `device_id` of the install that wrote the row. |
| `applied_seq` | INTEGER | no | The log position this device has applied through. |
| `anchor_seq` | INTEGER | no | **The anchor**: the newest log position this device knows the server holds, the position the server must still hold for the restore check on every push, pull and snapshot upload to pass ([`api.md`](api.md#restore-check)). Moved by every confirmed push and every applied page. **It only moves forward** within one history of the log: a write that would set an older position keeps the row as it is, since a check-out's push and a round's push confirm separately and can commit in either order. The one exception is the rejoin, which replaces the whole row, since it starts the device on a restored server's history, where the right position is usually lower ([Rejoining](#rejoining-after-a-server-restore)). |
| `anchor_id` | TEXT | no | The id of what holds `anchor_seq`: the entry's `entry_id`, or, at a position only a snapshot covers, the snapshot's `snapshot_id`. Sent with `anchor_seq` on every push, pull and snapshot upload, so the server can say whether it still holds that position ([Rejoining](#rejoining-after-a-server-restore)). |

- **Sync is on when the row is this install's.** Setup's transaction inserts it, or setup's snapshot upload is followed by its insert; until then no round runs and the outbox stays empty. Forgetting the account deletes it and empties the outbox in one transaction.
- **The open check.** The record file travels in a backup and a device transfer; the `device` store, which holds `device_id`, does not. So at open, before anything reads the record, one transaction deletes a row whose `device_id` is not this install's and empties the outbox when no row is left. A restored install then reads as not set up, and resumes setup by the facts it holds ([Setup](#setup)).
- **Never synced, never in an outbox entry.**

### A round

**When.** A round runs when the app comes to the foreground, after a local write that wrote an outbox entry, on Android before each habit reminder decides whether to ring and on the hourly pass, and on iOS when the server's silent ping arrives. **One round at a time**: a trigger that comes while a round runs marks one more round to follow it, so triggers never stack.

**An iPhone registers for pings** (`sync:push-registration`, [`api.md`](api.md#devices)) when setup completes, whenever iOS hands it a new APNs token, and at each launch while sync is on. The launch's registration is one small request that changes nothing when the token is unchanged, and it restores a registration a server restore lost. Android registers none.

1. **Push.** Send the outbox oldest first, in pages, each with `anchor_seq` and `anchor_id`; in one transaction, delete the entries the server confirms and move the anchor to the newest one. A push whose answer was lost is sent again; the entry id makes the second one a no-op.
2. **Pull.** Fetch the log after `sync_position.applied_seq`, apply each page in one transaction (each entry's rows by their table, with the rules below), and move `applied_seq`, and the anchor to the page's last entry, in the same transaction, as `sync_position`'s row. Each pull also sends the anchor. **Entries this device wrote are applied like any other, except their habits**: this device already holds those copies or newer ones, and habits are the one order-sensitive rule. Their sessions, nudges and events go through order-free rules, so applying them is a no-op unless this device never committed them, as when a check-out's push lost its answer ([The lease](#the-lease)).
3. **Side effects**, after each committed page: re-arm alarms for a session opened or closed, apply habit changes to channels and reminders, clear reminders answered on another device, redraw the widget.
4. **Snapshot.** When a push reply asked for one (its `sync:snapshot-due` link, [`api.md`](api.md#log)) and the outbox is now empty, upload the record as of `applied_seq`, with the anchor, which the server checks as on a push. The gzip-compressed record goes up in parts of at most 2 MiB, then the snapshot is stored ([`api.md`](api.md#snapshots)). A `snapshot_stale` refusal means another device uploaded first; the upload is dropped. An `upload_incomplete` sends the parts again, once per round.

A refusal or a stop ends the round where it happens, and `last_sync_problem` records it; nothing already committed is undone.

```mermaid
flowchart TD
    T(["Trigger"]) --> R{"A round already running?"}
    R -->|yes| M(["Mark one more round after it"])
    R -->|no| P["Push the outbox, oldest first, in pages"]
    P -->|too_large| SP["Split the page"] --> P
    P -->|all confirmed| L["Pull the next page after applied_seq"]
    L -->|a page| A["Apply it in one transaction, move applied_seq"] --> X["Side effects"] --> L
    L -->|no more pages| W{"snapshot due, and the outbox empty?"}
    W -->|yes| UP["Upload a snapshot at applied_seq"] --> D
    W -->|no| D(["Done: last_synced_at written; run again if marked"])
    P -->|a refusal or a stop| S(["Stop, by its cause: table below"])
    L -->|a refusal or a stop| S
```

| Cause | Where | What the device does |
|---|---|---|
| Unreachable, or a server failure | Any request | Stops; the next trigger retries. An unsent entry stays in the outbox |
| `signed_out` | Any request | Forgets the account ([Leaving](#leaving)) |
| `not_entitled` | Any request | Pauses rounds and records `not_entitled`. On a device that was set up, the Sync screen says the purchase is no longer valid (refunded or revoked by the store) and then offers the purchase step; on one never entitled, it shows the purchase step alone. The outbox keeps filling. Rounds resume once an account read shows `entitlement` other than `none`: the read at each launch, or the account a purchase's reply carries |
| `update_needed` | Any request | Pauses rounds and asks for an update. Rounds resume on the first launch of a newer build |
| `rate_limited` | Any request | Stops as if unreachable, and holds the next round for the time the refusal's `Retry-After` gives. The outbox is kept. Catching up and rejoining make many calls, so a busy device can meet it |
| `too_large` | Push | Splits the page and sends again; a single entry never exceeds the limit, since the outbox caps each at 160 KiB |
| `too_large` | Snapshot upload | The record is past the snapshot cap ([`api.md`](api.md#4-limits)): drops the upload and records `snapshot_too_large`, and uploads no snapshot again until it runs a newer build, however often a push reply asks, since the same record would only be refused again. Sync carries on; compaction stops until a release raises the cap |
| `upload_incomplete` | Snapshot upload | Sends its parts and stores again, once in the round; a second one stops the round as if unreachable |
| `bad_request` | Any request | A client bug: stops, records `client_error` and keeps the outbox. The next trigger tries again, but the round never loops on it within itself |
| `log_trimmed` | Pull | Catches up from the snapshot ([Catching up](#catching-up)) |
| An entry newer than this build, or one it cannot decode | Pull | Stops short of it ([Catching up](#catching-up)) |
| `log_diverged` | Any request | The server no longer holds this device's anchor: it was restored from a backup. Rejoins ([Rejoining](#rejoining-after-a-server-restore)); a push refused this way stored nothing, so the outbox is kept |

### Merge rules, per table

| Table | Rule |
|---|---|
| `habits` | **The later entry in server order wins**, whole row. A pulled habit that also appears in a pending local outbox entry is skipped (the outbox is a handful of entries, so finding it means parsing their change sets): the local entry is pushed later and so wins everywhere. After applying, the clash rule separates reminder times, in shared order (`created_at`, `id`). **The repair writes no outbox entry and leaves `updated_at` alone**: it is a pure function of the merged habits, so every device makes the same one, and a device joining from a snapshot or the log makes it again. |
| `sessions` with `session_meta` | Merged together per session id, since every entry that holds one holds the other. **Order-free, as `SyncMerge` does today**, because a close's meaning outranks its arrival. Start fields are fixed by the first copy. A closed copy beats an open one. Two closes: a `checked_out` close beats `day_boundary`, which beats `handover`; then the close made on the device that checked in (it may close offline and so holds the veto); then the earlier end; then the lower `end_device_id`, a null one first, so the order is total and every device keeps the same close (two devices that each wrote the day boundary for a session neither checked in tie on everything else). A losing device rewrites its end and end meta (the restamp). Then, if two or more sessions are open, every one but the latest hands over (below). |
| `nudges` | **The first copy wins**: insert, ignored if the key exists. A row whose `due_at` is already past the retention window is dropped, not inserted. |
| `nudge_events` | Insert, ignored if the id exists. A row whose `occurred_at` is already past the retention window is dropped, not inserted, and so is one whose nudge is neither on this device nor in the same entry: server order puts a nudge before any event that names it, so a missing nudge is one this device pruned. |

Each rule as a matrix, so every combination has an answer.

**Habits**, for one `id`:

| This device holds | Result |
|---|---|
| No copy | The incoming row is inserted |
| A copy, no edit of its own waiting | Replaced, whole row: anything pulled is later in server order than what this device applied |
| A copy with an edit still in its outbox | The incoming row is skipped; the local edit is pushed later and wins everywhere |
| Its own entry, coming back | Skipped: this device already holds that copy or a newer one. The position still moves |
| A copy whose habit has the open session here, and the incoming row archives it | **Decided: the archive applies.** The open session stays open and checks out normally, the switcher stays locked to it until then, and the habit leaves the list once the session closes. `HabitWrites` refuses to archive the running habit on the device running it; another device, offline, cannot see that session |

After the rows apply, the clash rule separates reminder times. Two active habits can end up with one name (two devices renamed different habits alike offline); they stay, and the user renames or archives one.

**Sessions**, for one `id`:

| This device holds | Incoming open | Incoming closed |
|---|---|---|
| No copy | Inserted open, then the open-sessions rule below | Inserted closed |
| Open | No change | Closed by the incoming close: the timer and the session's alarms stop here too |
| Closed | No change: a closed copy beats an open one | The two closes ranked, below; if the incoming one wins, this device restamps its end and end meta |

**Two closes of one session**, ranked by the first step that tells them apart:

| Step | The winning close |
|---|---|
| 1 | By reason: `checked_out`, then `day_boundary`, then `handover` |
| 2 | The one made on the device that checked in |
| 3 | The earlier end |
| 4 | The lower `end_device_id`, a null one first |

**Open sessions of different ids**, after a page applies:

| Open | Result |
|---|---|
| One, or none | No change |
| Two or more (devices that checked in offline) | Sorted by start, each but the latest closes at the next one's start as `handover`, or at its own midnight as `day_boundary` if that comes first, with a null `end_device_id`. The latest stays open |

**Decided: overlapping closed sessions are kept.** Device A, offline, checks out S1 at 10:30; device B, offline, checked S2 in at 10:00. S1 already holds a real close, so no handover applies, and the two intervals overlap; if both belong to one habit, 10:00–10:30 counts twice in that day's total. It needs two devices offline at once, and nothing is ever subtracted from an interval, so the merge never clips one.

**Nudges and events:**

| Incoming | This device | Result |
|---|---|---|
| A nudge | Key absent, inside the 60-day window | Inserted |
| A nudge | Key present | Ignored: the first copy wins |
| A nudge | Past the window | Dropped |
| An event | Id absent; its nudge here or in the same entry; inside the window | Inserted |
| An event | Id present | Ignored |
| An event | Past the window, or its nudge neither here nor in the entry (this device pruned it) | Dropped |

**Closes before inserts.** The merge works out a page's result first, then writes it closing before inserting: when another device's open session arrives while this device has its own, the handover close is written before the second open row is inserted, since `sessions_one_open` checks each insert at once. Setup's transaction writes the same way.

**Why old reminder rows are dropped on apply.** Each device prunes nudges and events past the 60-day window, and the foreign keys hold. A device that was offline longer than that can push an event for a nudge every other device has pruned; inserting it would fail the foreign key and roll back the whole page, so no later entry could ever apply. Dropping rows past the window, which the prune would delete anyway, keeps every page applicable.

The session rule reads `session_meta` (`end_reason`, the devices). Meta commits in its core row's transaction and so travels in the same entry: a merge never sees a session without its meta.

### The lease

With sync on, a check-in first asks the server for the lease on the new session ([`api.md`](api.md#leases)). A refusal stops the check-in and says which habit is running on which device. **No answer is not a refusal**: an unreachable server never blocks a check-in, the first round that reaches it asks again for an open session this device checked in, unless `lease_session_id` already names it, and if another device checked in meanwhile, the merge's handover settles it. A device that did not check in pushes its check-out before committing it, then releases the lease (below). A session restored from a backup onto a new install keeps the old install's `start_device_id`, so once sync is set up, the new install checks it out through the server, never offline.

| Action | Device | Online | Offline |
|---|---|---|---|
| Check in | Any | Asks for the lease. Granted: checks in. Refused (`lease_held`): the check-in is refused, naming the habit and the device it runs on, unless this device's record shows the held session closed, a release that was lost: it then takes the lease over ([`api.md`](api.md#leases)) and checks in. A takeover answered `lease_changed` decides again: refused, naming the device, if another now holds the lease; asked for again plainly if none does | Checks in. The first round that reaches the server asks for the lease. Refused then, the session stays open, and the handover settles it once the other device's session arrives |
| Check out | The one that checked in | Checks out, pushes the close, releases the lease | Checks out; the next round pushes the close and releases |
| Check out | Any other, including a new install holding a restored session | Builds its close as an entry and pushes it before writing anything. With no answer, it sends the same entry once more: if the first landed, the server returns its stored `seq`. Confirmed: commits the close here in one transaction with no outbox entry, moving the anchor, then releases. The close is committed through the session merge rule, not the open-row guard, so a close that arrived while the push waited is ranked against it, as every device ranks them. Still no answer: refused, as offline; should the push have landed after all, the next pull brings the close back and commits it here | **Decided: refused**, saying to connect to check out here, or to check out on the device that checked in |

The lease expires at the session's own midnight, when the day boundary closes the session anyway.

**A refusal during a gated write.** The lease request at check-in and the push before another device's check-out can meet the refusals a round meets. **A failure of sync never traps a session**: a refusal that ends sync lets the write go ahead locally, and any other is read as no answer.

| Refusal | Check in | Check out on a device that did not check in |
|---|---|---|
| `signed_out` | Forgets the account, then checks in with sync off | Forgets the account, then checks out here with sync off |
| `not_entitled`, `update_needed` | Goes ahead as if offline; the lease is asked for once sync resumes | Refused, as if offline: check out on the device that checked in |
| `log_diverged` | Not returned: the lease request carries no anchor. The next round's push or pull meets the restore and rejoins | Refused, as if offline; the round rejoins, and the user can try again |

### Setup

```mermaid
flowchart TD
    S(["Sign in: account_id and auth_token stored"]) --> E{"Entitled?"}
    E -->|no| PU["Purchase step"] --> E
    E -->|yes| H{"Does the account hold a record?"}
    H -->|no| UP["Upload this record as a snapshot"]
    UP -->|accepted| DONE(["sync_position written: sync is on"])
    UP -->|account_has_record| H
    H -->|yes| DL["Download the snapshot and the log after it; apply nothing"]
    DL --> SE{"Anything of its own to merge?"}
    SE -->|yes| PV["Merge preview"]
    SE -->|no| TX
    PV -->|confirmed| TX["One transaction: match habits, apply the rows, write the outbox entries, insert sync_position"]
    PV -->|declined| CAN(["Cancel: forget the account, keep the record"])
    TX --> DONE
    TX -.->|"a crash before the commit"| DL
```

"Anything of its own to merge" is no when this record holds no sessions, as on first run's join, or when the account's snapshot is this device's own with nothing after it in the log. Cancel is open at every step before `sync_position` is written, and leads where a declined preview does.

- **Setup on a device with a record**: sign in, store `account_id` and `auth_token`, then one of two paths, by whether the account holds a record:
  - **The account holds none**: upload this record as a snapshot ([`api.md`](api.md#snapshots)) and insert `sync_position`: `applied_seq` and `anchor_seq` the snapshot's `through_seq`, `anchor_id` the `snapshot_id` this device minted for the upload. A crash between the accepted upload and the insert leaves the device not set up; it resumes, finds the account holding a record (its own snapshot), and joins it. If the upload is refused as `account_has_record`, another device set the account up meanwhile: the device checks the account again and takes the other path. **If it is refused as `too_large`** (a record past the snapshot cap), the device pushes the record instead, as entries split at 160 KiB the way the other path splits them, sent directly rather than through the outbox, which stays empty until setup completes. The first page goes without an anchor and is accepted only while the account holds no record, so another device that set the account up meanwhile turns it into `account_has_record`, and the device takes the other path; each later page carries its last confirmed entry as the anchor; once every push is confirmed, it inserts `sync_position` with `applied_seq` 0 and the anchor at its last confirmed entry, and its first round pulls its own entries back, which apply as no-ops. Interrupted, it resumes to find the account holding a record, its own partial push, and joins it by the other path, which pushes the rest.
  - **The account holds one**: first download the account's snapshot and the log after it, without applying anything. The download is bounded, since a snapshot is asked for every 1,000 entries or 1 MiB ([`platform.md`](platform.md#joining-with-a-snapshot)). Match this device's unused habits against the downloaded habits ([Joining](#joining)). Then **one local transaction** rewrites the matched habits, applies the downloaded rows by the merge rules, writes this record's rows into outbox entries split to stay within the 160 KiB entry limit ([`api.md`](api.md#4-limits)), and inserts `sync_position`: `applied_seq` the last downloaded position, and the anchor the last downloaded entry, or the snapshot when the log after it was empty. **The split never separates rows that apply together**: each session stays with its meta and each nudge with its events, and habits come in the first entries, since a receiving device drops an event whose nudge is in neither its record nor the same entry. A crash before the commit leaves nothing done, and setup resumes at the download.

  Sessions and nudges go into the outbox whole: their merge rules make copies the account already has harmless. **Habits go only if the account does not hold their `id`**, so an adopted habit is never pushed back: habits are whole-row last-writer-wins, and a copy pushed after another device's edit would undo that edit. **Setup completes when `sync_position` is inserted**, by that transaction or after the uploaded snapshot; until then no round runs and the outbox stays empty, and nothing this device holds is lost by an interrupted setup.
- **An unfinished setup resumes at a step worked out from facts**, never a stored step that could disagree with them. Cancel signs the device out and forgets the account ([Leaving](#leaving)).

  | What the device holds | Step |
  |---|---|
  | No token, no `pending_sign_in_email` | Email |
  | No token, `pending_sign_in_email` | Code, showing that address |
  | A token; the server says not entitled (the account's `entitlement` is `none`; it answers `has_record` too) | Purchase |
  | A token, entitled; the account holds a record | The download, then the merge preview until confirmed, then setup's transaction. The preview is skipped when this device's record holds no sessions, as on first run's join: there is nothing of its own to merge. It is skipped too when the account's snapshot is this device's own and the log after it is empty: an upload accepted just before a crash, which the record already holds |
  | A token, entitled; the account holds none | Finishes by itself: uploads the snapshot |
  | This install's `sync_position` row | Done: sync is on |

  **The purchase step offers this app's own store only**, never the other store, its price or the other platform's name ([`platform.md`](platform.md#purchases-and-entitlement) gives the rule). On iOS, Restore purchase sits on the purchase step and in Settings.

  A purchase settled in the background needs no step to catch up: the next resume reads an `entitlement` other than `none`. Settling happens in two places. The server registers a purchase that completes later (a slow Play payment, Apple's Ask to Buy) when the store notifies it. And the app, at each resume while `entitlement` is `none`, sends any `sync_lifetime` purchase its store holds (`PurchaseSettler` today), then acknowledges it (Play) or finishes it (Apple) once the server holds it ([`api.md`](api.md#purchases)).
- **First run's join is worked out the same way** (today's `first_run_join` flag goes). On a fresh install the naming page offers "Sign in to sync" ([`../first-run.md`](../first-run.md)). First run shows the join screen in place of naming **while a habit is owed a name and a setup is unfinished** (`pending_sign_in_email` or a token, and no `sync_position` row). First run puts naming ahead of every other screen, so no setup can start from Settings while a habit is unnamed, and these two facts can only mean a join begun from the naming page. Back cancels the setup, so naming returns. A completed join inserts `sync_position`, and the seed habit takes an account habit's name ([joining](#joining)), so naming is not owed either. When the account has no active habit to give, or no record at all (setup then completes by uploading the snapshot), naming is still owed and comes next.
- **Decided: declining the merge preview is Cancel.** The device signs out, forgets the account and keeps its record ([Leaving](#leaving)).
- **A refusal at one of setup's steps** keeps the device on that step ([`api.md`](api.md#codes) words each code):

  | Step | Refusal | What the device does |
  |---|---|---|
  | Email (asking for a code) | `rate_limited` | Says how long to wait before asking again, from `Retry-After` |
  | Code | `bad_code` | Asks for the code again |
  | Code | `code_expired` | Offers to send a new code to the same address; `pending_sign_in_email` is kept |
  | Purchase | `purchase_invalid` | Says the purchase was not confirmed, and stays on the purchase step |
  | Purchase | `purchase_claimed` | Says the purchase belongs to another sync account and offers to sign in with that email instead: Cancel, then setup from the email step |
  | Purchase | Unreachable, or a server failure (the store did not answer) | Keeps the purchase unacknowledged and sends it again on the next try or resume; Play refunds only after three days, and the server acknowledges as soon as it holds it |
  | Any step | `update_needed` | Asks for an update; setup resumes from its facts on the newer build |
  | Any step | Unreachable | Says so and stays; the step is retried when the user tries again |
- **No rows change at sign-in.** The record belongs to the account because the `device` store says so (`account_id`, once setup completes); nothing is stamped on the rows.

### Joining

**A joining device's unused habits take the account's habits** instead of joining as duplicates (today's `SyncJoin` does this for the seed habit alone). "Unused" means an active habit with no sessions. Each is matched against the latest copies of the habits in the downloaded snapshot and log, before any of it is applied, in this order:

1. **Named, and an active account habit has the same name** (trimmed, ignoring case, as the name rule compares): it takes that habit's `id` and every field (the oldest in shared order, should the account hold two of that name). The account's row wins because it is the record other devices already hold.
2. **Unnamed** (the seed habit, owed a name because first run's join comes before the naming step): it takes the account's oldest active habit, in shared order (`created_at`, `id`), that this device does not hold and no other local habit has taken.
3. **Otherwise** it joins the account as its own habit.

A habit with sessions is never matched: its sessions name its `id`, and a session's `habit_id` never changes. This is the one place an `id` changes (principle 3). The matches commit in setup's one transaction, ahead of the downloaded rows: for each matched habit, its nudges and their events are deleted first, since they are this device's reminder history for a habit about to become another one, and then the row takes the account habit's `id` and fields, so the downloaded copy of that habit applies over it as the same row. With no sessions and no nudges pointing at an old id, the foreign keys hold. After the commit, the `settings` keys naming an old id are rewritten to the new one: `selected_habit_id`, and on iOS `reminders_off_habit_ids` (an adopted habit keeps the choice this iPhone made for it). If the app stops first, the selection falls back as [§6](#6-derived-values) derives it and the reminders read as on, and Android's channel reconcile drops the old ids' channels ([`habits`](#habits)).

**After the commit, reminders naming an old id are cleared.** Android cancels the posted reminders of every matched habit; iOS removes the pending and delivered requests that name one and rebuilds its plan. Each carries the old id in its key, so answering one would write an event for a nudge that no longer exists, which the foreign key refuses.

| This device's habit | The account has an active habit of the same name | The account has an active habit this device lacks, not yet taken | Neither |
|---|---|---|---|
| Already the account's (same `id`, from an earlier setup) | Merged by the habit rule; never matched | Merged by the habit rule | Merged by the habit rule |
| Has sessions | Joins as its own habit; two active habits can share the name until the user renames one | Joins as its own habit | Joins as its own habit |
| Unused, named | Takes that habit's `id` and fields (the oldest of that name) | Joins as its own habit | Joins as its own habit |
| Unused, unnamed (the seed) | Has no name to match | Takes the oldest such habit, in shared order | Joins as its own habit; naming is still owed |

### Leaving

- **Forgetting the account**, on `signed_out` (the device was removed, its token revoked, or the account deleted) or on Cancel, deletes `sync_position` and empties the outbox in one transaction, then removes `auth_token`, `account_id`, `lease_session_id`, `last_synced_at`, `last_sync_problem`, `pending_sign_in_email`, `sync_links` and `deletion_due_at`. Deleting `sync_position` is what makes the device read as not set up. It keeps `device_id` and the whole record. Signing in again later is a new setup on a device with a record.
- **Decided: a device that was set up says why sync stopped.** On `signed_out` once set up, forgetting the account sets `last_sync_problem` to `signed_out` in place of removing it (`account_deleted` when the device last saw a deletion pending, below). The Sync screen, otherwise the not-set-up intro, then says sync stopped on this device (it was removed from the account, signed out, or the account was deleted: the server does not say which) and offers to sign in again, which is a new setup. The key goes when a setup starts or the user dismisses the note. No notification: the record on the device is untouched, so nothing is urgent. Cancel during setup leaves no note.
- **Deleting the account** starts in the app: "Delete account" on the Sync screen, whenever the device holds a token. The app says what goes (the server's copy of the record and the account) and what stays (this device's record, and the purchase, which Restore purchase on a new account claims), asks for device unlock (`DeviceUnlock`, the presence gate's fallback), then sends `PUT sync:deletion-request`. As at the gate, it is never a dead end: with no usable unlock it offers **Set up screen lock**, with a **Not now** exit, and never skips the check ([`../product-rules.md`](../product-rules.md)) ([`api.md`](api.md#deletion-request)).
  - **While pending**, every device of the account shows "Your sync account will be deleted on <date>" with Cancel (`DELETE sync:deletion-request`), from the deletion embedded in the account, and syncs as before. Each keeps the date as `deletion_due_at`.
  - **Once the server carries it out**, seven days on, each device meets `signed_out`. One holding a `deletion_due_at` that has passed forgets the account as above, but records `account_deleted` in place of `signed_out`, and the Sync screen says the sync account was deleted. Before that date, a `signed_out` (the device removed, say, after a cancel it never saw) reads as the generic one. It keeps its record and can set up again under any address.
  - A static page on the marketing site tells those without the app how to ask by mail ([`platform.md`](platform.md#account-deletion)); the app does not link to it, since its own button is the way in.
- **Unsent entries are dropped with the outbox.** At the next setup, sessions and nudges are sent again whole, so none is lost. A habit edit that never reached the server is lost when the account holds that habit, since setup pushes only habits the account lacks; so is an edit made while signed out.
- **Removing another device** from the Sync screen's device list: `not_found` means it was already removed, so the list refreshes. The app never offers removing the device it runs on, so it never sends the `bad_request` that would refuse it.
- **Sync cannot be turned off** once set up, as today. If switching accounts on one install is ever allowed, the record is wiped or kept in one file per account; owner columns are never added to rows.

| Trigger | During setup | Once set up |
|---|---|---|
| Cancel, or a declined merge preview | Signs out (the token is revoked) and forgets the account | Not offered: sync cannot be turned off |
| `signed_out`: the token revoked, the device removed from another device, or the account deleted | Forgets the account | Forgets the account and says why sync stopped, or that the account was deleted when it last saw a deletion pending; unsent entries are dropped |
| The device removed while it holds the lease | — | The lease lasts until its expiry. Another device can still check the session out (it pushes the close, then releases) and then check in |

### Catching up

| Situation | Seen as | What the device does |
|---|---|---|
| A new device, no record of its own | Setup on an account that holds a record, no sessions here | Applies the latest snapshot, then the log after it; when the account has no `sync:latest-snapshot` link, no snapshot exists yet, and it pulls the log from 0. It never needs another device to be alive |
| Behind the retained log, after a long time offline | `log_trimmed` | Pushes its outbox, reads the account for its current `sync:latest-snapshot` link, applies that snapshot by the merge rules, as it would a long page, never replacing its record, and pulls the log after the snapshot's `through_seq`. The applying transaction moves `sync_position`: `applied_seq` to the snapshot's `through_seq`, and the anchor to the snapshot's `through_seq` and `snapshot_id` when that is newer |
| An entry or a snapshot newer than this build | Its `record_schema_version` above this build's | Stops before it, keeps `applied_seq` short of it, and tells the user to update. Older ones are read through the migrations' mapping |
| An entry it cannot decode | Strict decoding fails ([§5](#types-and-formats)) | Stops before it, keeps `applied_seq` short of it, and records `undecodable_entry`; never skips it |
| The server restored from a backup | `log_diverged` on a push or a pull | Rejoins, below |

### Rejoining after a server restore

The platform database can be restored to an earlier point in time ([`platform.md`](platform.md#backups-and-restores)). Everything the server wrote after that point is gone: log entries, snapshots, leases, enrolments, purchases. Devices still hold the rows from the lost entries, and the server will hand the lost `seq` numbers to new entries.

**How a device notices.** Every push, pull and snapshot upload carries the anchor, as the `anchor_seq` and `anchor_id` of its URI. The server checks that its entry at that position has that `entry_id`, or its snapshot there that `snapshot_id`; when neither does, or the position is past `latest_seq`, it answers `log_diverged` and stores nothing. Ids are minted by devices and never reused, so the check holds however many new entries took the lost numbers, and the server keeps every entry's position and id after its change set is cleared ([`platform.md`](platform.md#retention)). A device whose anchor predates the restore point holds nothing the server lost; its check passes and it carries on.

| Before the restore, the device | Its anchor after the restore | Answer |
|---|---|---|
| Applied or pushed nothing after the restore point | Still on the server | Passes |
| Applied entries the restore lost | Past `latest_seq`, or a different entry there | `log_diverged` |
| Pushed an entry the restore lost, and had not pulled since | Its own entry, gone | `log_diverged` |
| Uploaded the account's first snapshot, which the restore lost | That snapshot, gone | `log_diverged` |

**The rejoin** is setup's path for an account that holds a record ([Setup](#setup)), without signing in and without the merge preview: download the snapshot and the log after it, sending no anchor; then **one transaction** applies the downloaded rows by the merge rules, writes outbox entries holding every session with its meta and every nudge with its events, and each habit the server lacks or holds with an earlier `updated_at` than this device's copy, replaces `sync_position` whole from the download, even where that moves the anchor back, and removes `lease_session_id`, so the next round asks again for the lease of a session open here. Entries already waiting in the outbox stay ahead of the new ones. When the account holds no record at all, the device uploads its record as a snapshot instead, as setup does; `account_has_record` then means another device rejoined first, and it takes the other path.

- **Nothing marks a rejoin in progress.** Until its transaction commits, every push and pull meets `log_diverged` again, so an interrupted rejoin starts over.
- **Copies the server already holds are harmless**: the merge rules ignore duplicate sessions and nudges.
- **A habit edit after the restore point survives**, because the rejoin pushes a habit whose copy here is newer than the server's, which setup does not. Two devices that each edited the same habit in the lost window without seeing the other's edit both push their copy, and the one pushed last wins, whichever edit is newer. Accepted as rare: it needs a restore, and two unsynced edits of one habit inside the lost window.
- **What no device holds is lost**, such as rows only a device that never returns had pulled.
- **The rest of the server's loss shows up on its own**: a device enrolled after the restore point gets `signed_out` and signs in again, which is a setup; a purchase recorded after it gets `not_entitled` and is restored from the store: Restore purchase sends the store's proof to the server again ([`api.md`](api.md#purchases)).

### What never syncs

The `settings`, `onboarding` and `device` stores, so the selection and iOS's per-habit reminders on/off stay with each device; the outbox and `sync_position`; Android's channel ids; iOS's reminder plan; the timer notification's state.

## 10. Platform differences

| Concern | Android | iOS |
|---|---|---|
| Record database | Room (KSP), entities and DAOs; schema exported to `android/schemas/` | GRDB `DatabaseQueue` with a `DatabaseMigrator`; same tables, held to Android's schema by the parity test, and the same triggers, from the text in `:shared` |
| Where the record lives | App data | App group container, so the widget and the Live Activity read it (read-only) |
| Key-value stores | DataStore Preferences, one file per store | `settings`: a UserDefaults suite in the app group. `onboarding` and `device`: files in Application Support marked `isExcludedFromBackup`, since UserDefaults is always backed up. The Keychain for `auth_token` |
| Secrets | `auth_token` sealed under an Android Keystore key | `auth_token` a Keychain item, `ThisDeviceOnly`, so it never reaches another device; a token left by a previous install is removed at launch ([§8](#device-never-leaves-this-install)) |
| Backup | `data_extraction_rules.xml`: the record and `settings` travel; `onboarding` and `device` never, in cloud backup or device transfer | The record and `settings` travel; `onboarding`, `device` and the reminder plan are excluded (`isExcludedFromBackup`) |
| Notification channels | Derived per habit; never stored in the record | None |
| A habit's reminders off | Its channel, turned off in system settings; no in-app switch | The switch in the habit's editor, kept in `settings.reminders_off_habit_ids`; the planner plans no ring for a habit in it. Both are per device and never sync |
| Session reminders ("Still checked in?") | Each armed two hours after the last one fired; the next instant and a count kept in the `device` store | Fixed slots from check-in (+2 h, +4 h… before midnight, `SessionSchedule.remindersAhead`), derived from `started_at`; the first is told apart by its instant. Each platform keeps its own rule |
| Reminder rings | Posted as they come by one checkpoint alarm; Android syncs before each ring decides | Planned ahead as notification requests (the reminder plan); the server's silent push prompts a sync |
| A ring's `shown` event | Observed: the dispatcher writes it as it posts the ring, or writes `refused` when the system refuses the post | Inferred: when code next runs, every planned ring whose time has passed is recorded as `shown` with its planned wording. It can reach other devices hours after the ring, and it is recorded even when iOS did not deliver it (notifications turned off after planning). The app never sees a refused post, so iOS writes no `refused` |

## 11. Migration from today

Shipped today: Android's record (`_app`) at **version 2** (`main`) and iOS 1.0's `record.sqlite`. Version 3 (the session `uuid`) and all of sync exist only on the unreleased v5.0 branch, so no user holds them, and version 3 can be redefined as this schema.

### Android record 2 → 3

Build the new tables beside the old, copy, drop the old, in one migration:

| Today | Target |
|---|---|
| `habits.uuid` (v4) | `habits.id` = a new UUIDv7 per habit, its time taken from `created_at`, so every id in the record is a v7. Rewritten in place, in this migration, everywhere a habit is named: `sessions.habit_id`, `settings.selected_habit_id`, and the `reminder_prefs` lookup below (by the old uuid). Safe because sync never shipped, so no other device or server holds the old ids. The integer id goes. |
| `habits.archived` | `status`: `archived` when 1, else `active` |
| `habits.name` | Trimmed; blank becomes null, owed a name |
| `reminder_prefs` minute of day and snooze minutes, keyed by uuid | `reminder_time` as `HH:MM`; `snooze_duration` as an ISO 8601 duration written by `toIsoString()` (30 minutes is `PT30M`). Unset, or not one of the choices: the default, `PT10M`, as `NudgeConfig` already reads such a value |
| `habits.created_at` | `created_at`; `updated_at` = `created_at` |
| `habits.channel_id` | dropped; every habit's channel is derived from its id. The seed habit's `nudge_channel` is retired ([below](#the-other-stores)) |
| `sessions` (a v2 row has no uuid) | `sessions.id` = a new UUIDv7 per row, its time taken from `started_at` so ids sort by start; `habit_id` = the habit's new id |
| `stopped_at` | `ended_at`; one before `started_at` (a changed clock) becomes `started_at`, the zero duration today's row already holds |
| `duration`, `date_key` | dropped (derived) |
| `session_zone_prefs` (the open session only) | `time_zone` of the open session |
| Closed sessions' zone (never recorded) | `time_zone` = the device's zone at migration. **Lossy, accepted**: a session recorded in another zone keeps its `date_key` today but derives a different day. Working a zone out from `date_key` was the alternative, and it would only be a guess at the zone. |
| `closed_by` `in_app`, `widget`, `timer_notification`, `session_reminder` | `end_reason` `checked_out`, `end_source` the same value |
| `closed_by` `day_boundary` | `end_reason` `day_boundary`, `end_source` null |
| `closed_by` null on a closed row (before the column) | `end_reason` `checked_out`, `end_source` null |
| (nothing) | `start_source`, `start_device_id`, `end_device_id` null |
| `app_state.selected_habit_id` | `settings.selected_habit_id`, the habit's new id; the table is dropped. `settings` is outside the migration's transaction, so the migration writes it from inside, while it still knows the new ids: if the migration has to run again, it mints new ids, and the stale selection falls back as [§6](#6-derived-values) derives it |

**The migration never refuses today's data.** The record has no destructive fallback, so an abort leaves the app unable to open. A value the validation triggers would refuse is mapped, never carried: an end before its start, a snooze length that is not a choice, a blank name, as the rows above say.

`outbox` and `sync_position` are created empty: sync never shipped, so nothing carries over, and sync is off until a setup completes.

### The other stores

- **`nudges.db`** is not migrated: deleted, the way `engagement.db` was retired. It is scheduler state; the cost is that today's ladder restarts once and the wording rotation starts fresh.
- **`sync.db`** exists on no user's device; deleted.
- **Every habit reminder channel is retired.** Today the seed habit keeps `nudge_channel`, the channel from before habits existed, and every other habit has `nudge_h_<uuid>` under its v4 uuid. New ids mean new channels, so after the migration commits, every habit's reminders move to `nudge_h_<id>` under its new id, and the channel reconcile ([`habits`](#habits)) deletes the old channels: it lists the channels the system holds and drops every habit reminder channel that is not a current active habit's, so it needs none of the old uuids, which went with the old tables. The old ids join the retired channel ids and are never reused, since a deleted channel is tombstoned and a reused id would inherit its settings. **Lossy, accepted**: whatever a user set on an old channel (sound, importance, or turning it off) does not carry over, so a user who had silenced a habit's reminders hears them again until they mute its new channel. Fewer than five installs ran a build with those channels.
- **SharedPreferences** move to DataStore: `prompt_prefs` → `onboarding`, `checkin_timer_prefs` → `device` (`reminders_sent` and `next_reminder_at` become the session reminder keys; the notification's cache is not copied, since the service rewrites it from the record; `day_boundary_at` is dropped, now derived from the session's `time_zone`), `reminder_prefs` → `habits`, `session_zone_prefs` → `sessions.time_zone`. Each old file is deleted after its copy commits.
- **`_app` becomes `record.sqlite`** before Room first opens it, and Room then migrates the renamed file from version 2 to 3. The step renames the main file and any `-wal`, `-shm` or `-journal` file together, with nothing holding them open, and only when `_app` exists and `record.sqlite` does not, so a second run does nothing.
- **`data_extraction_rules.xml` and `backup_rules.xml`** are rewritten for the new files, naming `_app` as well as `record.sqlite` so a backup taken before the update still restores: the restored `_app` is renamed by the same step. `ShippedBackupRulesTest` is rewritten with them. `onboarding` is excluded from device transfer as well as cloud backup, where `prompt_prefs` was excluded from cloud backup alone.

### iOS

iOS 1.0 (`ios/v1.0`) shipped `record.sqlite` with v4 habit uuids and no sync, so iOS takes the same steps in a `DatabaseMigrator` migration: the new tables built beside the old, copied, the old dropped, as on Android (rewriting `sessions.habit_id` in place would trip `sessions_start_fixed`), habit ids re-minted, and the same mappings for values the triggers refuse. What names a habit or a session outside `record.sqlite` moves with it:

- `ReminderSettings` (`UserDefaults.standard`, keyed by the old uuid): the minute and snooze length go into the `habits` columns, and each habit whose reminders are off goes into `settings.reminders_off_habit_ids` under its new id, written from inside the migration as Android's selection is.
- `SessionZones`: the open session's zone goes into its `time_zone`.
- `SeenPrompts`: the flags move to the `onboarding` file.
- `nudges.sqlite` is deleted, not migrated, for the reason `nudges.db` is. Pending and delivered notifications name the old uuids (`nudge-<uuid>-<fireAtMs>`, the `habit-<uuid>` thread), so they are removed and the reminder plan is rebuilt the first time code runs.
- `sync.sqlite`, on no user's device, is deleted.

### Proving it

No gate catches a broken migration. On each platform, install the build that ships today (Android from `main`, iOS from `ios/v1.0`), seed it (habits, archived habits, closed sessions of every `closed_by`, one open session, reminder times), install the new build over it, and check every row and pref against the tables above. The validation triggers ([§5](#types-and-formats)) abort the migration if it writes a value in the wrong format, so a format bug fails this check instead of reaching a user. The schema test holds the migration SQL and the triggers; the parity test holds iOS to it.
