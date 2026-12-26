# Sync API (target)

**Status: proposed, not built.** The HTTP contract between the apps and the sync platform, designed from scratch for the [record](app-data.md) and the [platform](platform.md) these pages describe. **Greenfield.** Today's draft ([`../sync-api.md`](../sync-api.md)) is deployed only as a scaffold with no logic, and no released build calls it, so this contract replaces it outright; nothing is migrated. **The backend is built from this page alone**: the draft and the scaffold are not a starting point, and nothing in them binds it.

**What the contract is.** A client knows one URI, the root, and finds everything else by following links. So the contract is the representations, the link relations and what each relation's target does; **no path is part of it**. The paths the reference server uses are listed apart, for the people building it ([§9](#9-reference-layout)), and the server may change them.

## Contents

- [1. Principles](#1-principles)
- [2. Conventions](#2-conventions)
  - [Links and relations](#links-and-relations)
  - [Wire format](#wire-format)
- [3. Errors](#3-errors)
  - [Codes](#codes)
  - [Order of checks](#order-of-checks)
- [4. Limits](#4-limits)
  - [Sizes and rates](#sizes-and-rates)
  - [Fields](#fields)
- [5. Resources](#5-resources)
  - [Relations](#relations)
  - [Root](#root)
  - [Sign-in codes](#sign-in-codes)
  - [Tokens](#tokens)
  - [Account](#account)
  - [Devices](#devices)
  - [Log](#log)
  - [Restore check](#restore-check)
  - [Snapshots](#snapshots)
  - [Leases](#leases)
  - [Deletion request](#deletion-request)
  - [Purchases](#purchases)
- [6. Change sets](#6-change-sets)
  - [Check-out](#check-out)
  - [Habit edit](#habit-edit)
  - [Nudge ring, then a snooze](#nudge-ring-then-a-snooze)
  - [Snapshot](#snapshot)
  - [Schema versions](#schema-versions)
- [7. Pings](#7-pings)
- [8. Client side](#8-client-side)
- [9. Reference layout](#9-reference-layout)

## 1. Principles

| # | Principle | Source |
|---|---|---|
| 1 | **One entry point.** A client is built knowing only the root's URI (`SYNC_BASE_URL`). Every other URI reaches it in a response | Fielding: an API "should be entered with no prior knowledge beyond the initial URI" |
| 2 | **No fixed paths, no fixed prefix.** The contract names relations, never paths; the root is whatever URI the deployment chooses | Fielding: "must not define fixed resource names or hierarchies"; [RFC 8820](https://www.rfc-editor.org/rfc/rfc8820) §2.3 and §3 |
| 3 | **The server builds URIs; the client only fills templates.** Where a request needs values in its URI (a position, a page size), the server's link is a URI template and the client fills its variables | [RFC 6570](https://www.rfc-editor.org/rfc/rfc6570); Fielding: "allow servers to instruct clients on how to construct appropriate URIs" |
| 4 | **A link means the operation is allowed now.** State shows as the links a representation carries: an unentitled account has no log link, the current device has no removal link, a snapshot is asked for by a link in the push's reply | Fielding: transitions are "client selection of server-provided choices" |
| 5 | **HTTP's own mechanisms before new ones.** Conditional requests for the lease, `Retry-After` for rate limits, `User-Agent` for the build, problem details for refusals, caching directives for what never changes. The contract adds no header | [RFC 9110](https://www.rfc-editor.org/rfc/rfc9110), [RFC 9111](https://www.rfc-editor.org/rfc/rfc9111), [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) |
| 6 | **The server never reads the record.** Change sets travel as opaque strings it stores and returns unchanged ([`platform.md`](platform.md#1-principles)) | — |

## 2. Conventions

### Links and relations

| Concern | Rule |
|---|---|
| Format | HAL, `application/hal+json`: a representation's links are in `_links`, keyed by relation; resources it carries are in `_embedded`. HAL was never made an RFC; it is chosen because it is small, widely supported, and adds only links and embedding to plain JSON |
| Relations | Registered relations where one fits ([IANA](https://www.iana.org/assignments/link-relations/)): `self`, `next`, `profile`. The rest are extension relations ([RFC 8288](https://www.rfc-editor.org/rfc/rfc8288) §2.1.2), URIs under `https://nexusai.world/sleeves-up/sync/rels/`, the same in every deployment and frozen once shipped. Every representation declares that namespace as HAL's `sync` CURIE, and this page writes them `sync:account`. A client matches the expanded relation URI, never the prefix |
| Templates | A link with `"templated": true` is a URI template (RFC 6570). The client fills the variables this page lists for the relation, and leaves the others undefined, which drops them |
| Methods | Each relation lists the methods its target accepts ([Relations](#relations)). A method this page does not list for a relation is not sent |
| Stored links | A client may keep any URI or template it was given and use it again, but never builds one. It reads the root, then the account, at each launch and after signing in. The server never moves a resource without answering its old URI with `308 Permanent Redirect`, so a kept link stays usable |
| Version | The root's `profile` link names the contract's version (`https://nexusai.world/sleeves-up/sync/profiles/1`). A change that would break a shipped client takes a new profile at a new root, which new builds name; the old root keeps answering while builds that use it are supported |

### Wire format

| Concern | Rule |
|---|---|
| Transport | `https` only. The apps refuse a root that is not |
| Bodies | JSON, UTF-8. Request and response bodies may be gzip-compressed (`Content-Encoding: gzip`); a client sends `Accept-Encoding: gzip`. The one exception is a snapshot part: bytes, `application/octet-stream`, already compressed and never gzip-encoded again ([Snapshots](#snapshots)) |
| Names | `snake_case`, exactly as the tables spell them, so a key is never renamed between the database and the wire. **Table and column names are frozen once shipped**, like enum values: a change set names them, so a rename would change the contract, and one is made only with a record schema version and the migrations' mapping ([Schema versions](#schema-versions)) |
| Ids | Lowercase UUIDv7 strings ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)). A nudge has none: `habit_id`, `day` and `step` name it |
| Instants | On the platform's own resources, [RFC 3339](https://www.rfc-editor.org/rfc/rfc3339) strings in UTC with milliseconds (`2025-12-21T09:40:00.123Z`). Inside a change set, the record's own format, epoch milliseconds ([`app-data.md`](app-data.md#types-and-formats)), since a change set is the record, not the API |
| Authentication | `Authorization: Bearer <token>` ([RFC 6750](https://www.rfc-editor.org/rfc/rfc6750)) on every request but those to the root, sign-in codes and tokens' creation |
| Client | `User-Agent: SleevesUp-Android/2026122101` or `SleevesUp-iOS/2026122101`, the product token's version being the build ([RFC 9110](https://www.rfc-editor.org/rfc/rfc9110#field.user-agent) §10.1.5), for `update_needed` and for the logs |
| Language | `Accept-Language` on every request: the app's display language, `en` or `ar`, as the app resolved it. The server uses it only for the mail a request sends ([`platform.md`](platform.md#mail)); no reply is localized, since the apps show their own text for every code |
| Activity | Every authenticated request stamps its device's `last_active_at`, at most once every five minutes |
| Caching | Every authenticated response is `Cache-Control: private`, so no shared cache keeps it ([RFC 9111](https://www.rfc-editor.org/rfc/rfc9111#section-3.5) §3.5). The account carries an `ETag` and `no-cache`, so a client revalidates it cheaply. A snapshot and its parts never change once stored, and are `max-age=31536000, immutable` |
| Success | `200` with a body, `201` for a created resource, `202` for accepted work, `204` without a body |
| Refusal | `4xx` with a problem document, `application/problem+json` ([RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)): `type` is `https://nexusai.world/sleeves-up/sync/problems/<code>`, and the extension member `code` holds the stable code a client switches on ([Codes](#codes)) |
| Unreachable | `5xx` or any network failure. The client retries later and says which: no network, no answer in time, a server failure |

## 3. Errors

### Codes

A refusal's body:

```json
{
  "type": "https://nexusai.world/sleeves-up/sync/problems/log_diverged",
  "title": "The server no longer holds this device's anchor",
  "status": 409,
  "code": "log_diverged"
}
```

`title` is for logs, never shown. Some codes add members, as their row says.

| Code | Status | When | The client |
|---|---|---|---|
| `bad_request` | 400 | A malformed body or URI, or a request no client following this contract sends | Treats it as a client bug: logs it, records it as a sync problem, and does not retry it within the same flow |
| `bad_code` | 400 | The sign-in code is wrong, with guesses left | Asks for the code again |
| `code_expired` | 400 | The code is past ten minutes, consumed, replaced by a newer one, or at five wrong guesses | Asks for a new code |
| `signed_out` | 401 | The token is revoked or unknown, on any authenticated request. Carries `WWW-Authenticate: Bearer` | Forgets the account ([`app-data.md`](app-data.md#leaving)), keeps the local record, offers sign-in |
| `update_needed` | 403 | The `User-Agent` build is older than the server's minimum | Pauses sync and asks the user to update |
| `not_entitled` | 403 | The target needs the purchase, and the account holds none (a refund, say) | Pauses rounds and keeps the outbox; the Sync screen shows the purchase step, and the next entitled round resumes |
| `purchase_invalid` | 403 | The store does not call it a purchase of this product for this app: pending, cancelled, refunded, revoked, or family-shared | Shows the purchase as not confirmed |
| `purchase_claimed` | 409 | The purchase already entitles another account, or the store ties it to another account that exists and is not being deleted | Says the purchase belongs to another sync account, made with another email, and offers to sign in with that one. The server never names the account |
| `not_found` | 404 | The target does not exist for this account: a device no longer enrolled, a snapshot whose parts were cleared | Re-reads the account and follows its links afresh |
| `log_diverged` | 409 | The server no longer holds the device's anchor: it was restored from a backup ([Restore check](#restore-check)). Nothing was stored | Rejoins ([`app-data.md`](app-data.md#rejoining-after-a-server-restore)); its outbox is kept |
| `snapshot_stale` | 409 | A snapshot whose `through_seq` is not newer than the latest | Drops the upload; the next due snapshot asks again |
| `upload_incomplete` | 409 | A snapshot stored before all its parts arrived: parts 1 to `part_count` are not all there, or do not sum to `size_bytes` | Sends its parts again, then the snapshot |
| `account_has_record` | 409 | A snapshot or push sent without an anchor, as only a first setup or a rejoin sends one, to an account that already holds a record | Another device set the account up meanwhile: checks the account again and joins it as a device with a record |
| `lease_held` | 409 | Another device holds a live lease on another session. Adds `held`, the lease ([Leases](#leases)) | Refuses the check-in, naming the device in `held`, unless its own record shows that session closed: then takes the lease over |
| `log_trimmed` | 410 | The pull's position predates the retained log | Starts over from the snapshot, merging, never replacing its record |
| `lease_changed` | 412 | The lease's entity tag no longer matches `If-Match`. Adds `held`, the live lease, or nothing when none is live | On a takeover, decides again from `held`; on a release, treats the lease as released |
| `too_large` | 413 | The body is over its limit ([Limits](#4-limits)) | Splits and sends again |
| `rate_limited` | 429 | Too many requests: codes per email or IP, or requests per token. Carries `Retry-After` | Holds its next request for the time `Retry-After` gives, a minute when it gives none. A 429 without a problem document reads as this one |

### Order of checks

A request that could fail several ways gets the first refusal in this order, the same on every target, so a client always learns what it must act on first: that it is too old to talk to the server at all, then that it is signed out, before anything about its body.

1. `update_needed`: the `User-Agent` build is below the minimum.
2. `signed_out`: on an authenticated request, the token.
3. `rate_limited`.
4. `not_found`: the target does not exist for this account.
5. `not_entitled`: on a target that needs the purchase.
6. `too_large`: the body's size, before it is parsed, or a snapshot part numbered past the cap.
7. `bad_request`: the body's and the URI's shape.
8. `log_diverged`: the anchor, where the request carries one ([Restore check](#restore-check)).
9. The target's own rules, as its section gives them.

A refusal stores nothing: every write a request makes commits in one transaction, after every check has passed. The two exceptions are counts: a wrong sign-in code's guess, so the code dies at five, and the rate counters, which every request adds to at step 3 ([`platform.md`](platform.md#rate_counters)).

## 4. Limits

### Sizes and rates

| Limit | Value |
|---|---|
| A push's body | 256 KiB after decompression; at most 500 entries |
| A snapshot's content | 16 MiB gzip-compressed, in at most 8 parts of at most 2 MiB, which keeps each request well inside the API host's 6 MB ([`platform.md`](platform.md#hosting)); a device has one upload in progress at a time, so its unstored parts never pass one snapshot. And 64 MiB decompressed, which the apps keep to, since the server never opens it. A session with its meta is about 430 bytes of JSON, so 64 MiB holds some 150,000 sessions, decades at 10 a day; JSON compresses roughly tenfold, so the upload is a few MiB on the wire. Redo this sum before changing the cap: sessions are never deleted, so a record only grows, and a record too big for one snapshot would stop compaction |
| A page of the log | 500 entries, or 1 MiB of change sets; at least one entry when any follows `after` |
| One entry's `change_set` | 160 KiB; a larger change (a device's whole record at setup) is split across entries, or sent as a snapshot |
| Codes | 5 per email per hour and 10 per day, 20 per IP per hour; 5 wrong guesses per code; 10 minutes each ([`platform.md`](platform.md#sign_in_codes) gives the reasoning) |
| Authenticated requests | 120 per token per minute |

### Fields

What the server accepts in each field a client sends. A value outside its rule is `bad_request`, checked before the target's own rules ([Order of checks](#order-of-checks)), so the cases tables never meet a malformed value. The apps check the same rules before sending, so a user sees the problem as they type rather than as a refusal.

**General rules.**

- **Strings** are UTF-8, and hold no control characters (U+0000 to U+001F, U+007F). Lengths count Unicode code points.
- **Unknown members.** The server ignores a request member this page does not list, and a client ignores a response member it does not know, so the server can add a field within a profile without breaking a shipped build. Removing or changing a field takes a new profile ([Links and relations](#links-and-relations)).
- **Ids** are lowercase UUIDv7 strings, 36 characters, the version and variant checked.
- **Instants** are RFC 3339 strings in UTC with milliseconds, as the server sends them.
- **Integers** in a URI or a body are decimal, with no sign, no leading zero and no fraction.

| Where | Field | Rule |
|---|---|---|
| Every request | `User-Agent` | `SleevesUp-Android/<build>` or `SleevesUp-iOS/<build>`, the build being 8 or 10 digits (`YYYYMMDD` or `YYYYMMDDNN`). One the server cannot read is treated as below the minimum: `update_needed` |
| Authenticated requests | The bearer token | Opaque to the client: a string of at most 64 characters from the base64url alphabet, sent as given. Anything else reads as an unknown token: `signed_out` |
| `sync:sign-in-codes`, `sync:tokens` | `email` | 3 to 254 characters, with no whitespace and exactly one `@` that has characters on both sides. Nothing more is checked: the code mailed to it is the real test. Compared case-insensitively, stored as sent |
| `sync:tokens` | `code` | Exactly six ASCII digits |
| `sync:sign-in-codes`, `sync:deletion-request` | `Accept-Language` | Any well-formed header; the mail is in Arabic when `ar` comes before `en` in it, in English otherwise, including when it is missing |
| `sync:tokens` | `device.id` | An id |
| `sync:tokens` | `device.platform` | `android` or `ios` |
| `sync:tokens` | `device.model` | 1 to 100 characters |
| `sync:push-registration` | `service` | `apns` |
| `sync:push-registration` | `token` | Lowercase hexadecimal, an even number of digits, 64 to 200. APNs tokens are 64 digits today, but Apple does not promise their length |
| `sync:log` (push) | `entries` | 1 to 500 items |
| `sync:log` (push) | `entry_id` | An id |
| `sync:log` (push), `sync:snapshots` | `record_schema_version` | An integer from 1 to 2,147,483,647 |
| `sync:log` (push) | `change_set` | A string, its size bounded by [Sizes and rates](#sizes-and-rates); never parsed |
| `sync:log` (pull) | `after` | An integer, 0 or more |
| `sync:log` (pull) | `limit` | An integer from 1 to 500 |
| `sync:log`, `sync:snapshots` | `anchor_seq`, `anchor_id` | An integer, 0 or more (a first snapshot of an empty log covers position 0), and an id; both or neither |
| `sync:snapshots` | `snapshot_id` | An id |
| `sync:snapshots` | `through_seq` | An integer, 0 or more |
| `sync:snapshots` | `size_bytes` | An integer from 1 to 16,777,216 |
| `sync:snapshots` | `part_count` | An integer from 1 to 8 |
| `sync:snapshot-part` (send) | `snapshot_id`, `part_no` | An id, and an integer of 1 or more; above 8 is `too_large`, a snapshot past its cap, not a malformed request |
| `sync:snapshot-part` (send) | The body | 1 byte to 2 MiB (2,097,152 bytes), `Content-Type: application/octet-stream`, sent as it is, never gzip-encoded again |
| `sync:lease` (take) | `session_id` | An id |
| `sync:lease` (take) | `expires_at` | An instant no more than 48 hours after the server's clock, since a session's midnight is at most a day and its zone's offset away. One already past is stored, and is simply not live |
| `sync:lease` (take, release) | `If-Match` | One quoted id, as the lease's `ETag` gives it |
| `sync:purchases` | `store` | `play` or `app_store` |
| `sync:purchases` | `product_id` | 1 to 100 characters. Another product than `sync_lifetime` is well-formed, and answered `purchase_invalid` |
| `sync:purchases` | `proof` | 1 to 16,384 characters: a Play purchase token, or an App Store signed transaction |
| `sync:deletion-request`, `sync:current-token`, `sync:remove` | The body | None; one sent is ignored |

## 5. Resources

### Relations

The whole surface a client codes against. "Entitled" marks a target that refuses `not_entitled` without the purchase; its link is left out of the account until the account holds one.

| Relation | Found in | Methods | Entitled | The target |
|---|---|---|---|---|
| `sync:sign-in-codes` | Root | POST | — | Emails a sign-in code |
| `sync:tokens` | Root | POST | — | Exchanges a code for a token, creating the account and enrolling the device |
| `sync:account` | Root (authenticated), a new token | GET | — | The signed-in account, and the links to everything else |
| `sync:current-token` | Account | DELETE | — | The calling token: revoked to abandon an unfinished setup |
| `sync:devices` | Account | GET | — | The account's enrolled devices |
| `sync:current-device` | Account | GET | — | The calling device |
| `sync:remove` | Each device but the current one | DELETE | — | Removes that device |
| `sync:push-registration` | The current device, on iOS | PUT | — | Where to ping this iPhone |
| `sync:log` | Account | GET, POST | yes | Pulls the log a page at a time; pushes entries |
| `next` | A page of the log | GET | yes | The page after it |
| `sync:latest-snapshot` | Account, once one exists | GET | yes | The latest snapshot |
| `sync:snapshots` | Account | POST | yes | Stores a snapshot whose parts have been sent |
| `sync:snapshot-due` | A push's reply, when one is due | POST | yes | The same target as `sync:snapshots`, linked to ask this device for one |
| `sync:snapshot-part` | Account; a snapshot | PUT from the account's, GET from a snapshot's | yes | One part of a snapshot's content |
| `sync:lease` | Account | PUT, DELETE | yes | The open session's hold across devices |
| `sync:purchases` | Account, while not entitled | POST | — | Registers a store purchase |
| `sync:deletion-request` | Account | PUT, DELETE | — | The account's pending deletion: requested, or cancelled during its seven days |
| `profile` | Root | — | — | Names the contract's version; never fetched |

Each resource below gives, in this order: what it is, its representation, the links it carries and when, then each method with its request, reply, rules, and its cases as a table where the outcome depends on what the server holds. Every resource's representation (the root, the account, devices, a page of the log, a snapshot) also carries `self` and the `sync` CURIE; any other reply declares the CURIE only when it carries an extension relation, as a push's reply does. The examples leave the CURIE out after the root. The `href` values are the reference layout's ([§9](#9-reference-layout)), shown for readability only.

### Root

The entry point, at `SYNC_BASE_URL`. Answers with or without a token.

**`GET`**, `200`:

```json
{
  "_links": {
    "self": { "href": "/" },
    "curies": [ { "name": "sync", "href": "https://nexusai.world/sleeves-up/sync/rels/{rel}", "templated": true } ],
    "profile": { "href": "https://nexusai.world/sleeves-up/sync/profiles/1" },
    "sync:sign-in-codes": { "href": "/sign-in-codes" },
    "sync:tokens": { "href": "/tokens" },
    "sync:account": { "href": "/accounts/019b2a7e-…" }
  }
}
```

| Link | Present when |
|---|---|
| `sync:sign-in-codes`, `sync:tokens`, `profile` | Always |
| `sync:account` | The request carries a valid token |

`Cache-Control: private, max-age=86400` with `Vary: Authorization`: the links rarely change, and a kept link survives a move anyway, but they differ with and without a token, so a copy cached before signing in is never reused after.

### Sign-in codes

A 6-digit code emailed to an address, alive for ten minutes.

**`POST`** to `sync:sign-in-codes`:

```json
{ "email": "someone@example.com" }
```

**Reply:** `202`, no body, whether or not the email has an account, so the answer never tells whether an account exists. The code is sent after the reply.

**Rules**

- A new code voids the email's earlier unconsumed codes.
- Limited to 5 codes per email an hour and 10 a day, and 20 per IP an hour ([Limits](#4-limits)).
- The mail is in the request's language ([Wire format](#wire-format)).

### Tokens

A device's credential. Created by exchanging a code, the way an OAuth token endpoint exchanges a grant; revoked through `sync:current-token`.

**`POST`** to `sync:tokens`:

```json
{
  "email": "someone@example.com",
  "code": "482913",
  "device": { "id": "019bf1d2-…", "platform": "android", "model": "Pixel 9" }
}
```

**Reply:** `201`, with `Location` the new token's `sync:current-token` target, and the account embedded so setup can pick its path without another request:

```json
{
  "token": "…",
  "_links": {
    "self": { "href": "/tokens/current" },
    "sync:account": { "href": "/accounts/019b2a7e-…" }
  },
  "_embedded": {
    "sync:account": { "id": "019b2a7e-…", "entitlement": "lifetime", "has_record": true, "latest_seq": 1842, "…": "as in Account" }
  }
}
```

**Rules**

- **One transaction**: consume the code, create the account on first use, record the device, enrol it, issue the token.
- A device with a record of its own on an account that holds one applies the account's first and pushes after ([`app-data.md`](app-data.md#setup)).

**Cases**

| The code, the email and the install | Result |
|---|---|
| The code is wrong, fewer than five wrong guesses so far | `bad_code`; the guess is counted |
| The code is past ten minutes, consumed, replaced, or has had five wrong guesses | `code_expired` |
| Right code, a new email | The account is created; the device recorded and enrolled; a token issued |
| Right code, a known email | The device recorded and enrolled with that account; a token issued. A pending deletion stays pending, and shows in the embedded account |
| Right code, an email whose account's deletion has started | A new, empty account: the deletion freed the address |
| The install is enrolled with another account | That enrolment becomes `removed` and its tokens there are revoked, in the same transaction |
| The install is already enrolled with this account | Re-enrolled (`enrolled_at` moves); a new token is issued |

**`DELETE`** to `sync:current-token`: no body, `204`. Called only to abandon an unfinished setup: once set up, sync cannot be turned off.

| The device holds | Result |
|---|---|
| Another valid token for the account | Only the calling token is revoked |
| No other valid token for the account | The token is revoked, the enrolment becomes `removed`, the push registration is dropped |

### Account

The signed-in account: its entitlement, whether the account holds a record, and the links to everything else. The resource every setup step, catch-up and Restore purchase starts from.

**`GET`** to `sync:account`, `200`:

```json
{
  "id": "019b2a7e-…",
  "email": "someone@example.com",
  "entitlement": "lifetime",
  "has_record": true,
  "latest_seq": 1843,
  "created_at": "2025-12-17T19:33:20.000Z",
  "_links": {
    "self": { "href": "/accounts/019b2a7e-…" },
    "sync:current-token": { "href": "/tokens/current" },
    "sync:devices": { "href": "/accounts/019b2a7e-…/devices" },
    "sync:current-device": { "href": "/accounts/019b2a7e-…/devices/019bf1d2-…" },
    "sync:log": { "href": "/accounts/019b2a7e-…/log{?after,anchor_seq,anchor_id,limit}", "templated": true },
    "sync:latest-snapshot": { "href": "/accounts/019b2a7e-…/snapshots/019bd3a1-…" },
    "sync:snapshots": { "href": "/accounts/019b2a7e-…/snapshots{?anchor_seq,anchor_id}", "templated": true },
    "sync:snapshot-part": { "href": "/accounts/019b2a7e-…/snapshots/{snapshot_id}/parts/{part_no}", "templated": true },
    "sync:lease": { "href": "/accounts/019b2a7e-…/lease" },
    "sync:deletion-request": { "href": "/accounts/019b2a7e-…/deletion-request" }
  }
}
```

| Field | Meaning |
|---|---|
| `entitlement` | `none`, or `lifetime` once the purchase is held. An enum, not a boolean, so a trial or a subscription can be added; values are frozen once shipped, and a new one comes with a new profile |
| `has_record` | The account's log or snapshots hold anything. A setup resumed after the app was closed reads it to pick its next step without signing in again ([`app-data.md`](app-data.md#setup)) |
| `latest_seq` | The log's newest position; 0 for an empty log |
| `_embedded` `sync:deletion-request` | The pending deletion, when there is one ([Deletion request](#deletion-request)). Every device shows its `due_at` with Cancel; the account works as before until then |

| Link | Present when |
|---|---|
| `sync:current-token`, `sync:devices`, `sync:current-device` | Always |
| `sync:log`, `sync:snapshots`, `sync:snapshot-part`, `sync:lease` | `entitlement` is not `none` |
| `sync:latest-snapshot` | `entitlement` is not `none`, and a snapshot exists |
| `sync:purchases` | `entitlement` is `none` |
| `sync:deletion-request` | Always |

### Devices

The account's enrolled installs. A removed device is left out.

**`GET`** to `sync:devices`, `200`:

```json
{
  "_links": { "self": { "href": "/accounts/019b2a7e-…/devices" } },
  "_embedded": {
    "sync:devices": [
      { "id": "019bf1d2-…", "platform": "android", "model": "Pixel 9", "current": true,
        "enrolled_at": "2025-12-21T06:53:20.000Z", "last_active_at": "2025-12-21T09:40:00.000Z",
        "_links": { "self": { "href": "/accounts/019b2a7e-…/devices/019bf1d2-…" } } },
      { "id": "019ba0b4-…", "platform": "ios", "model": "iPhone", "current": false,
        "enrolled_at": "2025-12-17T19:33:20.000Z", "last_active_at": "2025-12-21T09:23:20.000Z",
        "_links": {
          "self": { "href": "/accounts/019b2a7e-…/devices/019ba0b4-…" },
          "sync:remove": { "href": "/accounts/019b2a7e-…/devices/019ba0b4-…" } } }
    ]
  }
}
```

`GET` to `sync:current-device` answers one device in the same shape. On an iPhone, its links add `sync:push-registration`.

| Link on a device | Present when |
|---|---|
| `sync:remove` | It is not the calling device: sync cannot be turned off from the device itself |
| `sync:push-registration` | It is the calling device, and an iPhone |

**`DELETE`** to `sync:remove`: no body, `204`.

| The target | Result |
|---|---|
| Another device enrolled with the account | Its enrolment becomes `removed`, its tokens are revoked, its push registration is dropped; its next request gets `signed_out` |
| The calling device | `bad_request`: no link offers it |
| No device enrolled with the account | `not_found` |

A device leaves an account by being removed from another of its devices, by uninstalling (the stale entry stays in the list, harmless, until removed), or with the account's deletion, requested through `sync:deletion-request`, or by mail for someone without the app, and carried out automatically seven days later ([`platform.md`](platform.md#account-deletion)).

**`PUT`** to `sync:push-registration`:

```json
{ "service": "apns", "token": "a1b2c3…" }
```

**Reply:** `204`. It replaces the device's earlier registration; a repeat with the same token changes nothing. An iPhone sends it when setup completes, whenever iOS hands it a new token, and at each launch, which also restores a registration a server restore lost.

### Log

The account's ordered entries. Each entry is one local transaction of one device, numbered by the server.

#### Push: `POST` to `sync:log`

The template's variables: `anchor_seq` and `anchor_id`, the device's anchor ([Restore check](#restore-check)).

**Request**

```json
{
  "entries": [
    { "entry_id": "019bf1e0-…", "record_schema_version": 3,
      "change_set": "{\"sessions\":[{…}],\"session_meta\":[{…}]}" }
  ]
}
```

**Reply:** `200`

```json
{
  "entries": [ { "entry_id": "019bf1e0-…", "seq": 1843 } ],
  "latest_seq": 1843,
  "_links": {
    "sync:snapshot-due": { "href": "/accounts/019b2a7e-…/snapshots{?anchor_seq,anchor_id}", "templated": true }
  }
}
```

**Rules**

- **One entry is one local transaction**, and its `change_set` is a string holding that transaction's change set ([Change sets](#6-change-sets)). The server stores it as sent and never parses it, so it learns neither which tables nor which rows an entry touches.
- **The anchor** is the newest position the device knows the server holds, and the id of what holds it: an entry's `entry_id`, or, at a position only a snapshot covers, the snapshot's `snapshot_id`. It is left out only by the first push of setup's fallback, when a snapshot of the whole record was refused as `too_large` and the account holds no record yet ([`app-data.md`](app-data.md#setup)); every later push carries the last entry already confirmed.
- **Order.** A device sends its outbox oldest first, and entries get consecutive `seq` numbers in the order sent.
- **`sync:snapshot-due`** is present when the log has grown by more than 1,000 entries or 1 MiB since the latest snapshot, and asks this device to upload one after its next pull ([Snapshots](#snapshots)).
- After the commit, the server pings the account's other iPhones ([Pings](#7-pings)).

**Cases**

| The push | Result |
|---|---|
| The anchor fails the restore check | `log_diverged`; nothing stored |
| No anchor, and the account already holds a record | `account_has_record`; nothing stored. Another device set the account up meanwhile |
| Over 256 KiB or 500 entries | `too_large`; nothing stored |
| An `entry_id` not yet stored for the account | Stored, with the next `seq` |
| An `entry_id` already stored | Its stored `seq` returned; nothing written. A push whose answer was lost is simply sent again |
| Some of each | Each as above, in one transaction; the new ones take consecutive `seq` numbers in the order sent |

#### Pull: `GET` to `sync:log`

The template's variables: `after`, the last position the device applied; `anchor_seq` and `anchor_id`, its anchor; `limit`, a page size up to 500 (the default).

**Reply:** `200`, entries after `after`, oldest first:

```json
{
  "latest_seq": 1843,
  "_links": {
    "self": { "href": "/accounts/019b2a7e-…/log?after=1842" },
    "next": { "href": "/accounts/019b2a7e-…/log?after=1843{&anchor_seq,anchor_id}", "templated": true }
  },
  "_embedded": {
    "sync:entries": [
      { "seq": 1843, "entry_id": "019bf1e0-…", "device_id": "019bf1d2-…",
        "record_schema_version": 3, "change_set": "{…}", "created_at": "2025-12-21T09:40:00.123Z" }
    ]
  }
}
```

**Rules**

- **A page** holds up to `limit` entries and stops before passing 1 MiB of change sets, always holding at least one entry when any follows `after`.
- **`next`** is present when the page stopped short of `latest_seq`. It is a template, so the device fills in its anchor as it stands after applying this page, never the one it held before.
- **An entry never spans two pages**, so a device that applies each page in one transaction, moving its `applied_seq` with it, never splits a transaction.
- **The anchor is left out** only by the download of setup and of a rejoin, which hold none yet.

**Cases**

| The pull | Result |
|---|---|
| The anchor fails the restore check | `log_diverged` |
| An entry after `after` has had its change set cleared | `log_trimmed`: the position predates the retained log |
| `after` is at or past `latest_seq` | No entries, no `next` |
| Otherwise | The next page |

### Restore check

A server restored from a backup has lost the entries after its restore point, and hands their `seq` numbers to new entries. A position alone cannot show that; a position and the id a device minted for it can, since no id is reused. So the server keeps every entry's `seq` and `entry_id`, and every snapshot's `through_seq` and `snapshot_id`, after their change sets are cleared ([`platform.md`](platform.md#retention)), and checks the anchor (`anchor_seq`, `anchor_id`) a push, a pull or a snapshot upload carries in its URI: the newest position the device knows the server holds, with the id of the entry or snapshot that holds it.

| At `anchor_seq` the server holds | Answer |
|---|---|
| An entry whose `entry_id` is `anchor_id` | Passes |
| A snapshot whose `snapshot_id` is `anchor_id`, at its `through_seq` | Passes |
| An entry or a snapshot with another id | `log_diverged` |
| Nothing, or `anchor_seq` is past `latest_seq` | `log_diverged` |
| No anchor (a download at setup or a rejoin; an upload, or the first push of setup's fallback, to an account with no record) | Not checked; an upload or push without one to an account that holds a record is `account_has_record` |

### Snapshots

A device-built copy of the whole record as of a log position, so a joining device need not pull the log from its start. A snapshot never changes once stored.

**Its content travels in parts.** The content is the snapshot's change set ([Snapshot](#snapshot)), gzip-compressed, and the server never opens it. The API's host takes no request or reply over 6 MB ([`platform.md`](platform.md#hosting)), so the device cuts the content into parts of at most 2 MiB, in order, and joins them on download. Parts are sent and read as `application/octet-stream`, with no `Content-Encoding`, so no HTTP layer unpacks them on the way: the device decompresses the joined content, and stops past 64 MiB as a snapshot no build writes.

#### Download: `GET` to `sync:latest-snapshot`, then to each part

**Reply:** `200`:

```json
{
  "snapshot_id": "019bd3a1-…",
  "through_seq": 1500,
  "device_id": "019ba0b4-…",
  "record_schema_version": 3,
  "part_count": 1,
  "size_bytes": 412380,
  "created_at": "2025-12-20T03:06:40.000Z",
  "_links": {
    "self": { "href": "/accounts/019b2a7e-…/snapshots/019bd3a1-…" },
    "sync:snapshot-part": { "href": "/accounts/019b2a7e-…/snapshots/019bd3a1-…/parts/{part_no}", "templated": true }
  }
}
```

Then **`GET`** to `sync:snapshot-part` for each `part_no` from 1 to `part_count`. **Reply:** `200`, the part, `application/octet-stream`.

**Cases**

| The account holds | Result |
|---|---|
| No snapshot yet | No `sync:latest-snapshot` link: the device pulls the log from 0 |
| A snapshot | The account links the latest one |
| A kept link to a snapshot whose parts have since been cleared, or a part of one | `not_found`: the device re-reads the account. The two latest keep their parts ([`platform.md`](platform.md#retention)), so this needs two newer snapshots in between |
| Joined parts that do not sum to `size_bytes` | The device drops them and downloads again: a part was cut short on the way |

#### Upload: send the parts, then store the snapshot

**1. Send each part:** `PUT` to the account's `sync:snapshot-part`, with `snapshot_id` the new snapshot's and `part_no` from 1. The body: the part, `application/octet-stream`. **Reply:** `204`.

**2. Store:** `POST` to `sync:snapshots`, or to the push reply's `sync:snapshot-due`. The template's variables: `anchor_seq` and `anchor_id`, as on a push.

```json
{ "snapshot_id": "019bf1e2-…", "through_seq": 1843, "record_schema_version": 3, "part_count": 1, "size_bytes": 398112 }
```

**Reply:** `201`, with `Location` the new snapshot, no body.

**Rules**

- **`through_seq`** is the log position the snapshot covers through: the uploading device's `applied_seq`, with its outbox empty, so the snapshot holds exactly the log up to it.
- **`snapshot_id`** is a UUIDv7 the uploading device mints; a device that set the account up with this upload keeps it as its `anchor_id`. Its parts are kept under the token's account, so another account's id reaches nothing.
- **The anchor** is checked as on a push, so a device that has not yet seen a restore cannot label a snapshot with a `through_seq` that now names other entries. It is left out only by an upload to an account with no record, at setup or a rejoin, which holds no anchor yet.
- **Every rule is checked when the snapshot is stored**, not when a part is sent, so a device can send its parts and then hear that another device stored a snapshot first. That costs one upload, only when two devices race.
- **A part sent again** replaces the earlier one, so a lost answer is simply sent again.
- **One upload at a time per device.** The first part of a new snapshot deletes this device's parts of any other snapshot it never stored, so an upload given up never counts against the next. Parts never stored are deleted a day later.
- **A device's first setup** on an account with no record uploads its whole record this way instead of pushing every row.

**Cases**

| Step | The upload | Result |
|---|---|---|
| Send | Past 2 MiB, or `part_no` above 8: the snapshot is past its cap | `too_large` |
| Read | A part whose snapshot is not stored | `not_found`, so a part is cached only once it can no longer change |
| Send | The snapshot is already stored | `204`; nothing written |
| Store | The anchor fails the restore check | `log_diverged` |
| Store | `snapshot_id` already stored for the account | `201` with the stored snapshot's `Location`; nothing written. A snapshot whose answer was lost is simply stored again |
| Store | `through_seq` is not newer than the latest snapshot | `snapshot_stale` |
| Store | No anchor, and the account holds a record | `account_has_record`: at setup or a rejoin, another device set the account up meanwhile |
| Store | `through_seq` is beyond `latest_seq` | `bad_request`, a client bug |
| Store | Parts 1 to `part_count` not all there, or not summing to `size_bytes` | `upload_incomplete`: the device sends its parts again, then stores again |
| Store | Otherwise | Stored, and any part beyond `part_count` deleted. The two latest snapshots keep their parts ([`platform.md`](platform.md#retention)) |

### Leases

One per account: the server's hold on the one open session across an account's devices. Its entity tag is the session id it names, quoted (`"019bf1df-…"`).

**Representation**

```json
{ "session_id": "019bf1df-…", "device_id": "019bf1d2-…", "expires_at": "2025-12-21T20:00:00.000Z" }
```

`expires_at` is the session's own midnight, in the zone it was checked in under (here midnight in Dubai). The lease is live while the server's clock is before it.

#### Take: `PUT` to `sync:lease`

**Request**, plain, or with `If-Match` to take over a lease whose release was lost:

```json
{ "session_id": "019bf1df-…", "expires_at": "2025-12-21T20:00:00.000Z" }
```

**Reply:** `200`, the lease, with its `ETag`.

**Rules**

- **No answer is not a refusal.** An unreachable server never blocks a check-in; the device's first round that reaches it asks again, and two offline check-ins are settled by the merge's handover ([`app-data.md`](app-data.md#merge-rules-per-table)).
- **A takeover** is sent only after a `lease_held` whose `held.session_id` the client's own record shows closed: a release was lost. It repeats the request with `If-Match` set to that lease's tag, so it replaces exactly the lease it saw, and nothing taken since.

**Cases**

| The request | The lease the server holds | Result |
|---|---|---|
| Plain | None live (none, or expired) | Granted |
| Plain | One held by the caller's device | Granted, replacing it |
| Plain | A live one, held by another device | `lease_held`, with `held` |
| `If-Match` | A live one whose tag matches | Granted, replacing it |
| `If-Match` | None live, or one whose tag differs | `lease_changed`, with `held` when one is live: the client decides again, and with none live repeats the request plain |

**Check-out.** The device that checked in may check out offline. Any other device pushes its close as an entry before committing it, then releases. A push with no answer is sent once more with the same `entry_id`, which returns the stored `seq` if the first landed; with still no answer the check-out is refused ([`app-data.md`](app-data.md#the-lease)).

#### Release: `DELETE` to `sync:lease`

**Request:** no body, `If-Match` set to the session's tag. **Reply:** `204`.

| The lease the server holds | Result |
|---|---|
| A live one whose tag matches | Released |
| None live, or one whose tag differs | `lease_changed`; the client treats its lease as released, since nothing of its own is held |
| No `If-Match` | `bad_request` |

### Deletion request

One per account, like the lease: the account's pending deletion, from its request until the server carries it out seven days later or a device cancels it. It needs no entitlement, since a signed-in account mid-setup can be deleted too. How the server carries it out is in [`platform.md`](platform.md#account-deletion).

**Representation**, embedded in the account while pending:

```json
{ "requested_at": "2025-12-21T09:40:00.000Z", "due_at": "2025-12-28T09:40:00.000Z" }
```

`due_at` is seven days after `requested_at`. Within the hour after it, the account is locked out and every device gets `signed_out`; once that has begun, nothing here is reachable, since the account's tokens are revoked. The account's address gets a receipt on a request, a notice on a cancellation, and a confirmation once the deletion is done, each in the language of the request that asked for the deletion or cancelled it ([`platform.md`](platform.md#mail)).

#### Request: `PUT` to `sync:deletion-request`

**Request:** no body. The app sends it only after device unlock ([`app-data.md`](app-data.md#leaving)); the server sees only the token. **Reply:** `200`, the deletion request.

| The deletion the server holds | Result |
|---|---|
| None | Created, `due_at` seven days on; the receipt mailed |
| One pending | The pending one, unchanged: `due_at` never moves later |

#### Cancel: `DELETE` to `sync:deletion-request`

**Request:** no body; any device of the account may cancel, not only the one that asked. **Reply:** `204`.

| The deletion the server holds | Result |
|---|---|
| One pending | Cancelled; the notice mailed |
| None | `not_found`: the device re-reads the account |

### Purchases

A store purchase to register to the account. Its link is present only while the account's `entitlement` is `none`. A new purchase and Restore purchase both send the store's proof here: Restore purchase reads the account first, and sends the proof of each `sync_lifetime` purchase the store holds for the device's store account only when `entitlement` is `none` (after a refund reversed, a server restore, or a sign-in with a new account). How the server verifies a purchase and keeps it with one account is in [`platform.md`](platform.md#purchases-and-entitlement).

**`POST`** to `sync:purchases`:

```json
{ "store": "play", "product_id": "sync_lifetime", "proof": "…" }
```

**Reply:** `200`, the account, now with an `entitlement`, with `Content-Location` its URI. A purchase's links take effect at once ([Client side](#8-client-side)).

**Rules**

- **`store`** is `play` or `app_store`; **`product_id`** is `sync_lifetime`, the one product on both stores.
- **`proof`** is Play's purchase token, or the App Store's signed transaction (StoreKit 2's `jwsRepresentation`). The server reads the purchase from the store by the id in it and acts on the store's answer alone.
- **A purchase entitles the account on every platform**: bought on Play, it unlocks the account's iPhones too, and the other way round.
- **The device ties every purchase to the account** before buying: Play's `obfuscatedAccountId` and Apple's `appAccountToken` set to the account's `id`.
- **Only once the server holds it** does the device acknowledge it (Play) or finish the transaction (Apple). The server acknowledges a Play purchase too, so one the device never returns to is not refunded.
- **A pending purchase is not sent** (Play's slow payment methods, Apple's Ask to Buy). The store notifies the server when it completes, which registers it from the tie; the device also sends it once it completes.

**Cases**

| The purchase | Result |
|---|---|
| Not purchased in the store's answer (pending, cancelled, refunded, revoked), another product or app, or a family-shared copy | `purchase_invalid` |
| Already registered to another account, or tied in the store to another account that exists and is not being deleted | `purchase_claimed` |
| Registered to this account | The account answered, entitled; nothing new written, unless a refund since reversed makes the row active again |
| Not registered, tied to this account, to none (a promo code redeemed in the store), or to an account that no longer exists or is being deleted | Registered to this account; the account answered, entitled |
| The store does not answer | `503`: a server failure, retried later; never `purchase_invalid` |

## 6. Change sets

What a `change_set` string holds: one local transaction's change set. It is an object keyed by table name, each key holding the full rows that transaction wrote to that table; a table it did not touch is left out. Row keys are the record's column names, unchanged ([`app-data.md`](app-data.md#4-the-record-schema)), and a column that is null is sent as `null`, never left out. Rows are whole, never diffs. Every value has the type and format its column gives ([`app-data.md`](app-data.md#types-and-formats)); a device refuses to write a change set that breaks one, and stops at a pulled entry that does, never skipping it, as for a newer schema version ([Schema versions](#schema-versions)). The server never reads these.

A device applies a change set in one transaction, each row by its table's merge rule ([`app-data.md`](app-data.md#merge-rules-per-table)). The foreign keys are deferred, so the order of tables and rows inside it does not matter to them. The one-open-session trigger is not deferred, so the apply orders its own writes, closes before inserts ([`app-data.md`](app-data.md#merge-rules-per-table)).

### Check-out

```json
{
  "sessions": [
    { "id": "019bf1df-…", "habit_id": "019bc4…",
      "started_at": 1766303000000, "ended_at": 1766306600000, "time_zone": "Asia/Dubai" }
  ],
  "session_meta": [
    { "session_id": "019bf1df-…", "start_source": "widget", "start_device_id": "019bf1d2-…",
      "end_reason": "checked_out", "end_source": "timer_notification", "end_device_id": "019ba0b4-…" }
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
      "kind": "shown", "device_id": "019bf1d2-…",
      "title_key": "not_checked_in_title_3", "body_key": "not_checked_in_body_7", "occurred_at": 1766300401000 }
  ]
}
```

```json
{
  "nudge_events": [
    { "id": "019bf20a-…", "habit_id": "019bc4…", "day": "2025-12-21", "step": 0,
      "kind": "snoozed", "device_id": "019bf1d2-…",
      "title_key": null, "body_key": null, "occurred_at": 1766300460000 }
  ]
}
```

`title_key` and `body_key` are the wording the device displayed, on `shown` events only.

### Snapshot

A snapshot's `change_set` is the same shape: one change set holding every row of the record. Its schema version travels beside the change set, as an entry's does, never inside it.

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

Every entry and snapshot carries the writer's record schema version. A device applies entries at or below its own version, reading older ones through its migrations' mapping, and **stops** at the first newer one: it keeps its `applied_seq` short of it and tells the user to update. It never skips an entry it cannot read, since every later entry may depend on it. The server neither checks nor converts versions.

## 7. Pings

After a push commits, the server pings each of the account's other enrolled devices that has a push registration. The ping carries nothing; the device pulls as on any round.

- An HTTP/2 request to Apple with the APNs auth key: `apns-push-type: background`, `apns-priority: 5`, `apns-topic: com.nexusai.sleevesup`, body `{"aps":{"content-available":1}}`, and one `apns-collapse-id` per account so pings Apple has not delivered collapse into one.
- Sent to production; on `BadDeviceToken`, once to the sandbox, and the token's environment is remembered. A token both refuse, or one Apple answers `410 Unregistered`, is dropped.
- Best effort: iOS rations background pushes. Nothing depends on a ping arriving; the device syncs when opened.
- Android is never pinged. It syncs before each habit reminder decides whether to ring, and on its hourly reminder pass.

## 8. Client side

No HAL client library is worth adopting: the one current Kotlin Multiplatform library brings its own HTTP stack (Ktor) with YAML and XML libraries, and the Swift ones are unmaintained. The contract uses little of each spec, so the client's hypermedia layer is written once, in `:shared`'s `sync/` package, and used by both apps; each app keeps its own HTTP.

| Piece | Where | What it does |
|---|---|---|
| `HalDocument` | `:shared`, `sync/` | Decodes a representation's `_links` (relation to `href` and `templated`, a single link or an array) and `_embedded`, expands `sync:` relations through the CURIE, and answers whether a relation is present |
| `UriTemplate` | `:shared`, `sync/` | Expands the three template forms the contract uses: `{var}`, `{?a,b}` and `{&a,b}` (RFC 6570 levels 1 and 3, with the RFC's encoding). Any other operator is a contract breach: the request is not sent, and the round records `client_error`. Tested against the RFC's own examples for those forms |
| `SyncRelations` | `:shared`, `sync/` | The relation URIs, the profile, and the problem type base, each once |
| `SyncProblem` | `:shared`, `sync/` | Decodes a problem document: `code`, and `held` on the lease's refusals |
| `SyncLinks` | `:shared`, `sync/` | The root's and the account's links as last read, which the device keeps (`sync_links`, [`app-data.md`](app-data.md#device-never-leaves-this-install)), so a background round needs no request to find its targets. Refreshed at each launch, and replaced from every account representation the device receives (the account read, the one embedded in a new token, a purchase's reply), so a purchase's links take effect at once. Never holds `sync:latest-snapshot`: that link names one snapshot and goes stale with every upload, so a device reads the account just before following it |
| Requests | Each app: `HttpSyncApi` (Android), `SyncAPI.swift` (iOS) | Resolve an `href` against the URI of the response it came in (RFC 3986 §5), send the request with the token, `User-Agent`, `Accept-Language`, `If-Match` and `Accept-Encoding`, and hand the status, the headers it needs (`ETag`, `Location`, `Retry-After`) and the body to `:shared` |

- **From today's code**, in the `sync/` packages:

  | Today | Target |
  |---|---|
  | `SyncApi`, `HttpSyncApi` | Kept as the HTTP layer, sending requests to links instead of fixed paths |
  | `SyncWire` | Replaced by the HAL representations, which `HalDocument` decodes |
  | `SyncCodec` | Keeps the change set's encoding, with the renamed fields |
  | `SessionLease` | Follows the lease cases: `lease_held`, `lease_changed`, the takeover ([Leases](#leases)) |
  | `SyncRunner` | The round ([`app-data.md`](app-data.md#a-round)) |
  | `SyncSetup` | Setup's steps worked out from facts ([`app-data.md`](app-data.md#setup)) |
  | `SyncPurchases`, `PlayPurchases`, `PurchaseSettler` | Kept: tie each purchase to the account and send its proof; the settler, at each resume while `entitlement` is `none`, is the backstop to the store's notifications ([Purchases](#purchases)) |
  | `SyncStore`, `SyncDatabase` | Give way to the `device` store and the record's `outbox` and `sync_position` ([`app-data.md`](app-data.md#9-sync-on-the-device)) |

- **Redirects.** On `308`, the app repeats the request at the new URI with the same method and body, then replaces the kept link, whatever its HTTP stack does with redirects on its own.
- **Dependencies.** None new: `:shared` already uses kotlinx-serialization-json in `sync/`, the only place `commonMain` may use it.
- **Fallback.** Should the template code ever prove a burden, std-uritemplate (a Java library and a Swift package, no dependencies) replaces `UriTemplate` on each platform, at the cost of two implementations.

## 9. Reference layout

**Informative.** The paths the reference server serves, for the people building it. No client depends on them: each reaches a client only as a link, so the server may change any of them, answering the old path with `308 Permanent Redirect` ([Links and relations](#links-and-relations)). Paths are relative to the root; `{a}` is the account's `id`.

| Relation | Reference path |
|---|---|
| (root) | `/` |
| `sync:sign-in-codes` | `/sign-in-codes` |
| `sync:tokens` | `/tokens` |
| `sync:current-token` | `/tokens/current` |
| `sync:account` | `/accounts/{a}` |
| `sync:devices` | `/accounts/{a}/devices` |
| `sync:current-device`, `sync:remove` | `/accounts/{a}/devices/{device_id}` |
| `sync:push-registration` | `/accounts/{a}/devices/{device_id}/push-registration` |
| `sync:log`, `next` | `/accounts/{a}/log{?after,anchor_seq,anchor_id,limit}` |
| `sync:snapshots`, `sync:snapshot-due` | `/accounts/{a}/snapshots{?anchor_seq,anchor_id}` |
| `sync:latest-snapshot` | `/accounts/{a}/snapshots/{snapshot_id}` |
| `sync:snapshot-part` | `/accounts/{a}/snapshots/{snapshot_id}/parts/{part_no}` |
| `sync:lease` | `/accounts/{a}/lease` |
| `sync:purchases` | `/accounts/{a}/purchases` |
| `sync:deletion-request` | `/accounts/{a}/deletion-request` |

- **Every path under `/accounts/{a}` checks `{a}` against the token's account**, and every `{device_id}` and `{snapshot_id}` against that account's own (but for sending a part, whose snapshot is not stored yet and whose parts are kept under the token's account), answering `not_found` for any other, never `403`, so a request never learns that another account or device exists. The path carries the id so that each resource has one URI whoever asks, and so that the logs and the audit trail name the account in every line ([`platform.md`](platform.md#backups-and-restores)).
- **`/tokens/current`** means the calling token: tokens have no id a client sees.
- **The store notification endpoints** the platform serves to Play and Apple are not part of this contract: no client follows them ([`platform.md`](platform.md#purchases-and-entitlement)).
