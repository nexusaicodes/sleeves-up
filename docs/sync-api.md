# Sync server contract

What the apps expect of the paid-sync server. The server is private and lives elsewhere; this page is the app side of the contract, and the representations and request bodies are `SyncResources` in `:shared` (`shared/src/commonMain/kotlin/com/checkin/app/sync/SyncResources.kt`), following the platform's `docs/api.md`. The clients are Android's `HttpSyncApi` and iOS's `HTTPSyncAPI`; each app's tests use a `FakeSyncServer` that behaves as described here. For real devices, `sync-mock/` serves this contract's happy path over https from AWS (`sync-mock/README.md`).

## What the server can see

- **The account:** an email, an `accountId` (a lowercase UUID, which Apple's `appAccountToken` requires), the entitlement, and the device ids that have signed in, each with its model name as the system reports it (Android's `Build.MODEL`, iOS's `UIDevice.model`, never a name the user gave the device), its platform and when it last called.
- **The record, readable.** Each batch's `record` is `SyncCodec`'s JSON text, sent over https and stored by the host encrypted at rest (DynamoDB's own encryption for `sync-mock/`). The server could read it but never interprets it: it stores the batches as sent and returns them in order, and does not merge or validate them. Signing in with the email is all a device needs to join; a device finishing the purchase asks again whether the account holds a batch, so one that paid while another set up merges into that record instead of starting a second.
- **An iPhone's push token**, in the clear: where Apple delivers the ping (see [Pings](#pings)). Android registers none.
- **The lease**, in the clear: a session uuid, the holder device id, and the instant it expires. This is the one piece of the record the server interprets, and it is what enforces one open session across devices.

## Base URL

Set at build time, and required to package either app (`docs/build-and-ci.md`): `-PSYNC_BASE_URL=https://…` becomes `BuildConfig.SYNC_BASE_URL`, and iOS's `SYNC_BASE_URL` build setting becomes `SyncBaseURL`. Until setup finishes, the app makes no call at all. All paths below are relative to it. Bodies are JSON. Every call after sign-in sends `Authorization: Bearer <token>`.

## Status codes

- **2xx:** success, with the body below.
- **4xx:** a refusal, with body `{"error": "<code>"}`.
- **5xx, or any network failure:** the client treats it as unreachable and tries again later. It tells the user which: no network, no answer in time, or a server failure (a 5xx).
- A 2xx body the client cannot parse is also treated as a server failure.

The error codes the client acts on:

| Code | Meaning |
|---|---|
| `bad_code` | wrong 6-digit code |
| `code_expired` | the code is too old; the user asks for a new one |
| `signed_out` | the token is no longer valid (any call); the client forgets the account and the user signs in again |
| `not_entitled` | the call needs the purchase |
| `purchase_invalid` | the store did not confirm the purchase |
| `rate_limited` | too many codes asked for (`POST /v1/code`, a 429); the client holds the next for a minute. A 429 with no code reads as this one |

## Endpoints

| Method and path | Request | Reply | Notes |
|---|---|---|---|
| `POST /v1/code` | `{email}` | 2xx, any body | Emails a 6-digit code. Rate-limit per email and per IP. |
| `POST /v1/sign-in` | `{email, code, deviceId, name?, platform?}` | `{token, accountId, entitled, accountHasRecord}` | Creates the account on first use. `accountHasRecord` is true once any batch is stored. `name` is the device's model and `platform` `android` or `ios`, for the device list. |
| `GET /v1/devices` | — | `{devices: [{deviceId, name?, platform?, lastSeenAt}]}` | The account's signed-in devices. Every authenticated call stamps its device's `lastSeenAt` (epoch millis) first. The finished Sync page lists them, and hides the list when this call fails. |
| `POST /v1/purchase` | `{store: "play"\|"app_store", productId, proof}` | `{entitled}` | `proof` is Play's purchase token or the App Store's signed transaction. Verify it with the store (Play Developer API, App Store Server API) and check that it is tied to this account: Play's `obfuscatedAccountId` or Apple's `appAccountToken` equals `accountId`. Acknowledging on the server is allowed; the Android client acknowledges too, and the iOS client finishes the transaction once the server has it. |
| `GET /v1/entitlement` | — | `{entitled}` | Used by "Restore purchase". |
| `GET /v1/batches?after=N` | — | `{batches: [{seq, record}], more}` | Batches with `seq > N`, oldest first. `record` is the JSON text a push sent, as a string. `seq` is strictly increasing per account. `more` is set when the page stopped short of the end. Needs the entitlement. |
| `POST /v1/batches` | `{record}` | `{seq}` | Appends one batch. Needs the entitlement. Accept a body up to 256 KiB: a client splits a larger push (a device's first is its whole history) into batches whose `record`, escaped as a JSON string, stays within `SyncCodec.MAX_BATCH_BYTES` (160 KiB). |
| `POST /v1/lease` | `{lease: {sessionUuid, holder, expiresAt}, replacing}` | `{granted, held}` | See [Leases](#leases). |
| `DELETE /v1/lease/{sessionUuid}` | — | 2xx | Releases the lease if it names that session; anything else is a no-op. |
| `PUT /v1/push-token` | `{platform: "apns", token}` | 2xx | Stores where to ping this device (the signed-in device id): its APNs device token, as hex. Replaces the device's earlier one. |
| `POST /v1/sign-out` | — | 2xx | Revokes the token, and drops the device's push token, and the device from the list once its last token is gone. Called only for a setup left unfinished (Cancel, or the join's Back). |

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
- **Sync stays on.** Once setup has finished there is no way to turn sync off, so a device never gives its lease back by signing out. A token revoked server-side ends its lease only at its expiry.

## Pings

After a `POST /v1/batches`, the server pings every other device of the account that has a push token, so a change made on one device reaches the others' planned reminders and widget before they are opened. The ping carries nothing: the device pulls as on any round.

- **APNs, from the server, with no SDK in the app.** An HTTP/2 request to Apple with the account's APNs auth key: `apns-push-type: background`, `apns-priority: 5`, `apns-topic: com.nexusai.sleevesup`, body `{"aps":{"content-available":1}}`. Use the same `apns-collapse-id` per account, so pings Apple has not yet delivered collapse into one.
- **The environment.** Send to production; on `BadDeviceToken`, send once to the sandbox (a development build's token). A token both refuse, or one Apple answers `410 Unregistered`, is dropped.
- **Best effort.** iOS rations background pushes and may hold or drop one; the device still syncs when opened. Nothing depends on a ping arriving.
- **Android gets no ping.** It catches up with a sync of its own before each habit reminder decides whether to ring, and on its hourly reminder pass (`GuardedNudges`).

## Compaction

Batches only grow. A later change may let a client push a full record that replaces everything before it, so a new device pulls one batch instead of the whole history. It needs a new endpoint and a new client, and the batch format does not change.

## The network line, on Android

**The free app makes no network call; paid sync is the one network use. Protect that line.** `INTERNET` is declared for sync alone: `SyncRunner`, `SyncSessions` and the setup flow reach the sync server (`docs/sync-api.md`), which every app build names (`SYNC_BASE_URL`), only after the user starts setup, and the record leaves only over https. The manifest declares seven permissions, none for exact alarms. The merged release manifest adds four: `ACCESS_NETWORK_STATE` and `WAKE_LOCK` (`androidx.work`), `USE_FINGERPRINT` (`androidx.biometric`, dead at minSdk 31 but declared unconditionally) and the app-scoped `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` from `androidx.core`. Verify by grepping `android/build/outputs/logs/manifest-merger-release-report.txt` for `uses-permission` (not `strings` on the merged manifest, which also matches components' `android:permission`). A dependency that sends anything itself (as ML Kit's `transport-backend-cct` did) falsifies the listing and privacy policy: Play Billing brings that same datatransport, and `AndroidManifest.xml` removes its CCT backend so it has nowhere to send (`OpenSourceLibrariesTest` pins the removal). **Play In-App Updates and Play Billing are the proprietary dependencies.** Billing is required for the sync purchase, and its terms and Play services parts are listed in `OpenSourceLibraries`. In-App Updates was admitted because it adds no permission: `app-update` 2.1.0, `core-common`, and gms `play-services-basement`/`-tasks` declare no permission, bind to the Play Store app over IPC (`BIND_UPDATE_SERVICE`), and merge in only the non-exported `PlayCoreDialogWrapperActivity` and the `com.google.android.gms.version` meta-data; the minified dex references no `java.net`/`javax.net`/OkHttp/Cronet/datatransport class. Re-verify all three (merger report, `aapt2 dump xmltree`, a dex grep) on any bump of it, and never take its `-ktx` artifact, which drags in old fragment and coroutines floors. Play's docs say the check sends Google device metadata, app version and installed modules, so the listing and the privacy policy say the app's only outside question is whether Play has a newer version, never that no third-party code collects anything. **That claim also needs emoji2's startup initializer removed** (`tools:node="remove"` in the manifest): Compose depends on `androidx.emoji2`, and its `EmojiCompatInitializer` otherwise asks Play services' font provider (`androidx.content.action.LOAD_EMOJI_FONT`) for an emoji font 500ms after every launch. Without it Compose sees `EmojiCompat.isConfigured()` false and draws emoji with the system font, so an emoji newer than the device's font is a blank box in a habit name. Don't swap in `emoji2-bundled` instead (9.7 MB). **Spark brings four more entries that run or register unasked, all removed the same way**: FileKit's startup initializer and its `FileKitFileProvider` (Spark's file pickers, which the app never opens), Compose Resources' `AndroidContextProvider` (captures the context for `Res.*` reads; Spark's Android code reads fonts and icons through `R`, and the app must make no `Res.*` read, since without the provider one throws `MissingResourceException`), and FileKit's gms `ModuleDependencies` service (asks Play services to install the photo-picker backport). Lint reports the last two as `MissingClass` (one has no class anywhere, the other it fails to find in Compose Resources), so each carries a scoped `tools:ignore="MissingClass"`. With them gone, `merged-manifest-allowlist.txt` lists nothing of Spark's. On a Spark bump, re-run the dex grep and re-read Spark's `Res.` usages. Any library can add the same kind of entry, with no permission and no networking class for the other greps to find, so **`:app:verifyMergedManifest`** (CI, and a dependency of `check`) compares every permission, component (with its `exported` value, guarding `permission` and a provider's `authorities` and `grantUriPermissions`, so a bump that exports or widens a listed component fails too), intent filter (actions, categories and data, so a deep link added to a listed activity fails), `<uses-feature>` with its `required`, meta-data, `<property>`, `<queries>` entry and startup initializer in the merged release manifest against `android/merged-manifest-allowlist.txt`, in both directions. A new entry fails the build naming it; read what it does (the merger report names its library), then list it with a comment on where it comes from, or remove it with `tools:node="remove"` if it reaches another app, a provider or the network, or runs unasked. Outbound links all go through `ui/about/ExternalLinks` as implicit intents: browser for the privacy policy, `ACTION_SENDTO` + `mailto:` for feedback (mail apps only, unlike `ACTION_SEND`), Play for rating. Each returns `false` rather than throwing (catching `ActivityNotFoundException` and `SecurityException`) so callers fall back to the clipboard. Feedback is an email the user reads before sending, not a POST, because any network call means a new Data Safety declaration.
