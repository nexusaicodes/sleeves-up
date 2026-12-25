# Sync API (target)

**Status: proposed, not built.** The HTTP contract between the apps and the sync platform, designed from scratch for the [record](app-data.md) and the [platform](platform.md) these pages describe. **Greenfield, under `/v1`.** Today's draft ([`../sync-api.md`](../sync-api.md)) is deployed only as a scaffold with no logic, and no released build calls it, so this contract takes the `/v1` prefix and replaces the draft outright; nothing is migrated.

## Contents

- [1. Conventions](#1-conventions)
- [2. Errors](#2-errors)
- [3. Limits](#3-limits)
- [4. Endpoints](#4-endpoints)
  - [Accounts](#accounts)
  - [Devices](#devices)
  - [Log](#log)
  - [Snapshots](#snapshots)
  - [Leases](#leases)
  - [Entitlement and purchases](#entitlement-and-purchases)
- [5. Change sets](#5-change-sets)
  - [Check-out](#check-out)
  - [Habit edit](#habit-edit)
  - [Nudge ring, then a snooze](#nudge-ring-then-a-snooze)
  - [Snapshot](#snapshot)
  - [Schema versions](#schema-versions)
- [6. Pings](#6-pings)
- [7. From today's draft](#7-from-todays-draft)

## 1. Conventions

| Concern | Rule |
|---|---|
| Base URL | The one every app build names (`SYNC_BASE_URL`); `https` only. |
| Bodies | JSON, UTF-8. Request and response bodies may be gzip-compressed (`Content-Encoding: gzip`). |
| Names | `snake_case`, exactly as the tables spell them, so a key is never renamed between the database and the wire. **Table and column names are frozen once shipped**, like enum values: a change set names them, so a rename would change the contract, and one is made only with a record schema version and the migrations' mapping ([Schema versions](#schema-versions)). |
| Ids | Lowercase UUIDv7 strings ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)). A nudge has none: `habit_id`, `day` and `step` name it. |
| Instants | Integers, epoch milliseconds UTC. |
| Authentication | `Authorization: Bearer <token>` on every call but `POST /v1/otp` and `POST /v1/sign-in`. |
| Client | `X-Client: <platform>/<build>` on every call (`android/2026122101`, `ios/2026122101`), for `update_needed` and for the logs. |
| Activity | Every authenticated call stamps its device's `last_active_at`, at most once every five minutes. |
| Success | `200` with a body, `202` or `204` without one. |
| Refusal | `4xx` with `{"error": "<code>"}` ([Errors](#2-errors)). |
| Unreachable | `5xx` or any network failure. The client retries later and says which: no network, no answer in time, a server failure. |

## 2. Errors

| Code | Status | Meaning, and what the client does |
|---|---|---|
| `bad_request` | 400 | A malformed body. A client bug; logged, not shown. |
| `bad_code` | 400 | The sign-in code is wrong. Ask again. |
| `code_expired` | 400 | The code is too old, used up, or replaced. Ask for a new one. |
| `signed_out` | 401 | The token is revoked or unknown, on any call. Forget the account ([`app-data.md`](app-data.md#leaving)), keep the local record, offer sign-in. |
| `not_entitled` | 403 | The call needs the purchase. During sync (a refund, say), rounds pause, the outbox is kept, and the Sync screen shows the purchase step; the next entitled round resumes. |
| `purchase_invalid` | 403 | The store did not confirm the purchase. |
| `not_found` | 404 | No such device, or no snapshot yet. |
| `snapshot_stale` | 409 | A snapshot upload whose `seq` is not newer than the latest snapshot. At setup, another device set the account up meanwhile: check the account again. Otherwise drop the upload; the next `snapshot_wanted` asks again. |
| `log_diverged` | 409 | The server no longer holds the position the device last knew (`known_seq`, `known_id`): it was restored from a backup. Nothing was stored. Rejoin ([`app-data.md`](app-data.md#rejoining-after-a-server-restore)). |
| `cursor_expired` | 410 | The pull's position predates the retained log. Start over from the snapshot. |
| `too_large` | 413 | The body is over its limit. Split and resend. |
| `update_needed` | 426 | This build is older than the server's minimum. Tell the user to update; sync pauses. |
| `rate_limited` | 429 | Too many requests (codes: per email and IP). Hold the next one for a minute. A 429 with no code reads as this one. |

## 3. Limits

| Limit | Value |
|---|---|
| `POST /v1/log` body | 256 KiB (after decompression); at most 500 entries |
| `PUT /v1/snapshot` body | 64 MiB after decompression; sent gzip-compressed. A session with its meta is about 430 bytes of JSON, so 64 MiB holds some 150,000 sessions, decades at 10 a day; JSON compresses roughly tenfold, so the upload is a few MiB on the wire. Redo this sum before changing the cap: sessions are never deleted, so a record only grows, and a record too big for one snapshot would stop compaction |
| `GET /v1/log` page | 500 entries, or 1 MiB of payloads; at least one entry |
| One entry's `payload` | 160 KiB; a larger change (a device's whole record at setup) is split across entries, or sent as a snapshot |
| Codes | 5 per email per hour, 20 per IP per hour; 5 wrong guesses per code; 10 minutes each |
| Authenticated calls | 120 per token per minute |

## 4. Endpoints

| Method and path | Auth | Entitled | Purpose |
|---|---|---|---|
| `POST /v1/otp` | — | — | Email a sign-in code |
| `POST /v1/sign-in` | — | — | Exchange the code for a token; create the user, enrol the device |
| `POST /v1/sign-out` | yes | — | Revoke this token (an unfinished setup only) |
| `GET /v1/devices` | yes | — | The user's enrolled devices |
| `DELETE /v1/devices/{device_id}` | yes | — | Remove another device |
| `PUT /v1/devices/current/push-token` | yes | — | Where to ping this iPhone |
| `POST /v1/log` | yes | yes | Push entries |
| `GET /v1/log` | yes | yes | Pull entries |
| `GET /v1/snapshot` | yes | yes | The latest snapshot |
| `PUT /v1/snapshot` | yes | yes | Upload a snapshot |
| `PUT /v1/lease` | yes | yes | Ask for the open session's lease |
| `DELETE /v1/lease/{session_id}` | yes | yes | Release it |
| `GET /v1/entitlement` | yes | — | Whether the user is entitled, and whether the account holds a record (Restore purchase; resuming setup) |
| `POST /v1/purchases` | yes | — | Register a store purchase (designed with purchases) |

### Accounts

#### `POST /v1/otp`

```json
{ "email": "someone@example.com" }
```

`202`, no body, whether or not the email has an account. Voids earlier unconsumed codes for the email. Refusal: `rate_limited`.

#### `POST /v1/sign-in`

```json
{
  "email": "someone@example.com",
  "code": "482913",
  "device": { "id": "019bf1d2-…", "platform": "android", "model": "Pixel 9" }
}
```

```json
{
  "token": "…",
  "user_id": "019b2a7e-…",
  "entitled": true,
  "has_record": true,
  "latest_seq": 1842
}
```

One transaction: consume the code, create the user on first use, record the device, enrol it (removing its enrolment with any other user and revoking its tokens there), issue a token. `has_record` is true once the user's log or snapshots hold anything; a device with a record of its own then applies the account's first and pushes after ([`app-data.md`](app-data.md#setup)). Refusals: `bad_code`, `code_expired`, `rate_limited`.

#### `POST /v1/sign-out`

`204`. Revokes the calling token. If the device has no other valid token for the user, its enrolment becomes `removed` and its push token is dropped. Called only to abandon an unfinished setup: once set up, sync cannot be turned off.

### Devices

#### `GET /v1/devices`

```json
{
  "devices": [
    { "id": "019bf1d2-…", "platform": "android", "model": "Pixel 9",
      "enrolled_at": 1766300000000, "last_active_at": 1766310000000, "current": true },
    { "id": "019ba0b4-…", "platform": "ios", "model": "iPhone",
      "enrolled_at": 1766000000000, "last_active_at": 1766309000000, "current": false }
  ]
}
```

Enrolled devices only, the calling one marked `current`.

#### `DELETE /v1/devices/{device_id}`

`204`. Removes another device: its enrolment becomes `removed`, its tokens are revoked, its push token dropped. Its next call gets `signed_out`. Refusals: `not_found`; `bad_request` for the calling device, since sync cannot be turned off from the device itself. A device leaves an account by being removed from another of its devices, by uninstalling (the stale entry stays in the list, harmless, until removed), or with the account's deletion ([`platform.md`](platform.md#open-for-review), question 2).

#### `PUT /v1/devices/current/push-token`

```json
{ "platform": "apns", "token": "a1b2c3…" }
```

`204`. Replaces the calling device's earlier token.

### Log

#### `POST /v1/log`

```json
{
  "known": { "seq": 1842, "id": "019bf1d9-…" },
  "entries": [
    { "entry_id": "019bf1e0-…", "schema_version": 3,
      "payload": "{\"sessions\":[{…}],\"session_meta\":[{…}]}" }
  ]
}
```

```json
{
  "entries": [ { "entry_id": "019bf1e0-…", "seq": 1843 } ],
  "latest_seq": 1843,
  "snapshot_wanted": false
}
```

- **Order.** Entries get consecutive `seq` numbers in the order sent. A device sends its outbox oldest first.
- **Idempotent.** An `entry_id` already stored for the user returns its stored `seq` and writes nothing, so a push whose answer was lost is simply sent again.
- **One entry is one local transaction**, and its `payload` is a string holding that transaction's change set ([Change sets](#5-change-sets)). The server stores it as sent and never parses it, so it learns neither which tables nor which rows an entry touches.
- **`snapshot_wanted`** asks this device to upload a snapshot after its next pull ([Snapshots](#snapshots)).
- After the commit, the server pings the user's other iPhones ([Pings](#6-pings)).
- **`known`** is the newest position the device knows the server holds, and the id of what holds it: an entry's `entry_id`, or, at a position only a snapshot covers, the snapshot's `snapshot_id`. Checked before anything is stored: a position the server no longer holds, or one past `latest_seq`, is refused as `log_diverged` ([Restore check](#restore-check)).
- Refusals: `not_entitled`, `log_diverged`, `too_large`.

#### `GET /v1/log?after={seq}&known_seq={s}&known_id={id}&limit={n}`

```json
{
  "entries": [
    { "seq": 1843, "entry_id": "019bf1e0-…", "device_id": "019bf1d2-…",
      "schema_version": 3, "payload": "{…}", "created_at": 1766310000123 }
  ],
  "more": false,
  "latest_seq": 1843
}
```

Entries with `seq > after`, oldest first; `limit` defaults to 500 and is capped there, and a page also stops before passing 1 MiB of payloads, always holding at least one entry. `more` is set when the page stopped short of `latest_seq`. A device applies each page in one transaction and moves its `last_applied_seq` with it; an entry never spans two pages, so a transaction is never split. `known_seq` and `known_id` are checked as a push's `known` is, before `after`; both are left out by the download of setup and of a rejoin, which hold no position yet. Refusals: `not_entitled`, `log_diverged`, `cursor_expired`.

#### Restore check

A server restored from a backup has lost the entries after its restore point, and hands their `seq` numbers to new entries. A position alone cannot show that; a position and the id a device minted for it can, since no id is reused. So the server keeps every entry's `seq` and `entry_id`, and every snapshot's `seq` and `snapshot_id`, after their payloads are cleared ([`platform.md`](platform.md#retention)), and refuses with `log_diverged` a push or pull whose `known` position holds a different id, or none.

### Snapshots

#### `GET /v1/snapshot`

```json
{ "seq": 1500, "snapshot_id": "019bd3a1-…", "device_id": "019ba0b4-…",
  "schema_version": 3, "payload": "{…}", "created_at": 1766200000000 }
```

The latest snapshot. Refusal: `not_found` when none exists yet; the device then pulls the log from 0.

#### `PUT /v1/snapshot`

```json
{ "known": { "seq": 1843, "id": "019bf1e0-…" },
  "seq": 1843, "snapshot_id": "019bf1e2-…", "schema_version": 3, "payload": "{…}" }
```

`204`. `snapshot_id` is a UUIDv7 the uploading device mints; a device that set the account up with this upload keeps it as its last known id. `seq` is the log position the snapshot covers through: the uploading device's `last_applied_seq`, with its outbox empty, so the snapshot holds exactly the log up to `seq`. Accepted when `seq` is newer than the latest snapshot and not beyond `latest_seq`. Not newer: `snapshot_stale`. Beyond `latest_seq`: `bad_request`, a client bug. `known` is checked as on a push, before anything else, so a device that has not yet seen a restore cannot label a snapshot with a `seq` that now names other entries: `log_diverged`. It is left out only by an upload to an account with no record, at setup or a rejoin, which holds no position yet. A device's first setup on an account with no record uploads its whole record this way instead of pushing every row. If that upload gets `snapshot_stale`, another device set the account up meanwhile: the device checks the account again and joins it as a device with a record.

### Leases

How one session stays open across a user's devices.

#### `PUT /v1/lease`

```json
{ "session_id": "019bf1df-…", "expires_at": 1766361600000, "replacing": null }
```

```json
{ "granted": false,
  "held": { "session_id": "019be7aa-…", "device_id": "019ba0b4-…", "expires_at": 1766361600000 } }
```

- **`expires_at`** is the session's own midnight, in the zone it was checked in under. The lease is live while `now < expires_at`.
- **Granted**, replacing what is held, when any of these holds:
  - no lease is held;
  - the held lease has expired;
  - the held lease's device is the caller;
  - the held lease's `session_id` equals the request's `replacing`. A client sends `replacing` only for a session its own record shows closed, which happens when a release was lost.
- **Refused** otherwise, with `held`. The client refuses the check-in and names the device to check out on.
- **No answer is not a refusal.** An unreachable server never blocks a check-in; the device's first round that reaches it asks again, and two offline check-ins are settled by the merge's handover ([`app-data.md`](app-data.md#merge-rules-per-table)).
- **Check-out.** The device that checked in may check out offline. Any other device pushes its close as an entry before committing it, then releases. A push with no answer is sent once more with the same `entry_id`, which returns the stored `seq` if the first landed; with still no answer the check-out is refused ([`app-data.md`](app-data.md#the-lease)).

#### `DELETE /v1/lease/{session_id}`

`204`. Releases the lease if it names that session; anything else is a no-op.

### Entitlement and purchases

#### `GET /v1/entitlement`

```json
{ "entitled": true, "has_record": true, "latest_seq": 1843 }
```

`has_record` as in the sign-in reply, so a setup resumed after the app was closed can pick its next step without signing in again ([`app-data.md`](app-data.md#setup)).

#### `POST /v1/purchases`

```json
{ "store": "play", "product_id": "…", "proof": "…" }
```

`store` is `play` or `app_store`. Verifies `proof` with the store, checks it is tied to this user (Play's `obfuscatedAccountId` or Apple's `appAccountToken` equals `user_id`) and answers `{ "entitled": true }`, or refuses with `purchase_invalid`. The rest is designed with purchases.

## 5. Change sets

What a `payload` string holds: one local transaction's change set. It is an object keyed by table name, each key holding the full rows that transaction wrote to that table; a table it did not touch is left out. Row keys are the record's column names, unchanged ([`app-data.md`](app-data.md#4-the-record-schema)), and a column that is null is sent as `null`, never left out. Rows are whole, never diffs. Every value has the type and format its column gives ([`app-data.md`](app-data.md#types-and-formats)); a device refuses to write a change set that breaks one, and stops at a pulled entry that does, never skipping it, as for a newer schema version ([Schema versions](#schema-versions)). The server never reads these.

A device applies a change set in one transaction, each row by its table's merge rule ([`app-data.md`](app-data.md#merge-rules-per-table)). The foreign keys are deferred, so the order of tables and rows inside it does not matter to them. The one-open-session trigger is not deferred, so the apply orders its own writes, closes before inserts ([`app-data.md`](app-data.md#merge-rules-per-table)).

### Check-out

```json
{
  "sessions": [
    { "id": "019bf1df-…", "habit_id": "019bc4…",
      "started_at": 1766303000000, "ended_at": 1766306600000, "time_zone": "Asia/Dubai" }
  ],
  "session_meta": [
    { "session_id": "019bf1df-…", "start_channel": "widget", "start_device_id": "019bf1d2-…",
      "end_reason": "checked_out", "end_channel": "timer_notification", "end_device_id": "019ba0b4-…" }
  ]
}
```

Every transaction that writes a session writes its meta, so the two always arrive together.

### Habit edit

```json
{
  "habits": [
    { "id": "019bc4…", "name": "Guitar", "status": "active",
      "reminder_time": "18:30", "snooze_duration": "PT30M",
      "created_at": 1765000000000, "updated_at": 1766300000000 }
  ]
}
```

### Nudge ring, then a snooze

```json
{
  "nudges": [ { "habit_id": "019bc4…", "day": "2025-12-21", "step": 0, "due_at": 1766300400000 } ],
  "nudge_events": [
    { "id": "019bf209-…", "habit_id": "019bc4…", "day": "2025-12-21", "step": 0,
      "type": "shown", "device_id": "019bf1d2-…",
      "title_key": "not_checked_in_title_3", "body_key": "not_checked_in_body_7", "occurred_at": 1766300401000 }
  ]
}
```

```json
{
  "nudge_events": [
    { "id": "019bf20a-…", "habit_id": "019bc4…", "day": "2025-12-21", "step": 0,
      "type": "snoozed", "device_id": "019bf1d2-…",
      "title_key": null, "body_key": null, "occurred_at": 1766300460000 }
  ]
}
```

`title_key` and `body_key` are the wording the device displayed, on `shown` events only.

### Snapshot

A snapshot is the same shape: one change set holding every row of the record. Its schema version travels in the envelope beside the payload, as an entry's does, never inside it.

```json
{
  "habits": [ "…every habit…" ],
  "sessions": [ "…every session…" ],
  "session_meta": [ "…every session's meta…" ],
  "nudges": [ "…every retained nudge…" ],
  "nudge_events": [ "…every retained event…" ]
}
```

### Schema versions

Every entry and snapshot carries the writer's record schema version. A device applies entries at or below its own version, reading older ones through its migrations' mapping, and **stops** at the first newer one: it keeps its position short of it and tells the user to update. It never skips an entry it cannot read, since every later entry may depend on it. The server neither checks nor converts versions.

## 6. Pings

After a `POST /v1/log` commits, the server pings each of the user's other enrolled devices that has an APNs token. The ping carries nothing; the device pulls as on any round.

- An HTTP/2 request to Apple with the APNs auth key: `apns-push-type: background`, `apns-priority: 5`, `apns-topic: com.nexusai.sleevesup`, body `{"aps":{"content-available":1}}`, and one `apns-collapse-id` per user so pings Apple has not delivered collapse into one.
- Sent to production; on `BadDeviceToken`, once to the sandbox, and the token's environment is remembered. A token both refuse, or one Apple answers `410 Unregistered`, is dropped.
- Best effort: iOS rations background pushes. Nothing depends on a ping arriving; the device syncs when opened.
- Android is never pinged. It syncs before each habit reminder decides whether to ring, and on its hourly reminder pass.

## 7. From today's draft

What changes for the code written against [`../sync-api.md`](../sync-api.md), on the v5.0 branch and in `sync-mock/`.

| Today's draft | This contract |
|---|---|
| `POST /v1/code` | `POST /v1/otp` |
| `POST /v1/sign-in` → `{token, accountId, entitled, accountHasRecord}` | `POST /v1/sign-in` → `{token, user_id, entitled, has_record, latest_seq}`; the device is one object |
| Batches: one record per batch, a whole `SyncCodec` record | Log entries: one local transaction's change set per entry, idempotent by `entry_id` |
| `GET /v1/batches?after=N` | `GET /v1/log?after=N` |
| Compaction: not designed | Snapshots, device-built, `snapshot_wanted` |
| `POST /v1/lease`, `DELETE /v1/lease/{id}` | `PUT /v1/lease`, `DELETE /v1/lease/{session_id}`, same rules |
| No device removal | `DELETE /v1/devices/{device_id}` |
| Update needed detected only from a newer record format | Also `426 update_needed` from the server's minimum build |
| A server restore: not designed | Every push, pull and snapshot upload carries the device's last known position; a restored server answers `log_diverged` |
