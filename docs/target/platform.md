# Sync platform architecture (target)

**Status: proposed, not built.** The server side of paid sync, designed from scratch: what it is for, what it runs on, the one database that holds every customer, and how accounts, devices and the log live and die. The device side is [`app-data.md`](app-data.md); the calls between them are [`api.md`](api.md). Today's draft contract is [`../sync-api.md`](../sync-api.md), deployed from `sync-mock/` only as a scaffold with no logic, so this design is greenfield.

## Contents

- [1. Role](#1-role)
- [2. Components](#2-components)
  - [Hosting](#hosting)
- [3. Data model](#3-data-model)
  - [`accounts`](#accounts)
  - [`devices`](#devices)
  - [`enrolments`](#enrolments)
  - [`sign_in_codes`](#sign_in_codes)
  - [`auth_tokens`](#auth_tokens)
  - [`push_registrations`](#push_registrations)
  - [`oplog`](#oplog)
  - [`snapshots`](#snapshots)
  - [`leases`](#leases)
  - [`purchases`](#purchases)
- [4. Flows](#4-flows)
  - [Sign-in and enrolment](#sign-in-and-enrolment)
  - [Push, pull and pings](#push-pull-and-pings)
  - [Joining with a snapshot](#joining-with-a-snapshot)
  - [Device removal](#device-removal)
- [5. Lifecycles and retention](#5-lifecycles-and-retention)
  - [Lifecycles](#lifecycles)
  - [Retention](#retention)
- [6. Security and privacy](#6-security-and-privacy)
- [7. Operations](#7-operations)
- [Open for review](#open-for-review)

## 1. Role

**The devices are the actors; the server relays and orders.** Each device records changes in its own database and sends them as log entries. The server:

- **orders** every device's entries into one log per account, by assigning each a sequence number;
- **stores** the log, and snapshots that devices build, so a new device can rebuild the record even when every other device is lost or broken;
- **holds the lease**, the one piece of the record it interprets, so only one session is open across an account's devices;
- **checks each device's anchor** against the log on every push, pull and snapshot upload, so a device learns when a restore lost entries it holds ([`api.md`](api.md#restore-check)); it reads only the envelope's ids for this;
- **identifies** accounts by email and devices by the id each install mints, and tells an account's other devices when something changed;
- **verifies purchases** with the stores and answers an account's entitlement (designed separately).

It **never merges, validates or reads** the record. An entry's change set is text it stores and returns as sent; each value's type and format is checked by the devices, on writing and on applying ([`app-data.md`](app-data.md#types-and-formats)). That keeps the merge in one place (`:shared`, run identically on every device), keeps the server simple, and leaves the door open to end-to-end encryption later: the change set could become ciphertext without the server changing.

## 2. Components

```mermaid
flowchart LR
    A[Android app] & I[iOS app] -->|HTTPS JSON| API[API service<br/>stateless]
    API --> DB[(Platform database<br/>one, all customers)]
    API --> MAIL[Mail sender<br/>sign-in codes]
    API --> APNS[APNs<br/>silent pings to iPhones]
    API --> STORES[Play Developer API<br/>App Store Server API]
    JOBS[Scheduled jobs<br/>cleanup, retention] --> DB
```

| Component | Does | Notes |
|---|---|---|
| **API service** | Every resource in [`api.md`](api.md) | Stateless; any instance serves any request. Authenticates by bearer token, stamps device activity, assigns sequence numbers inside a transaction. |
| **Platform database** | Every table in [§3](#3-data-model) | One database for all customers; every row of every account-owned table carries `account_id`, and every index on such a table leads with it. Encrypted at rest; point-in-time recovery on. |
| **Mail sender** | Sends the 6-digit sign-in code | A transactional mail service. The code is the only mail. |
| **APNs** | Silent pings to an account's iPhones after a push | No SDK in the app: an HTTP/2 request with the APNs auth key. Android gets no ping. |
| **Store verification** | Confirms a purchase and ties it to the account | Play Developer API, App Store Server API. Designed with purchases. |
| **Scheduled jobs** | Expire codes and tokens, enforce retention, clear the change sets of log entries and snapshots retention no longer keeps | Idempotent; safe to run twice. |

### Hosting

The logical model here is engine-neutral. The recommendation is a relational database (PostgreSQL): the sequence number, the enrolment rule and the lease each want a transaction and a constraint, which it gives directly. `sync-mock/` runs on AWS (API Gateway, Lambda, DynamoDB, one table keyed `PK`/`SK`); the same model maps onto it with a per-account counter item and conditional writes. Which engine production uses is [open question 1](#open-for-review).

## 3. Data model

```mermaid
erDiagram
    accounts ||--o{ enrolments : enrols
    devices ||--o{ enrolments : "is enrolled"
    accounts ||--o{ auth_tokens : holds
    devices ||--o{ auth_tokens : "signed in on"
    devices ||--o| push_registrations : "pinged at"
    accounts ||--o{ oplog : owns
    accounts ||--o{ snapshots : owns
    accounts ||--o| leases : holds
    accounts ||--o{ purchases : "pays (later)"

    accounts {
        uuid id PK
        text email UK
        bigint last_seq
        timestamptz created_at
    }
    devices {
        uuid id PK "minted by the app"
        text platform
        text model
        timestamptz created_at
        timestamptz last_active_at
    }
    enrolments {
        uuid account_id PK
        uuid device_id PK
        text status "enrolled | removed"
        timestamptz enrolled_at
        timestamptz removed_at
    }
    sign_in_codes {
        uuid id PK
        text email
        text code_hash
        int attempts
        timestamptz expires_at
        timestamptz consumed_at
        timestamptz created_at
    }
    auth_tokens {
        uuid id PK
        uuid account_id FK
        uuid device_id FK
        text token_hash UK
        timestamptz created_at
        timestamptz revoked_at
    }
    push_registrations {
        uuid device_id PK
        text service "apns"
        text token
        text environment "production | sandbox"
        timestamptz updated_at
    }
    oplog {
        uuid account_id PK
        bigint seq PK
        uuid entry_id UK "per account"
        uuid device_id
        int record_schema_version
        text change_set "opaque change set; null once cleared"
        timestamptz created_at
    }
    snapshots {
        uuid account_id PK
        bigint through_seq PK
        uuid snapshot_id UK "per account"
        uuid device_id
        int record_schema_version
        text change_set "opaque; null once cleared"
        timestamptz created_at
    }
    leases {
        uuid account_id PK
        uuid session_id
        uuid device_id
        timestamptz expires_at
        timestamptz updated_at
    }
```

The tables fall into four groups, described in this order: who the account is and where (`accounts`, `devices`, `enrolments`), signing in (`sign_in_codes`, `auth_tokens`), reaching a device (`push_registrations`), and the record's relay (`oplog`, `snapshots`, `leases`); `purchases` is designed separately. `sign_in_codes` stands apart: a code is asked for by email, before any account exists. **Every `uuid` is a UUIDv7** ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)): the server mints the ids of `accounts`, `sign_in_codes` and `auth_tokens`; the apps mint device, entry, snapshot and session ids. The diagram uses PostgreSQL types; the API carries the platform's instants as RFC 3339 strings, and the record's, inside change sets, as epoch milliseconds ([`api.md`](api.md#wire-format)).

### `accounts`

| Column | Type | Rules |
|---|---|---|
| `id` | uuid | Primary key, minted by the server at first sign-in; the `account_id` the apps store. Apple's `appAccountToken` and Play's `obfuscatedAccountId` carry it, which is why it is a UUID. |
| `email` | text | Unique, compared case-insensitively. The only personal data the platform holds. |
| `last_seq` | bigint | The highest sequence number assigned in this account's log. Incremented in the push's transaction. |
| `created_at` | timestamptz | First successful sign-in. |

### `devices`

| Column | Type | Rules |
|---|---|---|
| `id` | uuid | Primary key. Minted by the app (`device.device_id`), one per install: a reinstall is a new device, on iOS too, where the app also removes a sign-in token the Keychain kept from a previous install ([`app-data.md`](app-data.md#device-never-leaves-this-install)). Never a hardware identifier. |
| `platform` | text | `android` or `ios`. |
| `model` | text | As the system reports it (`Build.MODEL`, `UIDevice.model`), never a name the user gave the device. |
| `created_at` | timestamptz | First sign-in from this install. |
| `last_active_at` | timestamptz | Stamped by authenticated calls, **at most once every five minutes per device**, so the row is not rewritten on every request. |

### `enrolments`

The enrolment: which installs an account has been signed in on.

| Column | Type | Rules |
|---|---|---|
| `account_id`, `device_id` | uuid | Primary key together. |
| `status` | text | `enrolled` or `removed`. A removed row is kept, so the device list and the log can still name the device. |
| `enrolled_at` | timestamptz | The latest sign-in that enrolled it. |
| `removed_at` | timestamptz | Null while enrolled. |

- **A device is enrolled with at most one account at a time** (a partial unique index on `device_id` where `status = 'enrolled'`), because an install's record belongs to one account. Signing that install into another account removes its old enrolment and revokes its tokens for the old account, in the same transaction.
- An account's devices are the rows with `status = 'enrolled'`.

### `sign_in_codes`

| Column | Type | Rules |
|---|---|---|
| `id` | uuid | Primary key. |
| `email` | text | The address the code was sent to. No account may exist yet. |
| `code_hash` | text | HMAC-SHA-256 of the code under a server secret. The code itself is never stored. |
| `attempts` | int | Wrong guesses so far; the code dies at five. |
| `expires_at` | timestamptz | Ten minutes after creation. |
| `consumed_at` | timestamptz | Set by the sign-in that used it; a code works once. |
| `created_at` | timestamptz | For the rate limits ([§6](#6-security-and-privacy)). |

A new code for an email voids the earlier unconsumed ones.

### `auth_tokens`

| Column | Type | Rules |
|---|---|---|
| `id` | uuid | Primary key. |
| `account_id`, `device_id` | uuid | Whose token, signed in where. |
| `token_hash` | text | Unique. SHA-256 of the token, which is 256 random bits; the token itself is shown once, in the reply that creates it (`POST sync:tokens`). |
| `created_at` | timestamptz | — |
| `revoked_at` | timestamptz | Null while valid. A revoked or unknown token gets `signed_out` on any call. |

Tokens do not expire on a clock: sync cannot be turned off, and a device that has not synced in months must still be able to. They end by revocation (sign-out of an unfinished setup, device removal, signing the install into another account, account deletion).

### `push_registrations`

| Column | Type | Rules |
|---|---|---|
| `device_id` | uuid | Primary key: one registration per device; a new one replaces it. |
| `service` | text | The push service: `apns`. Android registers none. |
| `token` | text | The APNs device token, hex. |
| `environment` | text | `production`, or `sandbox` once production refused it and the sandbox took it (a development build). |
| `updated_at` | timestamptz | — |

Dropped when Apple answers `410 Unregistered`, when both environments refuse it, and when the device is removed.

### `oplog`

One row per entry a device pushed, in the order the server accepted them. An entry is one local transaction's change set; the server sees only its envelope (who, when, which order) and never what tables or rows it touches.

| Column | Type | Rules |
|---|---|---|
| `account_id`, `seq` | uuid, bigint | Primary key together. `seq` is strictly increasing per account, with no gaps inside one push. |
| `entry_id` | uuid | Unique per account: the device's outbox id. A second push of the same entry returns the stored `seq` and writes nothing. |
| `device_id` | uuid | The device that pushed it. |
| `record_schema_version` | int | The writer's record schema version. |
| `change_set` | text | Opaque. Stored and returned exactly as sent. Cleared (null) once retention no longer keeps it; the row stays, so a device's anchor can still be checked against `seq` and `entry_id` ([`api.md`](api.md#restore-check)). About 24 bytes a row remain: a heavy user's year of entries is under 200 KB. |
| `created_at` | timestamptz | Accepted at. |

### `snapshots`

A device-built copy of an account's whole record as of one log position.

| Column | Type | Rules |
|---|---|---|
| `account_id`, `through_seq` | uuid, bigint | Primary key together. `through_seq` is the log position the snapshot covers through. |
| `snapshot_id` | uuid | Unique per account: minted by the uploading device. Checked like an entry's `entry_id` when a device's anchor is one only this snapshot covers. |
| `device_id` | uuid | The device that built it. |
| `record_schema_version` | int | The builder's record schema version. |
| `change_set` | text | Opaque. Cleared (null) once two newer snapshots exist; the row stays, for the restore check. |
| `created_at` | timestamptz | — |

The latest two keep their change sets, so a snapshot being replaced never leaves a joining device with nothing.

### `leases`

| Column | Type | Rules |
|---|---|---|
| `account_id` | uuid | Primary key: one lease per account. |
| `session_id` | uuid | The open session it holds. |
| `device_id` | uuid | The holder: the device that checked in. |
| `expires_at` | timestamptz | The session's own midnight in its check-in zone, as the client computes it. Live while `now < expires_at`. |
| `updated_at` | timestamptz | — |

The grant rules are in [`api.md`](api.md#leases).

### `purchases`

Designed separately. What is fixed: it is server-only, keyed by `account_id`, and the apps keep its state in a ViewModel only, caching nothing.

## 4. Flows

### Sign-in and enrolment

```mermaid
sequenceDiagram
    participant D as Device
    participant S as Server
    participant M as Mail
    D->>S: POST sync:sign-in-codes {email}
    S->>M: 6-digit code
    S-->>D: 202
    D->>S: POST sync:tokens {email, code, device}
    Note over S: one transaction: consume the code,<br/>create the account on first use, upsert the device,<br/>enrol it (removing any other enrolment of it),<br/>issue a token
    S-->>D: 201 {token, account: {id, entitlement, has_record, latest_seq}}
```

### Push, pull and pings

```mermaid
sequenceDiagram
    participant A as Device A
    participant S as Server
    participant B as Device B (iPhone)
    A->>S: POST sync:log ?anchor_seq,anchor_id {entries}
    Note over S: one transaction: check the anchor,<br/>skip entry ids already stored,<br/>assign seqs from accounts.last_seq, insert, advance last_seq
    S-->>A: {entries: [{entry_id, seq}], latest_seq, sync:snapshot-due?}
    S--)B: APNs silent ping (best effort, collapsed per account)
    B->>S: GET sync:log ?after,anchor_seq,anchor_id
    S-->>B: {entries, latest_seq, next?}
```

- **Ordering is the server's.** Entries in one push get consecutive numbers in the order sent. Two devices pushing at once are serialized by the update of `accounts.last_seq`.
- **Pings** go to every other enrolled device with a push registration. The ping carries nothing; the device pulls as on any round. Android is not pinged: it syncs before each reminder decides whether to ring, and on its hourly pass.

### Joining with a snapshot

A device with no record follows the account's `sync:latest-snapshot` link, applies the snapshot, then pulls the log after its `through_seq`. With no snapshot it pulls the log from the start. The server answers `log_trimmed` to a pull whose position predates the oldest entry still holding its change set; the device then starts over from the snapshot.

**Who builds snapshots.** A device does: the push reply carries a `sync:snapshot-due` link when the log has grown by more than 1,000 entries or 1 MiB since the latest snapshot, and the device that sees it uploads its record as of its `applied_seq` after its next pull. The server never reads the record, so it cannot build one itself; the cost is that snapshots are made only while some device is active.

### Device removal

From the device list, the user removes another of the account's devices: its enrolment becomes `removed`, its tokens are revoked and its push registration is dropped. The removed device's next call gets `signed_out`; it forgets the account ([`app-data.md`](app-data.md#leaving)) and keeps its local record. A lease it holds lasts until its expiry.

## 5. Lifecycles and retention

How each thing the platform holds is born, changes and ends, and how long it is kept after.

### Lifecycles

| Thing | Born | Changes | Ends |
|---|---|---|---|
| Account | First successful sign-in with an email | Never, except deletion | Account deletion ([open question 2](#open-for-review)) |
| Device | First sign-in from an install | `last_active_at` | Never deleted; a reinstall is a new device |
| Enrolment | Sign-in | Re-enrolled by a later sign-in | `removed` by device removal, by signing the install into another account, or by sign-out of an unfinished setup |
| Code | `POST sync:sign-in-codes` | `attempts` | Consumed, five wrong guesses, a newer code, or ten minutes |
| Token | `POST sync:tokens` | — | Revoked: by sign-out, device removal, signing the install into another account, or account deletion |
| Push registration | `PUT sync:push-registration` | Replaced by a newer one | Refused by Apple, or the device removed |
| Log entry | A push | Its change set cleared once two snapshots cover it ([below](#retention)) | Account deletion |
| Snapshot | A device's upload | Its change set cleared once two newer ones exist | Account deletion |
| Lease | A granted request | Replaced by a granted request | Expiry, or release |

### Retention

| Data | Kept |
|---|---|
| Codes | Deleted a day after they end |
| Revoked tokens | Deleted 30 days after revocation |
| Log entries | Change sets until the older of the two kept snapshots covers them; then cleared by the cleanup job. Until a first snapshot exists, all are kept. Each row's `seq` and `entry_id` stay until account deletion, for the restore check. |
| Snapshots | Change sets of the latest two; every row's `through_seq` and `snapshot_id` until account deletion |
| Nudge entries | The apps prune nudges past the 60-day wording history; snapshots therefore stop carrying them, and the log clears their change sets with everything a snapshot covers |
| Audit trail | At least the point-in-time recovery window, then deleted ([§7](#7-operations)) |
| Removed enrolments, devices | Kept, so the log can name them; deleted with the account |
| Everything of an account | Until account deletion |

## 6. Security and privacy

- **What the platform holds:** an email, the account's id, its devices (platform, model, activity times), its purchases, the log and snapshots (opaque change sets it does not read), push registrations and the lease; outside the database, the audit trail of removals, sign-outs and account deletions (times, account ids and device ids, no email and no change set). No name, no phone number, no hardware id, no location.
- **Transport:** HTTPS only. The apps refuse a base URL that is not `https`.
- **Secrets at rest:** codes are kept as HMACs, tokens as SHA-256 hashes; neither can be recovered from the database. The APNs key and the HMAC secret live in the host's secret store, never in the database.
- **Rate limits:** codes, 5 per email per hour and 20 per IP per hour (a `rate_limited` refusal); sign-in, 5 wrong codes per code. Authenticated calls are limited per token to stop a broken client looping.
- **No account enumeration:** asking for a code (`POST sync:sign-in-codes`) answers the same whether or not the email has an account.
- **Logs** record request ids, account ids, status codes and timings, never change sets, emails in full, codes or tokens. The audit trail of removals, sign-outs and deletions is kept with them, outside the database ([§7](#7-operations)).
- **Tenant isolation:** every query on an account-owned table filters by the authenticated `account_id`; an account id in a path is checked against it, answering `not_found` for any other ([`api.md`](api.md#9-reference-layout)), and no request takes an account id from its body.

## 7. Operations

- **Idempotent by design:** a push (entry ids), a snapshot upload (snapshot ids) and a plain lease request from the device that holds it are safe to repeat; a sign-out repeated after a lost answer gets `signed_out`, which the client reads as done.
- **Backups:** the platform database has point-in-time recovery. A restore loses everything written after its restore point, and new entries then take the lost `seq` numbers. Devices that hold rows the server lost find out on their next push or pull, which the server answers `log_diverged` because it no longer holds their anchor ([`api.md`](api.md#restore-check)), and they rejoin, sending those rows again ([`app-data.md`](app-data.md#rejoining-after-a-server-restore)). Nothing in the restore needs to set a value for that to work. **The runbook re-applies every device removal, sign-out and account deletion made after the restore point**, which the restore undid, so a removed device stays removed and a deleted account stays deleted. It replays them from the **audit trail**: each of those three writes is also appended, with its time, account id and device id, to a store outside the platform database (the host's log service), kept at least as long as the point-in-time recovery window, so a restore cannot erase it. It holds no email and no change set.
- **Health:** request rates, error rates by code, push and pull sizes, APNs outcomes, the age of the oldest unconsumed code. No change set is ever sampled.
- **Schema skew:** the server does not care which record schema an entry carries. A minimum build, checked against the one each app names in `User-Agent`, lets it refuse a build too old to read the current log (`update_needed`).

## Open for review

1. **Engine.** PostgreSQL is recommended for the transactions and constraints; `sync-mock/` is DynamoDB. Pick one before production.
2. **Account deletion.** Google Play requires an app that creates accounts to offer deletion in the app and on the web. It needs an API operation, a web page, and a rule for the devices that still hold the record locally.
3. **Device removal's effect on the removed device.** It keeps its local record and stops syncing. Should it also be told why, or offered to sign in again?
4. **Code lifetime and limits.** Ten minutes, five guesses, 5 per email and 20 per IP per hour are starting values.

