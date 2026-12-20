# sync-mock

The happy path of the sync server contract ([`docs/sync-api.md`](../docs/sync-api.md)), deployed to
AWS so real Android and iOS devices can set up sync, join one account, push and pull batches, and
share the lease on the one open session, over https and from any network. It is a test tool, never a
server to ship.

It runs as an API Gateway HTTP API in front of one Lambda (Python 3.13) over one DynamoDB table,
deployed with AWS SAM to `ap-south-1`. The same routes also run in memory on the Mac, for the tests
and for curl.

## Deploy it

Needs the AWS CLI signed in to the account, and the SAM CLI. From `sync-mock/`:

```bash
sam build && sam deploy      # shows the change set and asks before applying it
sam logs --stack-name sync-mock --tail   # every request, as it arrives
sam delete                   # removes the stack: API, function, table and logs
```

`sam deploy` prints the output `ApiUrl` (`https://<id>.execute-api.ap-south-1.amazonaws.com`). It
stays the same across redeploys until the stack is deleted. To read it again:

```bash
aws cloudformation describe-stacks --stack-name sync-mock --region ap-south-1 \
  --query "Stacks[0].Outputs[?OutputKey=='ApiUrl'].OutputValue" --output text
```

Setting the function's `VERBOSE` variable to `1` (in `template.yaml`) logs request and reply bodies
too, with every `record` cut short.

## Point the apps at it

Both apps take the URL at build time (`docs/build-and-ci.md`). Any build, debug or release, can reach
it, since it is https:

```bash
./gradlew :app:installDebug -PSYNC_BASE_URL=<ApiUrl> -Dorg.gradle.java.installations.paths="$JBR"
ios/Config/write-sync-config.sh <ApiUrl>
xcodebuild -project ios/SleevesUp.xcodeproj -scheme SleevesUp -configuration Debug \
  -destination 'id=<xcode-device-id>' build
```

## What it does

| Route | Answer |
|---|---|
| `POST /v1/code` | Logs the email; any 6-digit code will do |
| `POST /v1/sign-in` | Any code signs in, creating the account on first use. Every account is entitled, so setup skips the purchase step |
| `POST /v1/purchase`, `GET /v1/entitlement` | `{entitled: true}` |
| `GET /v1/batches?after=N` | Batches after `N`, oldest first, a page of 50 at a time with `more` |
| `POST /v1/batches` | Stores the batch's `record` as sent, returns its `seq`, and logs `would ping` for the account's other devices that have a push token |
| `POST /v1/lease` | The contract's grant rule in full, so a second device's check-in is refused while the first holds the session |
| `DELETE /v1/lease/{uuid}` | Releases the lease if it names that session |
| `PUT /v1/push-token` | Stores the device's APNs token |
| `GET /v1/devices` | The account's signed-in devices, with the name and platform each signed in with; every authenticated call stamps its device's `lastSeenAt` |
| `POST /v1/sign-out` | Revokes the token, drops the device's push token and takes it off the device list |

A new email starts a new account. **Every account expires 7 days after it is created**, all of it at
once: its devices are then answered `401 signed_out`, which makes each app forget the account, and the
same email signs up afresh under a new account id. DynamoDB's TTL deletes
the expired items some time later; the mock never reads them again either way.

It leaves out everything off the happy path: no code email, no expired or wrong code, no store
verification, no APNs. An unknown route answers `404 not_found`, and a body the apps would never send
answers `400 mock_bad_request`; both log a line starting with `!!`.

## Cost and limits

- **API Gateway** throttles the whole API to 10 requests a second, with bursts of 20: far above two
  phones syncing, far below a bill. HTTP API calls cost about $1 a million once the account's
  12-month free tier is over.
- **Lambda** (256 MB, arm64, 10 s timeout) stays inside the always-free million requests a month.
- **DynamoDB** is provisioned at 5 read and 5 write units, inside the always-free 25 and 25, which
  are shared by every table in the account. On-demand has no free tier, so it is not used.
- **Logs** are kept 7 days.

## A walkthrough on two devices

1. **Device A** sets up sync: email and any code.
2. **Device B** signs in to the same email with any code and confirms the merge preview.
3. **Check in on A.** The log shows `lease granted`.
4. **Check in on B.** The app refuses and asks you to check out on the other device; the log shows
   `lease refused`.
5. **Check out on A.** The close is pushed and the log shows `lease released`.
6. **Open B.** The session is there, and B can check in now.
7. On an iPhone, the log shows `push token stored`, and pushes from the other device log
   `would ping`.

## On the Mac

```bash
uv run --project sync-mock sync-mock            # in memory, at http://127.0.0.1:8787
uv run --project sync-mock sync-mock --verbose  # also logs request and reply bodies
```

Flags: `--host` (default `127.0.0.1`), `--port` (default `8787`), `--page-size` (batches per
`GET /v1/batches` page, default 50), `--verbose`. Nothing expires; a restart forgets every account.
It is plain HTTP, which neither app accepts, so it is for curl and quick checks only.

## Code and tests

- `routes.py`: every route, as one function both front ends call.
- `store.py`: what a store answers, the lease grant rule, and the in-memory store.
- `dynamo.py`: the DynamoDB store, its table layout, expiry, and the conditional writes that keep
  side-by-side requests from losing a batch or a lease.
- `aws.py`: the Lambda handler. `server.py` and `__main__.py`: the local server.

```bash
uv run --project sync-mock pytest
uv run --project sync-mock ruff check
uv run --project sync-mock ruff format --check
```

`tests/test_contract.py` drives two devices through setup, paging, every lease rule, the ping log, the
device list and sign-out, once over HTTP on the in-memory store and once on the DynamoDB store (moto, no AWS account).
For DynamoDB alone it also tests expiry, a push and a lease that race another write, and the
Lambda event.
