# sync-mock

The happy path of the sync server contract ([`docs/sync-api.md`](../docs/sync-api.md)), served on the
local network so real Android and iOS devices can set up sync, join one account, push and pull
batches, and share the lease on the one open session. It is a test tool, never a server to ship:
standard library only, plain HTTP, state in memory.

## Run it

```bash
uv run --project sync-mock sync-mock            # binds every interface, port 8787
uv run --project sync-mock sync-mock --verbose  # also logs request and reply bodies
```

Flags: `--host` (default `0.0.0.0`), `--port` (default `8787`), `--page-size` (batches per
`GET /v1/batches` page, default 50), `--verbose`. On first run macOS asks whether Python may accept
incoming connections: allow it, or the phones cannot reach it.

The startup banner prints the Mac's LAN address and the build lines for both apps. The phones must be
on the same network as the Mac.

## Point the apps at it

Only **debug** builds can reach it, since it serves no TLS:

- **Android:** `android/src/debug/` adds a network security config that permits cleartext.
  ```bash
  ./gradlew :app:installDebug -PSYNC_BASE_URL=http://<mac-ip>:8787 \
    -Dorg.gradle.java.installations.paths="$JBR"
  ```
- **iOS:** the Debug configuration gets `NSAllowsLocalNetworking` (ATS refuses a bare IP from
  iOS 17 without it) and a local-network usage string. Both are set in `ios/project.yml`.
  ```bash
  xcodebuild -project ios/SleevesUp.xcodeproj -scheme SleevesUp -configuration Debug \
    -destination 'id=<xcode-device-id>' SYNC_BASE_URL=http://<mac-ip>:8787 build
  ```
  The first sync shows iOS's local network prompt; allow it.

Release builds of both apps refuse plain HTTP, so they cannot reach the mock.

## What it does

| Route | Answer |
|---|---|
| `POST /v1/code` | Logs the email; any 6-digit code will do |
| `POST /v1/sign-in` | Any code signs in, creating the account on first use. Every account is entitled, so setup skips the purchase step |
| `POST /v1/purchase`, `GET /v1/entitlement` | `{entitled: true}` |
| `GET /v1/batches?after=N` | Batches after `N`, oldest first, a page at a time with `more` |
| `POST /v1/batches` | Stores the sealed batch unread, returns its `seq`, and logs `would ping` for the account's other devices that have a push token |
| `POST /v1/lease` | The contract's grant rule in full, so a second device's check-in is refused while the first holds the session |
| `DELETE /v1/lease/{uuid}` | Releases the lease if it names that session |
| `PUT /v1/push-token` | Stores the device's APNs token |
| `POST /v1/sign-out` | Revokes the token and drops the device's push token |

A token the mock never issued is answered `401 signed_out`, which makes the app forget the account.
Because state lives in memory, that is what happens to every device after a restart: each runs setup
again, the first one creating a new recovery key.

It leaves out everything off the happy path: no code email, no rate limit, no expired or wrong code,
no store verification, no APNs. An unknown route answers `404 not_found`, and a body the apps would
never send answers `400 mock_bad_request`; both log a line starting with `!!`.

## A walkthrough on two devices

1. **Device A** sets up sync: email, any code, then a new recovery key.
2. **Device B** signs in to the same email, types A's recovery key and confirms the merge preview.
3. **Check in on A.** The log shows `lease granted`.
4. **Check in on B.** The app refuses and asks you to check out on the other device; the log shows
   `lease refused`.
5. **Check out on A.** The close is pushed and the log shows `lease released`.
6. **Open B.** The session is there, and B can check in now.
7. On an iPhone, the log shows `push token stored`, and pushes from the other device log
   `would ping`.

## Tests

```bash
uv run --project sync-mock pytest
uv run --project sync-mock ruff check
uv run --project sync-mock ruff format --check
```

`tests/test_contract.py` drives the server over HTTP through two devices: setup, paging, every lease
rule, the ping log and sign-out.
