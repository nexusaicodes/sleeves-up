# Sync platform architecture (target)

**Status: proposed, not built.** The server side of paid sync, designed from scratch: what it is for, what it runs on, the one database that holds every customer, what each request writes, and how accounts, devices and the log live and die. The device side is [`app-data.md`](app-data.md); the contract between them is [`api.md`](api.md). Today's draft contract is [`../sync-api.md`](../sync-api.md), deployed from `sync-mock/` only as a scaffold with no logic, so this design is greenfield, and the backend is built from these pages alone.

## Contents

- [1. Principles](#1-principles)
- [2. Naming](#2-naming)
- [3. Components](#3-components)
  - [Hosting](#hosting)
  - [Environments and deploys](#environments-and-deploys)
  - [Mail](#mail)
- [4. Data model](#4-data-model)
  - [`accounts`](#accounts)
  - [`devices`](#devices)
  - [`enrolments`](#enrolments)
  - [`sign_in_codes`](#sign_in_codes)
  - [`auth_tokens`](#auth_tokens)
  - [`rate_counters`](#rate_counters)
  - [`push_registrations`](#push_registrations)
  - [`oplog`](#oplog)
  - [`snapshots`](#snapshots)
  - [`snapshot_parts`](#snapshot_parts)
  - [`leases`](#leases)
  - [`purchases`](#purchases)
  - [`account_deletions`](#account_deletions)
  - [`audit_events`](#audit_events)
- [5. Integrity](#5-integrity)
  - [Invariants](#invariants)
  - [Schema as SQL](#schema-as-sql)
- [6. Writes](#6-writes)
- [7. Flows](#7-flows)
  - [Sign-in and enrolment](#sign-in-and-enrolment)
  - [Push, pull and pings](#push-pull-and-pings)
  - [Joining with a snapshot](#joining-with-a-snapshot)
  - [The lease across devices](#the-lease-across-devices)
  - [Device removal](#device-removal)
  - [Purchases and entitlement](#purchases-and-entitlement)
  - [Account deletion](#account-deletion)
- [8. Lifecycles and retention](#8-lifecycles-and-retention)
  - [Lifecycles](#lifecycles)
  - [Retention](#retention)
- [9. Security and privacy](#9-security-and-privacy)
- [10. Operations](#10-operations)
  - [Scheduled jobs](#scheduled-jobs)
  - [Backups and restores](#backups-and-restores)
  - [Health and schema skew](#health-and-schema-skew)
  - [Logging](#logging)
  - [Runbooks](#runbooks)
- [11. Building the server](#11-building-the-server)
  - [Code layout](#code-layout)
  - [Libraries](#libraries)
  - [Local development](#local-development)
  - [Tests](#tests)

## 1. Principles

1. **The devices are the actors; the server relays and orders.** Each device records changes in its own database and sends them as log entries. The server:
   - **orders** every device's entries into one log per account, by assigning each a sequence number;
   - **stores** the log, and snapshots that devices build, so a new device can rebuild the record even when every other device is lost or broken;
   - **holds the lease**, the one piece of the record it interprets, so only one session is open across an account's devices;
   - **checks each device's anchor** against the log on every push, pull and snapshot upload, so a device learns when a restore lost entries it holds ([`api.md`](api.md#restore-check));
   - **identifies** accounts by email and devices by the id each install mints, and tells an account's other devices when something changed;
   - **verifies purchases** with the stores, keeps which account each one entitles, and answers an account's entitlement.
2. **It never merges, validates or reads the record.** A change set is text it stores and returns as sent; it reads only the envelope (ids, positions, the writer's schema version). Each value's type and format is checked by the devices, on writing and on applying ([`app-data.md`](app-data.md#types-and-formats)). That keeps the merge in one place (`:shared`, run identically on every device), keeps the server simple, and leaves the door open to end-to-end encryption: a change set could become ciphertext without the server changing.
3. **One database for every customer.** Every row of an account-owned table carries `account_id`, its primary key leads with it, and every query filters by the authenticated account. Three keys do not lead with it, because they are read across accounts on purpose: `auth_tokens.token_hash`, which finds the account; `enrolments_one_live`, which keeps a device in one account; and `purchases`' store key, which keeps a purchase with one account.
4. **Whoever creates a row mints its id**, a UUIDv7 ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)): the server mints the ids of `accounts`, `sign_in_codes`, `auth_tokens` and `audit_events`; the apps mint device, entry, snapshot and session ids. A device-minted id is what makes a repeated request harmless and a restore detectable.
5. **One request, one transaction, after every check.** A refusal stores nothing ([`api.md`](api.md#order-of-checks)); the two exceptions are counts: a wrong sign-in code's guess, and the rate counters every request adds to.
6. **A restore must be detectable and repairable.** Every entry's and snapshot's position and id outlive their change sets, so the restore check keeps working; the writes a restore would undo are each recorded as an audit event, which the runbook reads from the database being replaced and replays ([§10](#backups-and-restores)).
7. **The least personal data that works.** An email is the only personal datum kept; no name, phone number, hardware id or location. The one other is an IP address, held only as a keyed hash for a day to limit code requests ([`rate_counters`](#rate_counters)), and never logged.

## 2. Naming

The rules of [`README.md`](README.md#naming-conventions) apply, its vocabulary table included. What only the server adds:

| Rule | Example |
|---|---|
| The log is named for the container, as the device's outbox is | `oplog` (the device's `outbox` drains into it) |
| Instants are `timestamptz` in the database; the API carries them as RFC 3339 strings, and the record's, inside change sets, as epoch milliseconds ([`api.md`](api.md#wire-format)) | `enrolled_at`, `expires_at` |
| A row that ends but is kept has a status and the instant it ended | `enrolments.status` `enrolled` or `removed`, with `removed_at` |
| A secret is stored only as its hash, and the column says so | `code_hash`, `token_hash` |
| A count is `<thing>_count`, a size in bytes `<thing>_bytes` | `attempt_count`, `part_count`, `size_bytes` |
| A column the device also has keeps the device's name | `change_set`, `record_schema_version`, `entry_id`, `snapshot_id`, `through_seq` |

## 3. Components

```mermaid
flowchart LR
    A[Android app] & I[iOS app] -->|HTTPS, HAL JSON| API[API service<br/>stateless]
    API --> DB[(Platform database<br/>one, all customers)]
    API --> MAIL[Mail sender<br/>sign-in codes, deletion mail]
    API --> APNS[APNs<br/>silent pings to iPhones]
    API --> STORES[Play Developer API<br/>App Store Server API]
    STORES -.->|notifications| API
    JOBS[Scheduled jobs<br/>deletion, cleanup, reconciliation] --> DB
    JOBS --> MAIL
```

| Component | Does | Notes |
|---|---|---|
| **API service** | Every resource in [`api.md`](api.md) | Stateless; any instance serves any request. Authenticates by bearer token, stamps device activity, runs each request's writes in one transaction ([§6](#6-writes)) |
| **Platform database** | Every table in [§4](#4-data-model) | One database for all customers. Encrypted at rest; point-in-time recovery for 14 days |
| **Mail sender** | Sends the 6-digit sign-in code, and a deletion's receipt, cancellation notice and confirmation | A transactional mail service. Those four are the only mail it sends; replies to a mailed deletion request come from the support mailbox, which is not part of the platform |
| **APNs** | Silent pings to an account's iPhones after a push | No SDK in the app: an HTTP/2 request with the APNs auth key ([`api.md`](api.md#7-pings)). Android gets no ping |
| **Store verification** | Reads a purchase from its store, acknowledges it to Play, re-ties it on Apple | Play Developer API, App Store Server API ([§7](#purchases-and-entitlement)) |
| **Store notifications** | Two endpoints the stores call when a purchase completes, is refunded or is revoked | Play's real-time developer notifications (through Pub/Sub push) and App Store Server Notifications V2. Not part of the client contract: no client follows them |
| **Audit trail** | Keeps the writes a restore would undo: device removals, sign-outs, and each deletion's request, cancellation and start | The `audit_events` table. A restore leaves the database it replaces readable, and the runbook replays that database's events after the restore point ([§10](#backups-and-restores)) |
| **Scheduled jobs** | Carry out due account deletions, reconcile purchases with the stores, delete ended codes, revoked tokens and old audit events, clear change sets and snapshot parts retention no longer keeps, delete unfinished snapshot parts and expired leases | Idempotent; safe to run twice ([§10](#scheduled-jobs)) |

### Hosting

**Decided: AWS, in `ap-south-1` (Mumbai), every resource declared in OpenTofu.** One region holds the database and every service, so an account's data stays in India. Outside it are only what the platform calls or cannot host: APNs, the stores' APIs, and a Google Cloud Pub/Sub topic that carries Play's notifications to the API.

**Decided: PostgreSQL.** The sequence number, the enrolment rule and the lease each want a transaction and a constraint, which it gives directly; [§5](#schema-as-sql) is the schema in its dialect. **Decided: Go** for the server, one binary for the API and the jobs. `sync-mock/` (API Gateway, Lambda, DynamoDB) stays what it is, a scaffold for builds on real devices, and is not the production design.

| Component | On AWS | Configuration |
|---|---|---|
| **API service** | An API Gateway HTTP API in front of one Lambda function | Go on `provided.al2023`, arm64. One function serves every route. Reserved concurrency 40, and each instance holds one database connection, so connections stay bounded without a proxy. It connects with RDS's IAM database authentication: the function's role may connect as its own database user ([Environments and deploys](#environments-and-deploys)), and the login token is signed inside the function, with no network call and no stored password. The stage's throttle answers `429` before that cap is reached, which the apps read as `rate_limited` ([`api.md`](api.md#codes)). A Lambda request or reply is at most 6 MB, which is why snapshots travel in parts of at most 2 MiB ([`api.md`](api.md#snapshots)) |
| **Scheduled jobs** | EventBridge Scheduler, invoking the same binary in a second function | One schedule per job ([§10](#scheduled-jobs)); reserved concurrency 2, so jobs never take the API's connections. A run starts no new work after 10 minutes, inside Lambda's 15, and the next run picks up |
| **Platform database** | RDS for PostgreSQL 17, single-AZ | `db.t4g.small` to start, gp3 storage that grows on its own, encrypted with KMS. Point-in-time recovery for 14 days, deletion protection on, no public endpoint. The database's host is an SSM parameter the functions read, which is how a restore points them at the new instance ([§10](#backups-and-restores)). The master password, for emergencies only, is a `SecureString` parameter that no function can read. Snapshot parts are its largest data, the latest two snapshots of each account: some 60 GB at 10,000 accounts of 3 MiB each. A zone outage stops sync until RDS recovers it; the apps work offline meanwhile |
| **Mail sender** | SES | The domain verified with DKIM, SPF and DMARC; out of SES's sandbox before launch. Bounces and complaints go to SES's suppression list |
| **Store notifications** | Two routes on the HTTP API; for Play, a Google Cloud Pub/Sub topic and push subscription | The Google Cloud project, topic and subscription are declared in the same OpenTofu configuration, with the Google provider. Each store gives an app one target, so all of them go to production ([Environments and deploys](#environments-and-deploys)) |
| **Secrets and switches** | SSM Parameter Store | Secrets as `SecureString` parameters, encrypted with KMS: the sign-in code HMAC key, with a current and a previous value so a code mailed before a rotation still works ([Runbooks](#runbooks)), the APNs auth key, Play's service account key, Apple's API key. Switches as plain parameters: each app's minimum build and the deletion switch ([§10](#health-and-schema-skew)). The functions read them at start and refresh them every minute; a refresh that fails keeps the last values |
| **Network** | One VPC, private subnets in two zones, a NAT instance | The functions and RDS in private subnets. Outbound calls (APNs, the stores, SES, SSM) leave through one `t4g.nano` NAT instance (fck-nat) in an auto scaling group of one, replaced if it fails. While the NAT instance is replaced, a few minutes: running functions keep serving, since database logins need no network call and they keep their last parameters; a function starting then cannot read its parameters and answers `5xx`, which the apps retry; mail, pings and store calls fail and are retried by the next round or run |
| **Alerts** | CloudWatch alarms, an SNS topic, email | The functions publish the health figures in [§10](#health-and-schema-skew) as metrics. Each alarm notifies the topic, which mails the operator |
| **DNS and certificates** | Route 53, ACM | The product's own domain, not yet bought; written `<domain>` here. The platform takes only the `api-` hosts: the domain itself serves the marketing site, which is not part of the platform |

### Environments and deploys

**Decided: staging and production in one AWS account**, built from the same OpenTofu modules. Every resource name starts with the environment (`sleeves-up-stag-…`, `sleeves-up-prod-…`), and each environment's IAM roles reach only that environment's resources.

| | Staging | Production |
|---|---|---|
| **API root** (`SYNC_BASE_URL`) | `https://api-stag.<domain>/` | `https://api-prod.<domain>/` |
| **Builds that use it** | Debug builds of both apps | Every release build, including TestFlight and Play's testing tracks, since they are the binaries that ship |
| **Database** | `db.t4g.micro`, point-in-time recovery for 1 day | As in [Hosting](#hosting) |
| **Purchases** | Sandbox and Play test purchases | Production and sandbox purchases ([Purchases and entitlement](#purchases-and-entitlement)) |
| **Store notifications** | None: it learns of a purchase when the app registers it, and of a refund from the daily reconciliation jobs | All of them: Play's one topic, and Apple's production and sandbox URLs alike, since TestFlight and App Review purchases are sandbox purchases registered here. One whose tie names an account production does not hold, such as a staging account, changes nothing |
| **Data** | Never copied from production | Never copied anywhere |

- **Where the code lives:** the Go server in `server/`, and the OpenTofu configuration in `infra/`, beside the apps, so a contract change and its server change land in one pull request. The change that adds them adds their lines to `CLAUDE.md`'s layout, and the runbooks go in `docs/runbooks/`.
- **OpenTofu state** lives in one versioned, encrypted S3 bucket, a state file per environment, with OpenTofu's S3 lockfile in place of a lock table. A small `infra/bootstrap/` configuration creates that bucket and the deploy roles, and is applied once by hand.
- **Deploys run from GitHub Actions.** A workflow takes an environment's deploy role through GitHub's OIDC provider, so no AWS key is stored. Every pull request that touches `server/` or `infra/` gets `tofu plan` for both environments. A merge applies to staging. Production applies the same commit's plan and build only after an approval in the repository's `production` environment.
- **One build, promoted.** CI builds the Go binary once per commit; staging and production run the same zip.
- **Schema migrations** run before the code that needs them. A deploy updates the job function to the new build, invokes it in migration mode, and only then updates the API function. Each migration works with the code already running (add first, drop in a later release), so a deploy never needs downtime.
- **Three database users**, each logging in by IAM database authentication: the API's and the jobs' read and write rows, and cannot change the schema; the migration user owns the schema, and only the migration step logs in as it. The jobs' user alone may delete an account's rows wholesale, as deletion's phases do.

### Mail

**Decided: four mails, each in the user's language, sent from one address.** The platform mails nothing else: no newsletter, no reminder, no marketing.

| Mail | Sent | Must say | Language from |
|---|---|---|---|
| **Sign-in code** | After `POST sync:sign-in-codes` answers | The six digits, large; that the code works once, for ten minutes; that someone who did not ask can ignore it | The request's `Accept-Language` |
| **Deletion receipt** | When a deletion is requested | The date and time it will be carried out, in UTC; that the account works until then; how to cancel: open the app on any of the account's devices, then Sync; what goes (the server's copy and the account) and what stays (each device's record, and the purchase, which a new account can claim) | The request's `Accept-Language`; a mailed request's, as the operator records it |
| **Cancellation notice** | When a pending deletion is cancelled | That nothing will be deleted, and that it was cancelled from one of the account's devices | The request's `Accept-Language` |
| **Deletion confirmation** | When the deletion job finishes | That the account and the server's copy are deleted; that backups age out within 14 days; that each device keeps its record and can set up again; that the purchase can be claimed by a new account | `account_deletions.language`, kept from the request |

- **Languages:** English (UK) and Arabic, the app's two ([`../conventions.md`](../conventions.md#languages-and-digits)). The server reads `Accept-Language` and picks Arabic when Arabic comes before English in it, English otherwise ([`api.md`](api.md#wire-format)). Arabic mail is right to left. The text follows the app's own rules ([`../conventions.md`](../conventions.md)): every number in Latin digits; every count through its language's plural forms, Arabic's six included ("seven days", "ten minutes", "14 days"); every date in its language's own order and month names, with the time in UTC.
- **From** `Sleeves Up <sync@<domain>>`, with `Reply-To` the support mailbox. The domain is verified in SES, with DKIM, SPF and DMARC ([Hosting](#hosting)).
- **Form:** plain text and a simple HTML part with the same words. No image, no tracking pixel, no link: a code is typed, and a deletion is cancelled in the app. Never the other platform's name; "your devices" covers them all.
- **Templates** live in the server code, one file per mail and language ([Code layout](#code-layout)); a new mail or a changed one is reviewed in both languages before it ships.

## 4. Data model

```mermaid
erDiagram
    accounts ||--o{ enrolments : enrols
    devices ||--o{ enrolments : "is enrolled"
    accounts ||--o{ auth_tokens : holds
    devices ||--o{ auth_tokens : "signed in on"
    devices ||--o| push_registrations : "pinged at"
    accounts ||--o{ oplog : owns
    accounts ||--o{ snapshots : owns
    accounts ||--o{ snapshot_parts : owns
    snapshots ||..o{ snapshot_parts : "content (no key)"
    accounts ||--o| leases : holds
    accounts ||--o{ purchases : "is entitled by"
    account_deletions |o..o| accounts : "deletes (no key)"
    audit_events }o..o| accounts : "names (no key)"

    accounts {
        uuid id PK
        text email UK "null once its deletion starts"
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
    rate_counters {
        text key PK "limit and subject"
        timestamptz window_started_at PK
        int request_count
    }
    sign_in_codes {
        uuid id PK
        text email
        text code_hash
        int attempt_count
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
        text change_set "opaque; null once cleared"
        timestamptz created_at
    }
    snapshots {
        uuid account_id PK
        bigint through_seq PK
        uuid snapshot_id UK "per account"
        uuid device_id
        int record_schema_version
        text status "stored | cleared"
        int part_count
        bigint size_bytes
        timestamptz created_at
        timestamptz cleared_at
    }
    snapshot_parts {
        uuid account_id PK
        uuid snapshot_id PK
        int part_no PK
        uuid device_id
        bytea content "opaque, at most 2 MiB"
        timestamptz created_at
    }
    leases {
        uuid account_id PK
        uuid session_id
        uuid device_id
        timestamptz expires_at
        timestamptz updated_at
    }
    purchases {
        text store PK "play | app_store"
        text store_purchase_id PK
        uuid account_id FK
        text product_id
        text environment "production | sandbox"
        text status "active | revoked"
        timestamptz purchased_at
        timestamptz registered_at
        timestamptz acknowledged_at
        timestamptz revoked_at
    }
    account_deletions {
        uuid account_id PK
        text status "pending | started"
        uuid requested_by_device_id
        text email "copied in at the start"
        text language "en | ar"
        timestamptz requested_at
        timestamptz due_at
        timestamptz started_at
    }
    audit_events {
        uuid id PK
        text kind "device_removed | signed_out | deletion_requested | deletion_cancelled | deletion_started"
        uuid account_id
        uuid device_id
        timestamptz created_at
    }
```

The tables fall into six groups, described in this order: who the account is and where (`accounts`, `devices`, `enrolments`), signing in and its limits (`sign_in_codes`, `auth_tokens`, `rate_counters`), reaching a device (`push_registrations`), the record's relay (`oplog`, `snapshots`, `snapshot_parts`, `leases`), what entitles the account (`purchases`), and what must outlive an account (`account_deletions`, `audit_events`). `sign_in_codes` stands apart: a code is asked for by email, before any account exists.

### `accounts`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | uuid | no | Primary key, minted by the server at first sign-in; the `account_id` the apps store. Apple's `appAccountToken` and Play's `obfuscatedAccountId` carry it, which is why it is a UUID. |
| `email` | text | yes | Unique, compared case-insensitively. The only personal data the platform holds. Set to null when the account's deletion starts, which frees the address for a new account at once ([§7](#account-deletion)). |
| `last_seq` | bigint | no | The highest sequence number assigned in this account's log; 0 before the first push. Advanced in the push's transaction, under the row's lock. The API's `latest_seq`. |
| `created_at` | timestamptz | no | First successful sign-in. |

### `devices`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | uuid | no | Primary key. Minted by the app (`device.device_id`), one per install: a reinstall is a new device, on iOS too, where the app also removes a sign-in token the Keychain kept from a previous install ([`app-data.md`](app-data.md#device-never-leaves-this-install)). Never a hardware identifier. |
| `platform` | text | no | `android` or `ios`. |
| `model` | text | no | As the system reports it (`Build.MODEL`, `UIDevice.model`), never a name the user gave the device. Updated at each sign-in. |
| `created_at` | timestamptz | no | First sign-in from this install. |
| `last_active_at` | timestamptz | no | Stamped by authenticated requests, **at most once every five minutes per device**, so the row is not rewritten on every request. |

Not account-owned: an install can be enrolled with one account, removed, and signed into another, and both accounts' logs still name it.

### `enrolments`

Which installs an account has been signed in on.

| Column | Type | Null | Rules |
|---|---|---|---|
| `account_id`, `device_id` | uuid | no | Primary key together; each references its table. |
| `status` | text | no | `enrolled` or `removed`. A removed row is kept, so the device list and the log can still name the device. |
| `enrolled_at` | timestamptz | no | The latest sign-in that enrolled it. |
| `removed_at` | timestamptz | yes | Null exactly while enrolled. |

- **A device is enrolled with at most one account at a time** (a partial unique index on `device_id` where `status = 'enrolled'`), because an install's record belongs to one account. Signing that install into another account removes its old enrolment and revokes its tokens for the old account, in the same transaction.
- An account's devices are the rows with `status = 'enrolled'`.

### `sign_in_codes`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | uuid | no | Primary key. |
| `email` | text | no | The address the code was sent to. No account may exist yet. |
| `code_hash` | text | no | HMAC-SHA-256 of the code under a server secret. The code itself is never stored. |
| `attempt_count` | int | no | Wrong guesses so far, from 0; the code dies at five. |
| `expires_at` | timestamptz | no | Ten minutes after creation; set to now when a newer code for the email voids it. |
| `consumed_at` | timestamptz | yes | Set by the sign-in that used it; a code works once. |
| `created_at` | timestamptz | no | For the rate limits ([§9](#9-security-and-privacy)). |

A code is live while unconsumed, unexpired and under five wrong guesses. A sign-in checks the email's newest code only.

**Decided: the code's values.** Six digits, ten minutes, five wrong guesses per code, and at most 5 codes per email an hour and 10 a day, 20 per IP an hour. An attacker who knows an address gets at most 50 guesses a day at a million codes: 1 in 20,000 a day, under 2% across a year of trying without pause, and every try mails a code to the address's owner. The daily cap is what holds that bound; without it, 25 guesses an hour would reach about 20% a year.

### `auth_tokens`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | uuid | no | Primary key. Never shown to a client: the API names the calling token `sync:current-token` ([`api.md`](api.md#tokens)). |
| `account_id`, `device_id` | uuid | no | Whose token, signed in where. |
| `token_hash` | text | no | Unique. SHA-256 of the token, which is 256 random bits sent as 43 base64url characters (the API allows up to 64, room to change); the token itself is shown once, in the reply that creates it (`POST sync:tokens`). |
| `created_at` | timestamptz | no | — |
| `revoked_at` | timestamptz | yes | Null while valid. A revoked or unknown token gets `signed_out` on any request. |

Tokens do not expire on a clock: sync cannot be turned off, and a device that has not synced in months must still be able to. They end by revocation: sign-out of an unfinished setup, device removal, signing the install into another account, account deletion.

### `rate_counters`

The counts behind the rate limits ([`api.md`](api.md#sizes-and-rates)), since a function keeps no state between requests and the gateway cannot limit per token. One row per limit, subject and fixed window.

| Column | Type | Null | Rules |
|---|---|---|---|
| `key`, `window_started_at` | text, timestamptz | no | Primary key together. `key` is the limit and its subject: `codes_per_ip:` and the HMAC of the address under the code key, so the table holds no address; `requests_per_token:` and the token's id. `window_started_at` is the start of the hour or minute the count is for. |
| `request_count` | int | no | Requests counted in the window, from 1. |

A request adds 1 with one upsert, as its own statement before the request's transaction, and is refused `rate_limited` once the count passes the limit; `Retry-After` is the time left in the window. Codes per email need no counter: `sign_in_codes` holds them, with their `created_at`. Windows over a day old are deleted by the cleanup job, so an address's HMAC is kept a day at most.

### `push_registrations`

Where to ping a device: its push service, its token there, and which environment took it.

| Column | Type | Null | Rules |
|---|---|---|---|
| `device_id` | uuid | no | Primary key: one registration per device; a new one replaces it. |
| `service` | text | no | The push service: `apns`. Android registers none. |
| `token` | text | no | The APNs device token, hex. |
| `environment` | text | no | `production`, or `sandbox` once production refused the token and the sandbox took it (a development build). A new token starts at `production`. |
| `updated_at` | timestamptz | no | — |

Deleted when Apple answers `410 Unregistered`, when both environments refuse the token, and when the device is removed or signs out.

### `oplog`

One row per entry a device pushed, in the order the server accepted them. An entry is one local transaction's change set; the server sees only its envelope (who, when, which order, which schema) and never what tables or rows it touches.

| Column | Type | Null | Rules |
|---|---|---|---|
| `account_id`, `seq` | uuid, bigint | no | Primary key together. `seq` is strictly increasing per account, with no gaps inside one push. |
| `entry_id` | uuid | no | Unique per account: the device's outbox id. A second push of the same entry returns the stored `seq` and writes nothing. |
| `device_id` | uuid | no | The device that pushed it. |
| `record_schema_version` | int | no | The writer's record schema version. |
| `change_set` | text | yes | Opaque. Stored and returned exactly as sent. Cleared (null) once retention no longer keeps it; the row stays, so a device's anchor can still be checked against `seq` and `entry_id` ([`api.md`](api.md#restore-check)). About 24 bytes a row remain: a heavy user's year of entries is under 200 KB. |
| `created_at` | timestamptz | no | Accepted at. |

### `snapshots`

A device-built copy of an account's whole record as of one log position.

| Column | Type | Null | Rules |
|---|---|---|---|
| `account_id`, `through_seq` | uuid, bigint | no | Primary key together. `through_seq` is the log position the snapshot covers through, never beyond `accounts.last_seq`. |
| `snapshot_id` | uuid | no | Unique per account: minted by the uploading device. A second upload of the same snapshot returns the stored one and writes nothing. Checked like an entry's `entry_id` when a device's anchor is a position only this snapshot covers. |
| `device_id` | uuid | no | The device that built it. |
| `record_schema_version` | int | no | The builder's record schema version. |
| `status` | text | no | `stored` while its parts are kept; `cleared` once two newer snapshots exist and the cleanup job has deleted its parts. The row stays, for the restore check. |
| `part_count` | int | no | How many parts hold its content, 1 to 8. |
| `size_bytes` | bigint | no | The content's size, gzip-compressed: the parts' sizes summed. |
| `created_at` | timestamptz | no | When it was stored. |
| `cleared_at` | timestamptz | yes | When its parts were deleted. Null exactly while `stored`. |

The latest two keep their parts, so a snapshot being replaced never leaves a joining device with nothing.

### `snapshot_parts`

A snapshot's content, the gzip-compressed record, in pieces small enough for one request ([`api.md`](api.md#snapshots)). Parts arrive before their snapshot's row: storing the snapshot checks they are all there.

| Column | Type | Null | Rules |
|---|---|---|---|
| `account_id`, `snapshot_id`, `part_no` | uuid, uuid, int | no | Primary key together. `part_no` runs from 1 to the snapshot's `part_count`, at most 8. No foreign key to `snapshots`, since the parts come first. |
| `device_id` | uuid | no | The device sending it. |
| `content` | bytea | no | 1 byte to 2 MiB, opaque. Already compressed, so PostgreSQL's own compression gains nothing. |
| `created_at` | timestamptz | no | When it was sent. |

A part sent again replaces the earlier one until its snapshot is stored; after that, it is never written again. **One upload in progress per device:** a part for a new snapshot deletes the sending device's parts of any other snapshot not stored, in the same transaction. So a device that gave up an upload, or crashed in one, never has its old parts counted against its next, and a device's unstored parts never pass one snapshot's 16 MiB. Parts no snapshot row names are deleted a day after they were sent.

### `leases`

| Column | Type | Null | Rules |
|---|---|---|---|
| `account_id` | uuid | no | Primary key: one lease per account. |
| `session_id` | uuid | no | The open session it holds; quoted, the lease's entity tag ([`api.md`](api.md#leases)). |
| `device_id` | uuid | no | The holder: the device that checked in. |
| `expires_at` | timestamptz | no | The session's own midnight in its check-in zone, as the client computes it. Live while `now < expires_at`. |
| `updated_at` | timestamptz | no | — |

A release deletes the row. An expired row is treated as no lease, replaced by the next grant, and deleted by the cleanup job.

### `purchases`

One row per store purchase registered to an account. **The row, not the store's tie, says which account a purchase entitles.** The tie (Play's `obfuscatedExternalAccountId`, Apple's `appAccountToken`, both the account's `id`) is the claim the app made at purchase time, and is checked only when a purchase is first registered ([§7](#purchases-and-entitlement)).

| Column | Type | Null | Rules |
|---|---|---|---|
| `store`, `store_purchase_id` | text | no | Primary key together. `store` is `play` or `app_store`; `store_purchase_id` is Play's purchase token, or Apple's `originalTransactionId`. One purchase, one row, so one account. |
| `account_id` | uuid | no | The account it entitles. |
| `product_id` | text | no | `sync_lifetime`, the one product, a non-consumable on both stores. |
| `environment` | text | no | `production`, or `sandbox`: a Play license tester's test purchase, or Apple's sandbox (TestFlight, App Review). |
| `status` | text | no | `active`, or `revoked` once the store refunded, voided or revoked it. A reversed refund makes it `active` again. |
| `purchased_at` | timestamptz | no | The store's purchase time. |
| `registered_at` | timestamptz | no | When it was registered to this account. |
| `acknowledged_at` | timestamptz | yes | Play only: when the server acknowledged it to Play. Null on Apple, and until the acknowledgement lands. |
| `revoked_at` | timestamptz | yes | Null exactly while `active`. |

- **The account's `entitlement`** is `lifetime` while it has an `active` row, otherwise `none`. It is worked out on each read, never stored.
- The apps cache none of it: each reads `entitlement` from the account.
- Rows go with the account; deleting it frees its purchases for a new account to claim.

### `account_deletions`

The deletion queue: one row per account whose deletion is pending or under way. It outlives the account row, so it carries no foreign key, and it is deleted as the deletion's last step ([§7](#account-deletion)).

| Column | Type | Null | Rules |
|---|---|---|---|
| `account_id` | uuid | no | Primary key: one deletion per account. |
| `status` | text | no | `pending` through the grace period, `started` once the deletion job has locked the account out. Cancelling a `pending` row deletes it; a `started` one cannot be cancelled. |
| `requested_by_device_id` | uuid | yes | The device that asked; null when the operator queued it from a mailed request. |
| `email` | text | yes | The account's address, copied in when the deletion starts, so the confirmation can be mailed after `accounts.email` is cleared. Null exactly while `pending`. |
| `language` | text | no | `en` or `ar`: the language of the request, for the confirmation mailed when the deletion finishes ([Mail](#mail)). |
| `requested_at` | timestamptz | no | When it was asked for. |
| `due_at` | timestamptz | no | `requested_at` plus seven days: when the job may start it. |
| `started_at` | timestamptz | yes | When the job locked the account out. Null exactly while `pending`. |

A second request while one is pending keeps the first, so `due_at` never moves later.

### `audit_events`

The audit trail: each device removal, sign-out, and each deletion's request, cancellation and start, written in the same transaction as the change it records, so the change and its audit event commit or fail together. Kept 90 days; a restore is repaired from the replaced database's rows ([§10](#backups-and-restores)).

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | uuid | no | Primary key, minted by the server. A replay skips an id the restored database already holds. |
| `kind` | text | no | `device_removed`, `signed_out`, `deletion_requested`, `deletion_cancelled` or `deletion_started`. |
| `account_id` | uuid | no | The account it concerns. No foreign key: a deletion's events outlive the account row. |
| `device_id` | uuid | yes | The device removed, signed out, or asking for or cancelling a deletion; null for a request queued from mail, and for `deletion_started`. |
| `created_at` | timestamptz | no | When the change committed: the time a replay goes by. |

Not account-owned in the tenant sense: no request reads it.

## 5. Integrity

### Invariants

Each rule the platform must never break, and what keeps it.

| Invariant | Kept by |
|---|---|
| A device is enrolled with at most one account | The partial unique index `enrolments_one_live`; sign-in removes the old enrolment in its transaction |
| An account's log has one order: `seq` strictly increasing, no gaps inside a push | `seq` assigned from `accounts.last_seq` under the account row's lock, in the push's transaction; the primary key `(account_id, seq)` |
| An entry is stored once | The unique key `(account_id, entry_id)`; a push skips ids already stored |
| A snapshot is stored once, and only forward | The unique key `(account_id, snapshot_id)`; the upload checks `through_seq` newer than the latest and not beyond `last_seq`, in its transaction |
| One lease per account, granted by one rule | The primary key `account_id`; each grant reads and writes the row under its lock ([`api.md`](api.md#leases) gives the cases) |
| The restore check outlives retention | Clearing sets a log entry's `change_set` to null, and a snapshot's `status` to `cleared`, and never deletes the row; rows go only with the account |
| A stored snapshot has all its parts | Storing it checks parts 1 to `part_count` present and summing to `size_bytes`, in the transaction that inserts the row; the cleanup job marks a row `cleared` and deletes its parts in one transaction |
| No secret can be read from the database | Codes as HMACs and tokens as hashes; every key in SSM Parameter Store, encrypted ([Hosting](#hosting)) |
| One account never reads another's rows | Every account-owned key leads with `account_id`; every query filters by the authenticated account; a path's account id is checked against it ([`api.md`](api.md#9-reference-layout)) |
| A store purchase entitles one account | The primary key `(store, store_purchase_id)`; registration checks the row before the store's tie ([§7](#purchases-and-entitlement)) |
| A refusal stores nothing | Every check runs before the request's one transaction ([`api.md`](api.md#order-of-checks)) |
| A deleted account never comes back, and a cancelled deletion never runs | A deletion's request, cancellation and start each write an audit event in their own transaction; after a restore, the runbook replays them in order from the database it replaced ([§10](#backups-and-restores)) |
| A deletion is never left half done | Each of the job's phases can be repeated and picks up where a crash left it; the job runs hourly until the queue row is gone ([§7](#account-deletion)) |
| Every removal, sign-out and deletion step reaches the audit trail | Its `audit_events` row commits in the same transaction, or neither does |

### Schema as SQL

The reference schema, in PostgreSQL.

```sql
CREATE TABLE accounts (
  id          uuid PRIMARY KEY,
  email       text,
  last_seq    bigint NOT NULL DEFAULT 0,
  created_at  timestamptz NOT NULL
);
CREATE UNIQUE INDEX accounts_email ON accounts (lower(email));

CREATE TABLE devices (
  id              uuid PRIMARY KEY,
  platform        text NOT NULL CHECK (platform IN ('android', 'ios')),
  model           text NOT NULL,
  created_at      timestamptz NOT NULL,
  last_active_at  timestamptz NOT NULL
);

CREATE TABLE enrolments (
  account_id   uuid NOT NULL REFERENCES accounts,
  device_id    uuid NOT NULL REFERENCES devices,
  status       text NOT NULL CHECK (status IN ('enrolled', 'removed')),
  enrolled_at  timestamptz NOT NULL,
  removed_at   timestamptz,
  PRIMARY KEY (account_id, device_id),
  CHECK ((status = 'enrolled') = (removed_at IS NULL))
);
CREATE UNIQUE INDEX enrolments_one_live ON enrolments (device_id) WHERE status = 'enrolled';

CREATE TABLE sign_in_codes (
  id           uuid PRIMARY KEY,
  email        text NOT NULL,
  code_hash    text NOT NULL,
  attempt_count  int NOT NULL DEFAULT 0,
  expires_at   timestamptz NOT NULL,
  consumed_at  timestamptz,
  created_at   timestamptz NOT NULL
);
CREATE INDEX sign_in_codes_email ON sign_in_codes (lower(email), created_at);

CREATE TABLE auth_tokens (
  id          uuid PRIMARY KEY,
  account_id  uuid NOT NULL REFERENCES accounts,
  device_id   uuid NOT NULL REFERENCES devices,
  token_hash  text NOT NULL UNIQUE,
  created_at  timestamptz NOT NULL,
  revoked_at  timestamptz
);
CREATE INDEX auth_tokens_live ON auth_tokens (account_id, device_id) WHERE revoked_at IS NULL;

CREATE TABLE rate_counters (
  key                text NOT NULL,
  window_started_at  timestamptz NOT NULL,
  request_count      int NOT NULL,
  PRIMARY KEY (key, window_started_at)
);

CREATE TABLE push_registrations (
  device_id    uuid PRIMARY KEY REFERENCES devices,
  service      text NOT NULL CHECK (service IN ('apns')),
  token        text NOT NULL,
  environment  text NOT NULL CHECK (environment IN ('production', 'sandbox')),
  updated_at   timestamptz NOT NULL
);

CREATE TABLE oplog (
  account_id             uuid NOT NULL REFERENCES accounts,
  seq                    bigint NOT NULL,
  entry_id               uuid NOT NULL,
  device_id              uuid NOT NULL REFERENCES devices,
  record_schema_version  int NOT NULL,
  change_set             text,
  created_at             timestamptz NOT NULL,
  PRIMARY KEY (account_id, seq),
  UNIQUE (account_id, entry_id)
);

CREATE TABLE snapshots (
  account_id             uuid NOT NULL REFERENCES accounts,
  through_seq            bigint NOT NULL,
  snapshot_id            uuid NOT NULL,
  device_id              uuid NOT NULL REFERENCES devices,
  record_schema_version  int NOT NULL,
  status                 text NOT NULL CHECK (status IN ('stored', 'cleared')),
  part_count             int NOT NULL CHECK (part_count BETWEEN 1 AND 8),
  size_bytes             bigint NOT NULL,
  created_at             timestamptz NOT NULL,
  cleared_at             timestamptz,
  CHECK ((status = 'stored') = (cleared_at IS NULL)),
  PRIMARY KEY (account_id, through_seq),
  UNIQUE (account_id, snapshot_id)
);

CREATE TABLE snapshot_parts (
  account_id   uuid NOT NULL REFERENCES accounts,
  snapshot_id  uuid NOT NULL,
  part_no      int NOT NULL CHECK (part_no BETWEEN 1 AND 8),
  device_id    uuid NOT NULL REFERENCES devices,
  content      bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 2097152),
  created_at   timestamptz NOT NULL,
  PRIMARY KEY (account_id, snapshot_id, part_no)
);
ALTER TABLE snapshot_parts ALTER COLUMN content SET STORAGE EXTERNAL;

CREATE TABLE leases (
  account_id  uuid PRIMARY KEY REFERENCES accounts,
  session_id  uuid NOT NULL,
  device_id   uuid NOT NULL REFERENCES devices,
  expires_at  timestamptz NOT NULL,
  updated_at  timestamptz NOT NULL
);

CREATE TABLE purchases (
  store              text NOT NULL CHECK (store IN ('play', 'app_store')),
  store_purchase_id  text NOT NULL,
  account_id         uuid NOT NULL REFERENCES accounts,
  product_id         text NOT NULL,
  environment        text NOT NULL CHECK (environment IN ('production', 'sandbox')),
  status             text NOT NULL CHECK (status IN ('active', 'revoked')),
  purchased_at       timestamptz NOT NULL,
  registered_at      timestamptz NOT NULL,
  acknowledged_at    timestamptz,
  revoked_at         timestamptz,
  PRIMARY KEY (store, store_purchase_id),
  CHECK ((status = 'active') = (revoked_at IS NULL))
);
CREATE INDEX purchases_account ON purchases (account_id);

CREATE TABLE account_deletions (
  account_id              uuid PRIMARY KEY,
  status                  text NOT NULL CHECK (status IN ('pending', 'started')),
  requested_by_device_id  uuid,
  email                   text,
  language                text NOT NULL CHECK (language IN ('en', 'ar')),
  requested_at            timestamptz NOT NULL,
  due_at                  timestamptz NOT NULL,
  started_at              timestamptz,
  CHECK ((status = 'pending') = (started_at IS NULL)),
  CHECK ((status = 'pending') = (email IS NULL))
);
CREATE INDEX account_deletions_due ON account_deletions (due_at) WHERE status = 'pending';

CREATE TABLE audit_events (
  id          uuid PRIMARY KEY,
  kind        text NOT NULL CHECK (kind IN ('device_removed', 'signed_out', 'deletion_requested', 'deletion_cancelled', 'deletion_started')),
  account_id  uuid NOT NULL,
  device_id   uuid,
  created_at  timestamptz NOT NULL
);
CREATE INDEX audit_events_created ON audit_events (created_at);
```

## 6. Writes

Every API operation, with what it checks and what its one transaction writes, so each table's writers are listed in one place. The checks run first, in the API's order ([`api.md`](api.md#order-of-checks)); the cases each operation answers are in [`api.md`](api.md#5-resources).

| Operation | Checks | Rows written, in one transaction | After the commit |
|---|---|---|---|
| **Ask for a code** (`POST sync:sign-in-codes`) | Rate limits per email (hour and day, counted from `sign_in_codes`) and per IP (`rate_counters`) | `sign_in_codes` insert; the email's earlier live codes get `expires_at` = now | The code is mailed |
| **Sign in** (`POST sync:tokens`) | The email's newest code: live, and its hash matches | Wrong: `attempt_count` + 1, one of the two writes a refusal makes (the other is the rate counters). Right: the code's `consumed_at`; an `accounts` insert on a new email; a `devices` upsert (`platform`, `model`); any `enrolled` row of this device with another account becomes `removed`, with its tokens there revoked; this account's row `enrolled`, `enrolled_at` = now; an `auth_tokens` insert | — |
| **Sign out** (`DELETE sync:current-token`) | — | The token's `revoked_at`; with no other valid token for the account, the enrolment becomes `removed` and the push registration is deleted; an `audit_events` row | — |
| **Remove a device** (`DELETE sync:remove`) | Enrolled with the account, and not the caller | The enrolment becomes `removed`; the device's tokens for the account revoked; its push registration deleted; an `audit_events` row | — |
| **Request deletion** (`PUT sync:deletion-request`) | — | With no row for the account: an `account_deletions` insert, `pending`, `due_at` seven days on; an `audit_events` row (`deletion_requested`). With a `pending` row: nothing | The receipt mailed, the first time |
| **Cancel deletion** (`DELETE sync:deletion-request`) | A `pending` row | The `account_deletions` row deleted; an `audit_events` row (`deletion_cancelled`) | A cancellation notice mailed |
| **Queue a mailed deletion request** (runbook) | An account with the sender's address | As in the app, with no device; with no account for the address, nothing | As in the app |
| **Register for pings** (`PUT sync:push-registration`) | The caller's own device | `push_registrations` upsert; a changed token resets `environment` to `production` | — |
| **Push** (`POST sync:log`) | The anchor; sizes; without an anchor, the account holds no record | The account row locked; in order, an `entry_id` already stored is skipped and a new one inserted at `last_seq` + 1; `accounts.last_seq` advanced | Pings to the account's other iPhones. The reply links `sync:snapshot-due` when the log after the latest snapshot holds more than 1,000 entries or 1 MiB |
| **Pull** (`GET sync:log`) | The anchor; no cleared change set after `after` | Nothing | — |
| **Download a snapshot** (`GET sync:latest-snapshot`, then each `GET sync:snapshot-part`) | The snapshot `stored` | Nothing | — |
| **Send a snapshot part** (`PUT sync:snapshot-part`) | `part_no` from 1 to 8; the part's size; its snapshot not stored | The device's parts of any other unstored snapshot deleted; a `snapshot_parts` upsert | — |
| **Store a snapshot** (`POST sync:snapshots`) | The anchor; without an anchor, the account holds no record; `snapshot_id` not stored; `through_seq` newer than the latest and not beyond `last_seq`; parts 1 to `part_count` present, summing to `size_bytes` | A `snapshots` insert, `stored`; any part beyond `part_count` deleted | Change sets and parts it makes unneeded are cleared by the next cleanup ([§10](#scheduled-jobs)) |
| **Take the lease** (`PUT sync:lease`) | The lease row locked; the grant cases, `If-Match` against `session_id` | `leases` upsert: `session_id`, `device_id`, `expires_at`, `updated_at` | — |
| **Release the lease** (`DELETE sync:lease`) | `If-Match` against a live lease's `session_id` | `leases` delete | — |
| **Register a purchase** (`POST sync:purchases`) | The store's own answer for the purchase, then the claim rule ([§7](#purchases-and-entitlement)) | A `purchases` insert, or an existing row of this account made `active` again | Play: acknowledged to Play, setting `acknowledged_at`. Apple: the tie set to this account when it named none or an account that no longer exists |
| **A store notification** | Its signature or token | Read the purchase from the store's API; then as a registration if the purchase is new and its tie names a live account, or its row's `status` and `revoked_at` set from the store's answer | As a registration |
| **Any authenticated request** | The token | `devices.last_active_at`, at most once every five minutes, apart from the request's transaction | — |

The deletion job's writes, each phase repeatable ([Account deletion](#account-deletion)):

| Phase | Checks | Rows written | After |
|---|---|---|---|
| **1. Lock out** | The `account_deletions` row is `pending` and due, taken `FOR UPDATE SKIP LOCKED` | One transaction: the row `started`, `started_at`, `email` copied in; `accounts.email` null; the address's `sign_in_codes` deleted; every `auth_tokens` row revoked; `enrolments` `removed`; `push_registrations` and `leases` deleted; an `audit_events` row (`deletion_started`) | — |
| **2. Erase** | The row is `started` | `oplog` deleted in batches of about 5,000 rows, a transaction each; then `snapshot_parts`, `snapshots` and `purchases` | — |
| **3. Finish** | Phase 2 found nothing left | One transaction, after the mail: `auth_tokens`, `enrolments`, any new `purchases` row, the `accounts` row, `devices` rows no enrolment names, the `account_deletions` row | The confirmation mailed first, to the row's `email`, in its `language` |

## 7. Flows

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

- **Ordering is the server's.** Entries in one push get consecutive numbers in the order sent. Two devices pushing at once are serialized by the lock on the account row.
- **Pings** go to every other enrolled device with a push registration. The ping carries nothing; the device pulls as on any round. Android is not pinged: it syncs before each habit reminder decides whether to ring, and on its hourly pass.

### Joining with a snapshot

A device with no record reads the account, follows its `sync:latest-snapshot` link, applies the snapshot, then pulls the log after its `through_seq`. With no snapshot it pulls the log from the start. The server answers `log_trimmed` to a pull whose position predates the oldest entry still holding its change set; the device then starts over from the snapshot.

**Who builds snapshots.** A device does: the push reply carries a `sync:snapshot-due` link when the log has grown by more than 1,000 entries or 1 MiB since the latest snapshot, and the device that sees it uploads its record as of its `applied_seq` after its next pull. The server never reads the record, so it cannot build one itself; the cost is that snapshots are made only while some device is active.

### The lease across devices

A check-in on device A, a refused check-in on device B while A's session is open, and B checking A's session out for it.

```mermaid
sequenceDiagram
    participant A as Device A
    participant S as Server
    participant B as Device B
    A->>S: PUT sync:lease {session S1}
    S-->>A: 200, ETag "S1"
    B->>S: PUT sync:lease {session S2}
    S-->>B: 409 lease_held {held: S1 on A}
    Note over B: check-in refused, naming A
    B->>S: POST sync:log {S1's close}
    S-->>B: 200 {seq}
    Note over B: commits the close here
    B->>S: DELETE sync:lease, If-Match "S1"
    S-->>B: 204
    B->>S: PUT sync:lease {session S2}
    S-->>B: 200, ETag "S2"
```

The device that checked in may also check out offline; its next round pushes the close and releases. The cases, takeover included, are in [`api.md`](api.md#leases), and what each device does in [`app-data.md`](app-data.md#the-lease).

### Device removal

From the device list, the user removes another of the account's devices: its enrolment becomes `removed`, its tokens are revoked and its push registration is deleted. The removed device's next request gets `signed_out`; it forgets the account, keeps its local record, and its Sync screen says sync stopped on it and offers to sign in again ([`app-data.md`](app-data.md#leaving)). A lease it holds lasts until its expiry, and another device can still check that session out and release it.

### Purchases and entitlement

**One product, one entitlement, any store.** `sync_lifetime` is a non-consumable on Play and on the App Store, sold in both apps. Bought on either, it entitles the account, so it unlocks sync on the account's Android and iOS devices alike, as both stores allow for a service used across platforms. Family Sharing stays off for the product, so Apple never hands over a family member's copy.

**Decided: neither app steers to the other store.** Both stores allow a purchase made on one platform to unlock a service used across platforms, on two conditions: each app sells the product through its own store, and neither leads users to pay elsewhere (Apple's multiplatform-services rule, 3.1.3(b), and Play's Payments policy). So, in the apps and in their store listings:

| Never | Instead |
|---|---|
| Mention the other store, link to it, or compare its price ("cheaper on Android", "buy it on your iPhone") | The purchase step offers this app's own store, and nothing else |
| Say where an entitled account's purchase was made | "Sync is on", whichever store it came from |
| Hide the purchase behind sign-in on the other platform | The purchase step, and on iOS Restore purchase, wherever the account is not entitled |
| Name the other platform (Android, Google Play, iPhone, App Store) in an app or its listing; Apple's 2.3.10 bars it on iOS, and both apps share the copy | "Your other devices" |

App Review gets two demo accounts in the review notes: one entitled, so reviewers see sync work, and one not, so they see StoreKit's sheet; the server stays up through review. Sign-in stays email-only, so Apple's login-services rule (4.8), which applies once a third-party login is offered, does not. Read both stores' current policy wording before each release that changes the purchase step: the rules on links to outside purchases have been changing by region.

```mermaid
sequenceDiagram
    participant D as Device
    participant St as Store
    participant S as Server
    D->>St: buy, tied to account_id
    St-->>D: proof (Play purchase token, Apple signed transaction)
    D->>S: POST sync:purchases {store, product_id, proof}
    S->>St: read the purchase
    St-->>S: state, product, tie, environment
    Note over S: the claim rule, then insert the row
    S-->>D: 200, the account, entitlement lifetime
    S->>St: Play: acknowledge. Apple: set the tie if it differs
    D->>St: Play: acknowledge. Apple: finish the transaction
```

**The server reads every purchase from its store**, by the id in the proof: Play's `purchases.productsv2.getproductpurchasev2` for the token, and for Apple the transaction id inside the signed transaction, read with Get Transaction Info. What the store answers is the only truth used; the proof the device sent is never trusted on its own.

**The claim rule.** The store's answer must say purchased (Play: `PURCHASED`; Apple: no `revocationDate`), for `sync_lifetime`, for this app (package name, bundle id), and not family-shared. Then:

| Our row for the purchase | The store's tie | Result |
|---|---|---|
| This account's | Any | The account, entitled. A `revoked` row the store now calls purchased becomes `active` |
| Another account's | Any | `purchase_claimed` |
| None | Another account that exists, and whose deletion has not started | `purchase_claimed` |
| None | This account, none (a promo code redeemed in the store), or an account that no longer exists or whose deletion has started | Registered to this account (decided: so a deleted account's purchase is never lost, and safe because only the store account that bought it holds the proof). On Apple, the tie is then set to this account (Set App Account Token), so the store's records agree; Play's cannot change, and the row is what counts |

A store answer that is not purchased (pending, cancelled, refunded, revoked), another product or app, or a family-shared copy is `purchase_invalid`. A store that does not answer makes the request fail as a server failure (`503`), never `purchase_invalid`, so the device keeps the purchase and tries again.

**Acknowledgement.** Play refunds a purchase not acknowledged within three days. The server acknowledges after registering; the cleanup job retries any row whose `acknowledged_at` is still null; the Android app acknowledges too once the server holds it, as today. Apple needs no acknowledgement; the iOS app finishes the transaction once the server holds it.

**Purchases nobody is waiting on.** A Play purchase paid by a slow method completes later, and so does an Apple purchase awaiting a parent's approval. The store notifies the server, which registers it from the tie when that names an account that exists and whose deletion has not started; the app finds `entitlement` `lifetime` at its next read of the account. The app still sends any purchase it holds that the account lacks, as Restore purchase does (`PurchaseSettler` today), for a notification that never came.

**Refunds and revocations.** A store notification (Play's voided-purchase notification, Apple's `REFUND` or `REVOKE`) makes the server read the purchase again and mark the row `revoked`; Apple's `REFUND_REVERSED` makes it `active` again. With no `active` row left, the account's `entitlement` is `none`: rounds get `not_entitled`, and the devices pause sync and keep their outboxes ([`app-data.md`](app-data.md#a-round)). A notification is only a prompt: the server acts on what the store's API then says, so a forged or replayed notification can change nothing. Missed notifications are caught by the reconciliation jobs ([§10](#scheduled-jobs)).

**Decided: sandbox purchases are accepted.** They are marked `sandbox`, because App Review buys with the sandbox against the production server. The cost: a TestFlight tester's purchase is free and entitles a real account, so TestFlight stays invite-only, and Play's license testers are only the team.

### Account deletion

**Decided: requested in the app, or by mail for someone without it, carried out automatically after seven days.** Apple asks that deletion start inside the app, never by mail or a support flow (guideline 5.1.1(v)); Google Play asks for a way inside the app and one outside it. Both stores accept a stated timeline. The seven days guard against a stray tap or a stolen, unlocked phone costing the server's copy, which may be the only one left; the devices keep their own records whatever happens.

```mermaid
stateDiagram-v2
    [*] --> Pending: requested, in the app or by mail
    Pending --> [*]: cancelled, from any device
    Pending --> Started: due, seven days on
    Started --> Started: a phase interrupted, picked up next run
    Started --> [*]: erased, confirmation mailed
```

| Step | What happens |
|---|---|
| **Request, in the app** | "Delete account" on the Sync screen, whenever the device holds a token, mid-setup too, since the account exists from sign-in. After saying what goes and what each device keeps, the app asks for device unlock, then sends `PUT sync:deletion-request` ([`api.md`](api.md#account)) |
| **Request, by mail** | Play asks for a way that works without the app. A static page on the marketing site, `https://<domain>/static/delete-account` (a placeholder until the page exists), which Play's Data safety form links to. It says how to delete in the app on any device, and, for someone without the app, to mail support from the account's address. The operator queues the deletion with a runbook command that writes what `PUT sync:deletion-request` writes, with no device. A forged sender cannot delete an account: the receipt goes to the account's own address, and the seven days let its owner cancel from any device |
| **Pending** | Seven days. The account works as before: sync, sign-in on a new device, purchases. Every device shows the date and Cancel, from the deletion embedded in the account. The receipt mail gives the date and says to open the app on any device to cancel; it carries no cancel link, so no page with signed tokens needs securing |
| **Phase 1: lock out** | One transaction, once `due_at` has passed: the row `started`, with `started_at` and the address copied in; `accounts.email` cleared and the address's sign-in codes deleted, together, so no later sign-in's code is touched; every token revoked; enrolments `removed`; push registrations and the lease deleted; an `audit_events` row (`deletion_started`). From here every device gets `signed_out`, and the address can sign up again as a new account |
| **Phase 2: erase** | The log in batches of about 5,000 rows, one transaction each; then snapshots with their parts, and purchases. No lock is held long, however big the account; a rerun goes on where it stopped |
| **Phase 3: finish** | Mail the confirmation, in the row's `language`; then, in one transaction, delete the tokens, enrolments, any purchases row registered since phase 2, the `accounts` row, device rows no other enrolment names, and the `account_deletions` row. A crash between the mail and the commit mails it twice, which is harmless |
| **Afterwards** | A device that last saw the deletion pending says the sync account was deleted; it keeps its record, and can set up again under any address ([`app-data.md`](app-data.md#leaving)). Backups hold the deleted rows until the point-in-time recovery window, 14 days, ages them out; a restore inside it deletes the account again from the audit trail ([§10](#backups-and-restores)) |
| **Disclosed** | The privacy policy states the seven days and how long deleted data stays in backups, for both stores, and that an IP address is kept as a hash for a day, for security. Play's Data safety form declares account deletion, with the static page's link |

The job takes due rows one account at a time with `FOR UPDATE SKIP LOCKED`, so two runs never take the same account, and a phase that finds its work done moves on. The store purchase outlives the account: its tie names an account that no longer exists, so the claim rule registers it to whichever account sends it next ([Purchases and entitlement](#purchases-and-entitlement)).

| Scenario | What happens |
|---|---|
| A device is offline for the whole grace period | Its next request after phase 1 gets `signed_out`; past the date it last read, it says the account was deleted, and keeps its record |
| The user signs in on a new device while pending | An ordinary sign-in; the new device shows the date and Cancel |
| Cancel from another device than the one that asked | Allowed: any device of the account, or a new one signed in |
| A second request while pending | Answers the pending deletion; `due_at` does not move |
| A purchase while pending | Registered as usual, and deleted with the account; the store purchase can be claimed again afterwards |
| Sign-in with the address while the deletion is `started` | A new, empty account: phase 1 freed the address |
| A mailed request from an address with no account | The operator says so in reply; nothing written. The sender proved nothing, so the reply says only that no deletion was queued |
| A mailed request from someone who also has the app | Queued the same way; every device shows the date and Cancel |
| A crash or a mail outage mid-deletion | The next run picks up the phase it stopped in; health flags a deletion not finished within a day |
| The server restored after a request, a cancel or a start | Replayed from the audit trail, in order ([§10](#backups-and-restores)) |
| Requested mid-setup, then the setup cancelled | Cancelling revokes the token, so this device forgets the account; the deletion stays pending and runs on day seven. Signing in again shows it with Cancel |
| The deletion switch set to `paused` | Requests and cancellations still work; due deletions wait, and run once it is `running` again |

## 8. Lifecycles and retention

How each thing the platform holds is born, changes and ends, and how long it is kept after.

### Lifecycles

| Thing | Born | Changes | Ends |
|---|---|---|---|
| Account | First successful sign-in with an email | `last_seq` with every push; `email` cleared when its deletion starts | The deletion job's last phase ([§7](#account-deletion)) |
| Account deletion | A request, in the app or queued from mail | `pending` to `started` when the job takes it | Cancelled while `pending`, or deleted as the deletion's last step |
| Device | First sign-in from an install | `model` at each sign-in; `last_active_at` | Never deleted while an account's log names it; a reinstall is a new device |
| Enrolment | Sign-in | Re-enrolled by a later sign-in | `removed` by device removal, by signing the install into another account, or by sign-out of an unfinished setup |
| Sign-in code | `POST sync:sign-in-codes` | `attempt_count` | Consumed, five wrong guesses, a newer code, or ten minutes |
| Token | `POST sync:tokens` | — | Revoked: by sign-out, device removal, signing the install into another account, or account deletion |
| Push registration | `PUT sync:push-registration` | Replaced by a newer one; `environment` once production refuses | Refused by Apple, or the device removed or signed out |
| Log entry | A push | Its change set cleared once two snapshots cover it ([below](#retention)) | Account deletion |
| Snapshot | Stored once its parts are all sent | `cleared`, its parts deleted, once two newer ones exist | Account deletion |
| Snapshot part | `PUT sync:snapshot-part` | Replaced by the same part sent again, until its snapshot is stored | With its snapshot's clearing; a day after it was sent, when no snapshot names it; account deletion |
| Lease | A granted request | Replaced by a granted request | Release, or expiry and then the cleanup job |
| Purchase | Registration, from the app or a store notification | `revoked` by a refund or revocation; `active` again by a reversed refund; `acknowledged_at` once Play has it | Account deletion, which frees it for another account |
| Audit event | A removal, sign-out, or a deletion's request, cancellation or start, in its transaction | — | Deleted after 90 days by the cleanup job |

### Retention

| Data | Kept |
|---|---|
| Sign-in codes | Deleted a day after they end |
| Rate counters | Deleted a day after their window |
| Logs | 30 days in CloudWatch Logs ([Logging](#logging)) |
| Revoked tokens | Deleted 30 days after revocation |
| Log entries | Change sets until the older of the two kept snapshots covers them; then cleared by the cleanup job. Until a first snapshot exists, all are kept. Each row's `seq` and `entry_id` stay until account deletion, for the restore check |
| Snapshots | Parts of the latest two; every row's `through_seq` and `snapshot_id` until account deletion. Parts no snapshot row names are deleted a day after they were sent |
| Nudge entries | The apps prune nudges past the 60-day wording history; snapshots therefore stop carrying them, and the log clears their change sets with everything a snapshot covers |
| Expired leases | Deleted by the cleanup job |
| A deleted account's email | Kept in `account_deletions` from the deletion's start until the confirmation is mailed, then deleted with the row: usually within the hour |
| Audit events | 90 days, well past the 14-day point-in-time recovery window a replay needs, then deleted by the cleanup job |
| Removed enrolments, devices | Kept, so the log can name them; deleted with the account |
| Everything of an account | Until account deletion |

## 9. Security and privacy

| Concern | Rule |
|---|---|
| What the platform holds | An email, the account's id, its devices (platform, model, activity times), its purchases (store ids, product, times, environment; no price, no payment details, no store account), the log and snapshots (opaque change sets it does not read), push registrations and the lease; the audit trail (times, account ids and device ids, no email and no change set); and, for a day at most, a keyed hash of each IP address that asked for a code, in `rate_counters`. No name, no phone number, no hardware id, no location |
| Transport | HTTPS only. The apps refuse a root that is not `https` |
| Secrets at rest | Codes as HMACs, tokens as SHA-256 hashes; neither can be recovered from the database. Every key (the code HMAC key, the APNs key, the stores' keys) lives in SSM Parameter Store, encrypted with KMS, never in the database |
| Rate limits | Codes: 5 per email an hour and 10 a day, 20 per IP an hour; 5 wrong guesses per code ([§4](#sign_in_codes) gives the sum). Authenticated requests: 120 per token a minute, to stop a broken client looping ([`api.md`](api.md#4-limits)). Counted in [`rate_counters`](#rate_counters). A refusal is `rate_limited`, with `Retry-After` |
| No account enumeration | Asking for a code answers the same whether or not the email has an account |
| No existence leaks | An id in a path that is not the caller's answers `not_found`, never `403` ([`api.md`](api.md#9-reference-layout)) |
| Tenant isolation | Every query on an account-owned table filters by the authenticated `account_id`; no request takes an account id from its body |
| Store notifications | Play's arrive by Pub/Sub push, checked by the Google-signed OIDC token on each request; Apple's are signed payloads, checked against Apple's certificate chain. Either way the server then reads the purchase from the store's API itself |
| Logs | Request ids, account ids, status codes and timings; never an email, an IP address, a code, a token, a change set or a store proof ([Logging](#logging)) |

## 10. Operations

### Scheduled jobs

Each is idempotent: running it twice, or after a missed run, leaves the same rows.

| Job | When | Does |
|---|---|---|
| Account deletions | Hourly | Carries out each deletion whose `due_at` has passed, or that has `started` and not finished ([§7](#account-deletion)) |
| Play acknowledgements | Hourly | Acknowledges each `active` Play row whose `acknowledged_at` is null, well inside Play's three days |
| Play voided purchases | Daily | Lists Play's voided purchases since the last run (Play keeps 30 days) and marks each matching row `revoked` |
| Apple notification history | Daily | Reads App Store Server Notifications sent since the last run, and handles any the endpoint missed. Apple keeps one history per environment: production reads both, since it holds sandbox purchases too; staging reads the sandbox one only. A notification for a purchase the server holds no row for changes nothing |
| Rate counters | Hourly | Deletes windows that started more than a day ago |
| Codes | Daily | Deletes sign-in codes that ended more than a day ago |
| Tokens | Daily | Deletes tokens revoked more than 30 days ago |
| Change sets | Hourly | Clears `oplog.change_set` for entries the older of an account's two latest snapshots covers. For every snapshot older than the latest two, marks the row `cleared` and deletes its parts, in one transaction |
| Unfinished snapshot parts | Daily | Deletes parts sent more than a day ago that no snapshot row names |
| Leases | Hourly | Deletes leases past `expires_at` |
| Audit events | Daily | Deletes events older than 90 days |

### Backups and restores

The platform database has point-in-time recovery for 14 days. A restore loses everything written after its restore point, and new entries then take the lost `seq` numbers. The runbook goes in this order, so the old instance takes no write once the restore begins, and no device syncs before the replay:

1. **Pause** the API and the jobs: both functions' reserved concurrency set to 0. The apps meet `5xx` and retry later.
2. **Restore** to a new instance, as of the restore point.
3. **Replay** the old instance's audit events after the restore point into the new one (below).
4. **Point** the database host parameter at the new instance.
5. **Resume** both functions. The old instance is kept, read-only, until the restore is reviewed.

| What the restore lost | How it is repaired |
|---|---|
| Log entries and snapshots | Devices holding their rows meet `log_diverged` on their next push or pull, because the server no longer holds their anchor ([`api.md`](api.md#restore-check)), and rejoin, sending those rows again ([`app-data.md`](app-data.md#rejoining-after-a-server-restore)). Nothing in the restore needs to set a value for that to work |
| Enrolments and tokens made after the restore point | The device gets `signed_out` and signs in again, which is a setup |
| Push registrations | Each iPhone registers again at its next launch |
| Purchases registered after the restore point | Restore purchase sends the store's proof again ([`api.md`](api.md#purchases)) |
| Refunds and revocations after the restore point | The reconciliation jobs re-run from the restore point, after step 5: Play's voided list and Apple's notification history |
| Leases | The next round of a device with an open session asks again |
| Device removals, sign-outs, deletion requests and cancellations | **Step 3 replays them from the old instance's audit events**, in order, so a removed device stays removed, and a deletion stays requested or cancelled as it last was |
| Deletions started after the restore point | Step 3 runs phase 1 for that account, without a new grace period; phases 2 and 3 follow on the job's first run after step 5 |

**The audit trail.** Each device removal, sign-out, and each deletion's request, cancellation and start writes an `audit_events` row in the same transaction as the change. The table is in the platform database, so a restore rolls it back with everything else; what keeps the events is the old instance, which the pause keeps from changing. Step 3 reads its events after the restore point, by `created_at`, and replays them; replaying one twice changes nothing, and an id the restored database already holds is skipped. An event holds the id, kind, time, account id and device id; no email and no change set.

**The gap accepted:** when the replaced instance cannot be read, its events after the restore point are lost with it. Then a device removed or signed out in that window syncs again until it is removed again, and a deletion requested, cancelled or started in it is undone. RDS restores to within about five minutes of a failure, so the window is short when it is not a chosen earlier point, and a chosen earlier point leaves the replaced instance readable.

**Idempotent by design.** A push (entry ids), a snapshot upload (snapshot ids) and a plain lease request from the device that holds it are safe to repeat; a sign-out repeated after a lost answer gets `signed_out`, which the client reads as done.

### Health and schema skew

- **Health:** request rates, error rates by code, push and pull sizes, APNs outcomes, the age of the oldest unconsumed code, deletions past their `due_at` by more than a day, `started` deletions not finished within a day, each job's failures, the database's connections and storage, and the NAT instance's health. Each has a CloudWatch alarm that mails the operator ([Hosting](#hosting)). No change set is ever sampled.
- **Deletion switch:** an SSM parameter, `running` or `paused`, that pauses the deletion job during an incident; requests and cancellations still work, and the queue catches up once it is `running` again ([Runbooks](#runbooks)).
- **Schema skew:** the server does not care which record schema an entry carries. A minimum build per app, an SSM parameter checked against the build each app names in `User-Agent`, lets it refuse a build too old to read the current log (`update_needed`).

### Logging

**One JSON line per request**, written to CloudWatch Logs by the API function, and one per job run. The health metrics in [Health and schema skew](#health-and-schema-skew) come from these lines, in CloudWatch's embedded metric format, so no second pipeline exists.

| Field | Holds |
|---|---|
| `time`, `request_id` | When, and the gateway's request id, carried by every line the request writes |
| `route` | The reference path's pattern (`/accounts/{a}/log`), never the path with its ids filled |
| `account_id`, `device_id` | Who, once the token is checked; absent before |
| `status`, `code` | The HTTP status, and the problem's `code` when refused |
| `duration_ms`, `request_bytes`, `reply_bytes` | Cost |
| `build` | The `User-Agent` build |
| `job`, `processed` | For a job run: its name and how many rows it handled; a deletion's phase and account id |

- **Never logged:** an email, an IP address, a sign-in code, a token, a change set or a snapshot part, a push token, a store proof. A field that could hold one is left out, not masked. The gateway's access log is configured without the source address.
- **Errors** add the error's message and a stack trace, never the request body.
- **Kept 30 days**, then deleted by the log group's retention. The audit trail, not the logs, is what outlives them ([`audit_events`](#audit_events)).

### Runbooks

Each is a page in `docs/runbooks/`, where this repository keeps its detail pages, and each action it takes runs through the job function's admin mode (`aws lambda invoke`), so it uses the same code and database user as the jobs, and logs as they do.

| Runbook | Steps |
|---|---|
| **Restore the database** | The five steps in [Backups and restores](#backups-and-restores) |
| **Queue a mailed deletion request** | Check the mail came to the support mailbox from the address it names. Run `deletion-request --email <address> --language <en or ar>`: it writes what `PUT sync:deletion-request` writes, with no device, and mails the receipt to the account's address. Reply to the sender in either case, saying only whether a deletion was queued ([Account deletion](#account-deletion)) |
| **Pause deletions** | Set the deletion switch parameter to `paused`; the job skips every phase on its next run. The past-due alarm fires while paused, as expected. Set it back to `running`; the job catches up within the hour |
| **Raise a minimum build** | Once a release that every device must have is live in its store, set that app's minimum build parameter; older builds meet `update_needed` within a minute |
| **Rotate the code key** | Write the new key as the parameter's current value and keep the old one as its previous value for 15 minutes: codes are checked against both, so a code mailed just before still works. Rate counters keyed under the old key simply start again |
| **Rotate the APNs key** | Create a key in Apple's developer account, write it with its key id, wait a minute for the functions to pick it up, then revoke the old key |
| **Rotate a store key** | Create a new Play service account key or App Store Server API key, write it, wait a minute, then delete the old one in Google Cloud or App Store Connect |
| **Revoke every token** | After a breach of the database: set every `auth_tokens` row's `revoked_at`. Every device meets `signed_out` and signs in again; nothing in a record is lost |
| **Rotate the master password** | Change the OpenTofu variable and apply; no function uses it |

## 11. Building the server

The order the server is built in, and the tools, so that everyone building it builds the same thing. Nothing here changes the contract: [`api.md`](api.md) and sections 4 to 10 above are what the code must do.

### Code layout

One Go module in `server/`, one binary, its mode set by the function's configuration.

| Path | Holds |
|---|---|
| `cmd/sync/` | `main`: reads the mode (`api`, `jobs`, `migrate`, `admin`), loads configuration, and starts it |
| `internal/api/` | The HTTP handlers, one file per resource in [`api.md`](api.md#5-resources); HAL rendering; problem documents; the order of checks as one middleware chain, so no handler can reorder it |
| `internal/db/` | Every SQL statement and transaction, against the schema in [§5](#schema-as-sql); nothing else imports the driver |
| `internal/jobs/` | One file per job in [Scheduled jobs](#scheduled-jobs), the deletion job's phases among them, and the admin commands of [Runbooks](#runbooks) |
| `internal/purchases/` | The Play and App Store clients, the notification handlers, the claim rule |
| `internal/apns/` | Pings over HTTP/2 with the auth key |
| `internal/mail/` | SES sending, and the templates per mail and language ([Mail](#mail)) |
| `internal/config/` | SSM parameters, refreshed every minute, kept on a failed refresh |
| `migrations/` | Numbered SQL files, embedded in the binary |

### Libraries

| Need | Choice |
|---|---|
| HTTP routing | The standard library's `net/http` and its method-and-pattern `ServeMux`; no framework |
| Lambda | `aws-lambda-go`, with an adapter from the gateway's events to `net/http`, so the same handlers serve locally |
| PostgreSQL | `pgx` v5, one connection per function instance |
| Migrations | `goose`, reading the embedded SQL files |
| AWS | The AWS SDK for Go v2: SSM, SES, and its RDS IAM token signer |
| Play | Google's `androidpublisher/v3` client, and `idtoken` to check Pub/Sub's OIDC token |
| App Store | Apple publishes no Go library: signed transactions and notifications are checked against Apple's root certificate by the standard library's `crypto/x509`, and the App Store Server API is called over `net/http` with a signed JWT |

### Local development

`docker compose up` starts PostgreSQL 17 with the migrations applied; the binary in `api` mode serves on `localhost` over plain HTTP, mail goes to the console, and APNs and the stores are interfaces with fakes. The apps never point at it, since they refuse a root that is not `https`: debug builds use staging.

### Tests

| Layer | How |
|---|---|
| **Invariants** | Each row of [Invariants](#invariants) is at least one test against a real PostgreSQL, the compose one locally and a service container in CI |
| **Writes** | Each row of [§6](#6-writes): its checks refuse, its rows are written, nothing is written on a refusal |
| **The contract** | Every example and every cases table in [`api.md`](api.md) is a table-driven test through the HTTP handlers, the order of checks included |
| **Concurrency** | Parallel pushes keep `seq` gapless; two devices race for the lease; two job runs never take the same deletion |
| **Deletion** | Each phase stopped at every step, then run again, ends with the account gone and the queue row deleted |
| **Migrations** | From an empty database to the latest, in CI, on every change to `migrations/` |

CI runs `go vet`, `staticcheck` and the tests on every pull request that touches `server/`, beside `tofu plan` ([Environments and deploys](#environments-and-deploys)).
