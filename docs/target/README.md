# Target architecture

**Status: proposed, not built.** These pages describe how the data layer, the sync platform and its API should be laid out if they were designed today from scratch. They are the outcome of a design review of the three databases the apps ship now. Until a change implements them, the current system is the one described in [`../room-architecture.md`](../room-architecture.md), [`../grdb-architecture.md`](../grdb-architecture.md) and, for sync, [`../sync-api.md`](../sync-api.md), a draft deployed only as a scaffold, which this design replaces outright; the rules in `CLAUDE.md` still bind the code.

## The pages

Read them in this order: each builds on the one before.

| Page | Covers |
|---|---|
| [`app-data.md`](app-data.md) | The apps (Android and iOS): the record database and its integrity rules, derived values, writes, the local key-value stores, sync on the device, the migration from today |
| [`platform.md`](platform.md) | The sync platform: its principles, components, the one multi-tenant database with its schema and invariants, what each request writes, flows, lifecycles, security, operations |
| [`api.md`](api.md) | The HTTP API between the apps and the platform: principles, conventions, resources and their link relations, change sets, limits |

## Decisions this design rests on

Each was settled in the review; the pages apply them and do not reopen them.

### The record

1. **Three core entities: habits, sessions, nudges.** Everything else the apps show is derived from them by state or property transitions.
2. **Derived values are derived, never stored.** A session's duration and its day (`date_key` today) go; so do totals, counts and a nudge's state.
3. **A habit holds everything its Edit dialog holds**: name, reminder time, snooze duration and status, with `created_at` and `updated_at`. An edit replaces the whole row and the latest edit wins. No version column, no audit table. The one exception is iOS's per-habit reminders on/off: like Android's per-habit channel, it is the device's choice, kept in that device's settings and never synced.
4. **Habit status is `active` or `archived`**, stored as text, so a later state is a new word rather than a change of column type.
5. **A session belongs to a habit; the whole record belongs to the account the device is signed into** (none before sign-up), recorded once in the device's key-value store, never on a row. A session carries its start, its end and the IANA time zone it was checked in under.
6. **Nudges sync**, so no two devices contradict each other. A nudge is written once (by the dispatcher on Android, by settling the reminder plan on iOS) and never updated; what happens to it is appended as events, and its state is derived from them.
7. **Provenance is meta, kept in `*_meta` tables so the core tables hold no field that exists for sync's sake**, and replacing the sync algorithm never changes their shape. Meta covers the source a session started and ended through, the devices, and why it ended. It is first-class: written in the same transaction as its core row, and a failed meta write fails the whole write. The one exception is `nudge_events`, which keeps the device on each event, since that table is itself a log of what happened where.

### On each device

8. **Local-only state lives in key-value stores** (DataStore, UserDefaults, the Keychain), split by who may receive them in a backup. The one exception is sync's position in the server's log, a one-row table in the record database, since it must commit with the rows it describes.

### Sync

9. **Sync is replication.** The devices are the actors; the server relays and orders their changes into one log per account, keeps device-built snapshots so a new device never depends on another one surviving, and interprets nothing of the record but the lease. One log entry is one local transaction's change set: every row it wrote, from any table, in a self-describing change set the server never reads.
10. **One open session across devices is held by a server lease.** An offline check-in still goes ahead, so the merge's handover stays.

### The server

11. **The server keeps all customers in one database**: accounts, devices, the account-to-device enrolment with its status, sign-in codes, auth tokens, rate counters, push registrations, the log, snapshots (their content in parts), leases, purchases, the queue of account deletions, and the audit trail a restore is repaired from. Purchases are server-only: each store purchase entitles one account, on every platform, and the apps cache none of it ([`platform.md`](platform.md#purchases-and-entitlement)).
12. **It runs on AWS in `ap-south-1`, declared in OpenTofu**: Go on Lambda behind an API Gateway HTTP API, RDS for PostgreSQL, holding snapshots too, in parts of at most 2 MiB since a Lambda request is at most 6 MB; SES for mail, SSM Parameter Store for secrets and switches. Staging and production share one account and are deployed from GitHub Actions ([`platform.md`](platform.md#hosting)).

## Naming conventions

Applied on every page; the [app page](app-data.md#2-naming) restates them with examples.

- **Ids.** Every id is a lowercase UUIDv7 as text ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)), minted by whoever creates the row, in the apps and on the server alike; today's v4 habit ids are re-minted as v7 by the migration.
- **Tables** are plural `snake_case` nouns for their rows, except the two logs, `outbox` (device) and `oplog` (server), which are named for the container: the outbox drains into the oplog. A one-row table is named in the singular for what its row holds (`sync_position`). A meta table is `<entity>_meta`; an append-only table is `<entity>_events`.
- **Keys.** Every record table's primary key is `id`, with three exceptions: `session_meta` is keyed by its session's `session_id`; `nudges` by the ring itself, `(habit_id, day, step)`; `sync_position` by the `device_id` that wrote it. Server tables are keyed by what they hold: `accounts`, `devices`, `sign_in_codes` and `auth_tokens` by `id`, the others by the ids they join (`enrolments`, `push_registrations`, `leases`), by account and log position (`oplog`, `snapshots`), or by snapshot and part (`snapshot_parts`); `rate_counters` by limit and window; `purchases` by store and the store's purchase id; `account_deletions` by `account_id`; `audit_events` by `id`.
- **Columns.** A reference is `<entity>_id`, and a set of them `<entity>_ids`. An instant is `<verb>_at`: epoch milliseconds UTC in the record and its change sets, `timestamptz` in the server's database, an RFC 3339 string on the API's platform resources. A local date is ISO 8601 `YYYY-MM-DD` text. A time of day or a duration is ISO 8601 text, named for what it measures (`reminder_time` `18:30`, `snooze_duration` `PT15M`). A count is `<thing>_count`, a size in bytes `<thing>_bytes` (`part_count`, `size_bytes`).
- **Enums** are lowercase `snake_case` text, frozen once shipped. A status enum replaces a boolean.
- **One word per concept, one concept per word**, across the three pages and the wire:

  | Concept | Word | Never |
  |---|---|---|
  | Who signs in and owns a record | account (`accounts`, `account_id`) | user, which names only the person |
  | What a sign-in sends by email | sign-in code (`sign_in_codes`, `sync:sign-in-codes`) | otp, challenge |
  | One local transaction's rows | change set (`change_set`) | payload |
  | The position the server must still hold for the restore check | anchor (`anchor_seq`, `anchor_id`) | known position |
  | The door a session started or ended through | source (`start_source`, `end_source`) | channel, which is Android's notification channel |
  | One ring of a habit reminder | nudge | reminder, which alone is ambiguous |
  | The "Still checked in?" notification | session reminder (`session_reminder`) | reminder notification |
  | The log position a snapshot covers | `through_seq` | `seq`, which is an entry's own position |
  | The push service a token belongs to | `service` | `platform`, which is a device's OS |
  | Ending an account and erasing its data, after a grace period | account deletion (`account_deletions`, `sync:deletion-request`) | removal, which is a device leaving an account; closure |
  | One piece of a snapshot's content, small enough for one request | snapshot part (`snapshot_parts`, `sync:snapshot-part`) | chunk, segment, block |
  | Where to ping a device: service, token, environment | push registration (`push_registrations`, `sync:push-registration`) | push token, which is only the token inside it |
- **On the wire** (JSON), the same names, in the same `snake_case`: a key is spelled once, in the database and in every change set.
