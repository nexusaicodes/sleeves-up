# Sync server contract

What the apps expect of the paid-sync server. The server is `sleeves-up-platform`, a separate repository, and its `docs/api.md` is the contract: the representations, the link relations, the problem codes and the limits. This page is the app side of it. The shared client layer is in `:shared` (`shared/src/commonMain/kotlin/com/checkin/app/sync/`: `SyncResources.kt`, `HalDocument`, `UriTemplate`, `SyncProblem`, `SyncRules`), and the record the change sets carry is `RecordCodec` ([`app-data.md`](app-data.md)). The client is `SyncApi` there too, one for both apps, over each one's `SyncTransport`: `HttpSyncTransport` on Android, `HTTPSyncTransport` on iOS. Every test runs the real client against a `FakeSyncServer`, an in-memory account that answers as `docs/api.md` says; the shared and Android tests share one, and iOS's tests, which cannot see Kotlin's, have their own. For a real server on a laptop, run the platform's own `sync api` mode (its README) and build with its URL.

## What the server can see

- **The account:** an email, an account id, the entitlement, and the devices that have signed in, each with its id, platform and model name as the system reports it (Android's `Build.MODEL`, iOS's `UIDevice.model`, never a name the user gave the device) and when it last called.
- **The record, readable.** Each log entry's `change_set` is `RecordCodec`'s JSON text, and each snapshot is the same JSON gzip-compressed, sent over https and stored encrypted at rest. The server never interprets either: it stores entries as sent and returns them in order, and merging is the devices' (`RecordMerge`).
- **An iPhone's push token**, in the clear: where Apple delivers the ping (see [Pings](#pings)). Android registers none.
- **The lease**, in the clear: a session id, the holder device and the instant it expires. This is the one piece of the record the server interprets, and it is what keeps one session open across devices.

## Base URL

Set at build time, and required to package either app (`docs/build-and-ci.md`): `-PSYNC_BASE_URL=https://…` becomes `BuildConfig.SYNC_BASE_URL`, and iOS's `SYNC_BASE_URL` build setting becomes `SyncBaseURL`. It names the API's root and nothing else. Until setup starts, the app makes no call at all.

## Following links

**The client builds no path.** It reads the root, then the account, and keeps their links in the `device` store (`DeviceStore.links`), so a round started in the background needs no request to find its targets. Every other link (a page's `next`, a snapshot's parts, a device's `remove`) is read from the reply that carried it, resolved against that reply's URI; a template is expanded (RFC 6570's simple, query and continuation forms) before it is resolved.

- **Kept links** are refreshed at each launch and after signing in, and replaced from every account representation that arrives (the account read, the one embedded in a token, a purchase's reply), so a link the account no longer carries (the log, after a refund) is dropped at once.
- **A `308`** is followed once by hand, with the same method and body, and a kept link that answered it is replaced.
- **Every request** sends `User-Agent: SleevesUp-Android/<build>` (`SleevesUp-iOS/<build>`) and `Accept-Language` (the app's language alone, `es`), and every one after sign-in `Authorization: Bearer <token>`. Bodies are JSON, but snapshot parts, which are bytes.
- **A refusal** is a problem document whose `code` the client acts on, as `docs/api.md`'s table says and `RoundRules` encodes for a round. A `5xx`, a timeout, no network, or a `2xx` whose body does not read, is the server being out of reach: the user is told which, and the next round tries again.
- **A refusal is worded by the app; the server words only a code the build does not know.** For such a code the problem document's `detail`, in the language `Content-Language` names, is shown as it is (`ServerMessage`) on the screen whose call was refused. The app's general server-problem text stands in when `detail` or the header is missing or in another language than the screen's, and always for a round's stop, which is kept as a code (`last_sync_problem`) and never as text. `title` is for logs, never shown. The message is never matched on, stored or written to `FailureLog`.

## A round, setup and leaving

What a device does with the API is [`app-data.md`](app-data.md) §9; in `:shared`, `SyncRunner` (a round, whose steps [`flows.md`](flows.md) follows), `SyncAccount` (setup's steps) and `LeasedSessionSync` (the gated check-in and check-out).

- **A round** pushes the outbox in pages and moves the anchor, pulls the log a page at a time and applies each page in one transaction, takes or releases the lease, then uploads a snapshot when a push reply asked for one. One round runs at a time; one asked for while another runs follows it once, and one asked for as it ends is never lost.
- **Setup** reads the account, then uploads this record as the account's first snapshot when the account holds none (past the snapshot cap, it pushes the record as entries instead), or downloads the account's record, previews it and merges it in one transaction. Each step is worked out from facts on every resume, never stored.
- **Leaving.** Before setup completes, Cancel revokes the token and keeps the record. Once set up there is no way to turn sync off. A `signed_out` refusal forgets the account and keeps a note of why, `account_deleted` when the device last saw a deletion due and that date has passed. **Delete sync account**, offered from sign-in on, asks for device unlock where the device has a screen lock, then asks the server for a deletion seven days out, which **Keep my account** cancels.

## Leases

The lease is how the server keeps one session open across all of an account's devices (`LeaseRules` in `:shared`).

- **Expiry.** The client sets `expires_at` to the session's own midnight, in the zone where it was checked in.
- **At check-in** the device takes the lease on the session's id before writing it. Another device's live lease refuses the check-in, naming it, unless this device's own record shows that session closed: then it takes the lease over with `If-Match` naming the held session.
- **No answer is not a refusal.** A check-in with the server out of reach goes ahead, and the device's first round that reaches the server takes the lease then. If two devices both check in that way, the merge closes the earlier session at the later one's start (a handover).
- **Check-out.** Only the device that checked in may check out while the server is out of reach. Any other device pushes its close first and writes it at that instant; a push whose answer is lost is sent again with the same entry id, which returns the seq already stored.
- **Release.** A round releases a lease whose session has closed here; `lease_changed` means it was already taken over, and counts as released.

## Pings

After a push, the server pings every other device of the account that has a push token, so a change made on one device reaches the others' planned reminders and widget before they are opened. The ping carries nothing: the device pulls as on any round. It is APNs only, sent by the server with no SDK in the app, and best effort: iOS rations background pushes, and nothing depends on one arriving.

**Android gets no ping.** It syncs when it comes to the foreground, after each write while sync is on, and before each habit reminder decides whether to ring, on its hourly reminder pass too (`GuardedNudges`, bounded to five seconds so it stays inside an allow-while-idle alarm's network window).

## Compaction

The log is compacted by snapshots: a push reply asks for one once enough entries have gathered, and the device uploads its record as of its position, in gzip parts of at most 2 MiB. A device that falls behind the retained log (`log_trimmed`) catches up from the latest snapshot, merging it into its record, never replacing it; a device whose anchor the server no longer holds (`log_diverged`, a server restored from backup) rejoins from the account's record.

## The network line, on Android

**The free app makes no network call; paid sync is the one network use. Protect that line.** `INTERNET` is declared for sync alone: `SyncRunner`, `LeasedSessionSync` and the setup flow reach the sync server (`docs/sync-api.md`), which every app build names (`SYNC_BASE_URL`), only after the user starts setup, and the record leaves only over https.

The manifest declares seven permissions, none for exact alarms. The merged release manifest adds four: `ACCESS_NETWORK_STATE` and `WAKE_LOCK` (`androidx.work`), `USE_FINGERPRINT` (`androidx.biometric`, dead at minSdk 31 but declared unconditionally) and the app-scoped `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` from `androidx.core`. Verify by grepping `android/build/outputs/logs/manifest-merger-release-report.txt` for `uses-permission` (not `strings` on the merged manifest, which also matches components' `android:permission`).

A dependency that sends anything itself (ML Kit's `transport-backend-cct`, for one) falsifies the listing and privacy policy: Play Billing brings that same datatransport, and `AndroidManifest.xml` removes its CCT backend so it has nowhere to send (`OpenSourceLibrariesTest` pins the removal).

**Play In-App Updates and Play Billing are the proprietary dependencies.** Billing is required for the sync purchase, and its terms and Play services parts are listed in `OpenSourceLibraries`.

In-App Updates is acceptable because it adds no permission: `app-update` 2.1.0, `core-common`, and gms `play-services-basement`/`-tasks` declare no permission, bind to the Play Store app over IPC (`BIND_UPDATE_SERVICE`), and merge in only the non-exported `PlayCoreDialogWrapperActivity` and the `com.google.android.gms.version` meta-data; the minified dex references no `java.net`/`javax.net`/OkHttp/Cronet/datatransport class. Re-verify all three (merger report, `aapt2 dump xmltree`, a dex grep) on any bump of it, and never take its `-ktx` artifact, which drags in old fragment and coroutines floors.

Play's docs say the check sends Google device metadata, app version and installed modules, so the listing and the privacy policy say the app's only outside question is whether Play has a newer version, never that no third-party code collects anything.

**That claim also needs emoji2's startup initializer removed** (`tools:node="remove"` in the manifest): Compose depends on `androidx.emoji2`, and its `EmojiCompatInitializer` otherwise asks Play services' font provider (`androidx.content.action.LOAD_EMOJI_FONT`) for an emoji font 500ms after every launch. Without it Compose sees `EmojiCompat.isConfigured()` false and draws emoji with the system font, so an emoji newer than the device's font is a blank box in a habit name. Don't swap in `emoji2-bundled` instead (9.7 MB).

**Spark brings four more entries that run or register unasked, all removed the same way**: FileKit's startup initializer and its `FileKitFileProvider` (Spark's file pickers, which the app never opens), Compose Resources' `AndroidContextProvider` (captures the context for `Res.*` reads; Spark's Android code reads fonts and icons through `R`, and the app must make no `Res.*` read, since without the provider one throws `MissingResourceException`), and FileKit's gms `ModuleDependencies` service (asks Play services to install the photo-picker backport). Lint reports the last two as `MissingClass` (one has no class anywhere, the other it fails to find in Compose Resources), so each carries a scoped `tools:ignore="MissingClass"`. With them gone, `merged-manifest-allowlist.txt` lists nothing of Spark's. On a Spark bump, re-run the dex grep and re-read Spark's `Res.` usages.

Any library can add the same kind of entry, with no permission and no networking class for the other greps to find, so **`:app:verifyMergedManifest`** (CI, and a dependency of `check`) compares every permission, component (with its `exported` value, guarding `permission` and a provider's `authorities` and `grantUriPermissions`, so a bump that exports or widens a listed component fails too), intent filter (actions, categories and data, so a deep link added to a listed activity fails), `<uses-feature>` with its `required`, meta-data, `<property>`, `<queries>` entry and startup initializer in the merged release manifest against `android/merged-manifest-allowlist.txt`, in both directions. A new entry fails the build naming it; read what it does (the merger report names its library), then list it with a comment on where it comes from, or remove it with `tools:node="remove"` if it reaches another app, a provider or the network, or runs unasked.

Outbound links all go through `ui/about/ExternalLinks` as implicit intents: browser for the privacy policy, `ACTION_SENDTO` + `mailto:` for feedback (mail apps only, unlike `ACTION_SEND`), Play for rating. Each returns `false` rather than throwing (catching `ActivityNotFoundException` and `SecurityException`) so callers fall back to the clipboard. Feedback is an email the user reads before sending, not a POST, because any network call means a new Data Safety declaration.
