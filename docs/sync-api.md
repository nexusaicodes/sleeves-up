# Sync server contract

What the apps expect of the paid-sync server. The server is private and lives elsewhere; this page is the app side of the contract, and the request and reply bodies are `SyncWire` in `:shared` (`shared/src/commonMain/kotlin/com/checkin/app/sync/SyncWire.kt`). The clients are Android's `HttpSyncApi` and iOS's `HTTPSyncAPI`; each app's tests use a `FakeSyncServer` that behaves as described here.

## What the server can see

- **The account:** an email, an `accountId` (a lowercase UUID, which Apple's `appAccountToken` requires), the entitlement, and the device ids that have signed in.
- **The record, as ciphertext only.** Each batch is `SyncCodec`'s JSON sealed with AES-256-GCM (`RecordCipher`) under the account's record key. That key is generated on the user's first device and never leaves the user's devices: it is shown once as a recovery key, and typed on each other device. A device keeps a new key only after asking again that the account holds no batch, and a batch its key does not open stops its rounds (`WrongKey`), so two devices setting up at once never split the record unseen. The server stores the batches as bytes and returns them in order. It cannot read, merge or validate them.
- **An iPhone's push token**, in the clear: where Apple delivers the ping (see [Pings](#pings)). Android registers none.
- **The lease**, in the clear: a session uuid, the holder device id, and the instant it expires. This is the one piece of the record the server reads, and it is what enforces one open session across devices.

## Base URL

Set at build time: `-PSYNC_BASE_URL=https://…` becomes `BuildConfig.SYNC_BASE_URL`. When it is empty, the Sync row is hidden and the app makes no call at all. All paths below are relative to it. Bodies are JSON. Every call after sign-in sends `Authorization: Bearer <token>`.

## Status codes

- **2xx:** success, with the body below.
- **4xx:** a refusal, with body `{"error": "<code>"}`.
- **5xx, or any network failure:** the client treats it as unreachable and tries again later.
- A 2xx body the client cannot parse is also treated as unreachable.

The error codes the client acts on:

| Code | Meaning |
|---|---|
| `bad_code` | wrong 6-digit code |
| `code_expired` | the code is too old; the user asks for a new one |
| `signed_out` | the token is no longer valid (any call); the client forgets the account and the user signs in again |
| `not_entitled` | the call needs the purchase |
| `purchase_invalid` | the store did not confirm the purchase |

## Endpoints

| Method and path | Request | Reply | Notes |
|---|---|---|---|
| `POST /v1/code` | `{email}` | 2xx, any body | Emails a 6-digit code. Rate-limit per email and per IP. |
| `POST /v1/sign-in` | `{email, code, deviceId}` | `{token, accountId, entitled, accountHasRecord}` | Creates the account on first use. `accountHasRecord` is true once any batch is stored. |
| `POST /v1/purchase` | `{store: "play"\|"app_store", productId, proof}` | `{entitled}` | `proof` is Play's purchase token or the App Store's signed transaction. Verify it with the store (Play Developer API, App Store Server API) and check that it is tied to this account: Play's `obfuscatedAccountId` or Apple's `appAccountToken` equals `accountId`. Acknowledging on the server is allowed; the Android client acknowledges too, and the iOS client finishes the transaction once the server has it. |
| `GET /v1/entitlement` | — | `{entitled}` | Used by "Restore purchase". |
| `GET /v1/batches?after=N` | — | `{batches: [{seq, sealed}], more}` | Batches with `seq > N`, oldest first. `sealed` is base64. `seq` is strictly increasing per account. `more` is set when the page stopped short of the end. Needs the entitlement. |
| `POST /v1/batches` | `{sealed}` | `{seq}` | Appends one batch. Needs the entitlement. Accept a body up to 256 KiB: a client splits a larger push (a device's first is its whole history) into batches whose plaintext stays within `SyncCodec.MAX_BATCH_BYTES` (160 KiB), which sealed and base64'd fits. |
| `POST /v1/lease` | `{lease: {sessionUuid, holder, expiresAt}, replacing}` | `{granted, held}` | See [Leases](#leases). |
| `DELETE /v1/lease/{sessionUuid}` | — | 2xx | Releases the lease if it names that session; anything else is a no-op. |
| `PUT /v1/push-token` | `{platform: "apns", token}` | 2xx | Stores where to ping this device (the signed-in device id): its APNs device token, as hex. Replaces the device's earlier one. |
| `POST /v1/sign-out` | — | 2xx | Revokes the token, and drops the device's push token. |

## Leases

The lease is how the server keeps one session open across all of an account's devices (`SessionLease`, `SessionLeases` in `:shared`).

- **Expiry.** The client sets `expiresAt` to the session's own midnight, in the zone where it was checked in. The lease is live while `now < expiresAt`.
- **When to grant.** Grant the request, replacing whatever lease is held, if any of these is true:
  - no lease is held;
  - the held lease has expired;
  - the held lease's `holder` is the requesting device;
  - the held lease's `sessionUuid` equals the request's `replacing`. The client sends `replacing` only for a session its own record shows closed, which happens when a release was lost.
- **When to refuse.** Otherwise answer `{granted: false, held: <the live lease>}`. The client then refuses the check-in and tells the user to check out on the other device.
- **No answer is not a refusal.** A check-in with the server unreachable goes ahead, and the device's first round that reaches the server then asks the lease for that session. If two devices both check in that way, the merge closes the earlier session at the later one's start (`ClosedBy.HANDOVER`).
- **Check-out.** Only the device that checked in may check out while the server is unreachable. Any other device first pushes its close as a batch, then releases the lease. A push whose answer is lost may have landed, so before refusing, that device pulls once to see whether the server holds its close.
- **Turning sync off.** The device runs a last round, releases the lease it holds, then calls `POST /v1/sign-out`. A token revoked server-side gets no such chance, so its lease ends only at its expiry.

## Pings

After a `POST /v1/batches`, the server pings every other device of the account that has a push token, so a change made on one device reaches the others' planned reminders and widget before they are opened. The ping carries nothing: the device pulls as on any round.

- **APNs, from the server, with no SDK in the app.** An HTTP/2 request to Apple with the account's APNs auth key: `apns-push-type: background`, `apns-priority: 5`, `apns-topic: com.nexusai.sleevesup`, body `{"aps":{"content-available":1}}`. Use the same `apns-collapse-id` per account, so pings Apple has not yet delivered collapse into one.
- **The environment.** Send to production; on `BadDeviceToken`, send once to the sandbox (a development build's token). A token both refuse, or one Apple answers `410 Unregistered`, is dropped.
- **Best effort.** iOS rations background pushes and may hold or drop one; the device still syncs when opened. Nothing depends on a ping arriving.
- **Android gets no ping.** It catches up with a sync of its own before each habit reminder decides whether to ring, and on its hourly reminder pass (`GuardedNudges`).

## Compaction

Batches only grow. A later change may let a client push a full record that replaces everything before it, so a new device pulls one batch instead of the whole history. It needs a new endpoint and a new client, and the batch format does not change.
