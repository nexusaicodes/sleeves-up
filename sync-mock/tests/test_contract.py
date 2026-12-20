"""Drives the mock through two devices, as the apps would on the happy path: once over real HTTP on
the in-memory store, once through `routes.handle` on the DynamoDB store (moto)."""

from __future__ import annotations

import json
import threading
import urllib.error
import urllib.request
from urllib.parse import urlsplit

import boto3
import pytest
from moto import mock_aws

from sync_mock.dynamo import DynamoStore
from sync_mock.routes import Request, handle
from sync_mock.server import SyncMockServer
from sync_mock.store import MemoryStore

NOW = 1_800_000_000_000
DAY = 24 * 60 * 60 * 1000


class Client:
    """One device. [send] takes (method, path, body bytes, authorization) and returns (status, reply)."""

    def __init__(self, send, token: str | None = None):
        self.send = send
        self.token = token

    def call(self, method: str, path: str, body: dict | None = None) -> tuple[int, dict]:
        data = json.dumps(body).encode() if body is not None else None
        auth = f"Bearer {self.token}" if self.token else None
        return self.send(method, path, data, auth)

    def sign_in(self, email: str, device: str, **listed: str) -> dict:
        assert self.call("POST", "/v1/code", {"email": email}) == (200, {})
        status, reply = self.call(
            "POST", "/v1/sign-in", {"email": email, "code": "000000", "deviceId": device, **listed}
        )
        assert status == 200
        self.token = reply["token"]
        return reply


def http_sender(base: str):
    def send(method, path, data, auth):
        request = urllib.request.Request(base + path, data=data, method=method)
        request.add_header("Accept", "application/json")
        if data is not None:
            request.add_header("Content-Type", "application/json")
        if auth:
            request.add_header("Authorization", auth)
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                return response.status, json.loads(response.read())
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read())

    return send


def handle_sender(store, logs: list[str]):
    def send(method, path, data, auth):
        url = urlsplit(path)
        request = Request(method, url.path, url.query, auth, data)
        status, reply = handle(store, request, logs.append)
        return status, json.loads(json.dumps(reply))  # as a client would read it

    return send


def make_table():
    table = boto3.resource("dynamodb", region_name="ap-south-1").create_table(
        TableName="sync-mock",
        KeySchema=[{"AttributeName": "PK", "KeyType": "HASH"}, {"AttributeName": "SK", "KeyType": "RANGE"}],
        AttributeDefinitions=[
            {"AttributeName": "PK", "AttributeType": "S"},
            {"AttributeName": "SK", "AttributeType": "S"},
        ],
        BillingMode="PAY_PER_REQUEST",
    )
    table.wait_until_exists()
    return table


@pytest.fixture
def aws(monkeypatch):
    for name, value in {
        "AWS_ACCESS_KEY_ID": "testing",
        "AWS_SECRET_ACCESS_KEY": "testing",
        "AWS_SESSION_TOKEN": "testing",
        "AWS_DEFAULT_REGION": "ap-south-1",
    }.items():
        monkeypatch.setenv(name, value)
    with mock_aws():
        yield make_table()


class Mock:
    def __init__(self, send, clock: dict, logs: list[str]):
        self.send = send
        self.clock = clock
        self.logs = logs

    def device(self, token: str | None = None) -> Client:
        return Client(self.send, token)


@pytest.fixture(params=["memory-http", "dynamo"])
def mock(request):
    clock = {"now": NOW}
    logs: list[str] = []
    if request.param == "memory-http":
        store = MemoryStore(page_size=2, clock=lambda: clock["now"])
        server = SyncMockServer(("127.0.0.1", 0), store, log=logs.append)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        yield Mock(http_sender(f"http://127.0.0.1:{server.server_address[1]}"), clock, logs)
        server.shutdown()
        server.server_close()
    else:
        table = request.getfixturevalue("aws")
        store = DynamoStore(table, page_size=2, clock=lambda: clock["now"])
        yield Mock(handle_sender(store, logs), clock, logs)


def lease(session: str, holder: str, expires: int = NOW + DAY) -> dict:
    return {"sessionUuid": session, "holder": holder, "expiresAt": expires}


def test_two_devices_set_up_push_and_pull(mock):
    a, b = mock.device(), mock.device()

    first = a.sign_in("Me@Example.com", "device-a")
    assert first["entitled"] is True
    assert first["accountHasRecord"] is False
    assert first["accountId"] == first["accountId"].lower()

    seqs = [a.call("POST", "/v1/batches", {"record": f"batch {i}"})[1]["seq"] for i in range(3)]
    assert seqs == [1, 2, 3]

    joined = b.sign_in("me@example.com", "device-b")
    assert joined["accountId"] == first["accountId"]
    assert joined["accountHasRecord"] is True

    status, page = b.call("GET", "/v1/batches?after=0")
    assert status == 200
    assert [x["seq"] for x in page["batches"]] == [1, 2]
    assert page["more"] is True
    _, rest = b.call("GET", "/v1/batches?after=2")
    assert rest == {"batches": [{"seq": 3, "record": "batch 2"}], "more": False}
    _, exact = b.call("GET", "/v1/batches?after=1")
    assert [x["seq"] for x in exact["batches"]] == [2, 3] and exact["more"] is False

    assert a.call("GET", "/v1/entitlement") == (200, {"entitled": True})
    assert a.call("POST", "/v1/purchase", {"store": "play", "productId": "sync", "proof": "x"}) == (
        200,
        {"entitled": True},
    )


def test_lease_follows_the_grant_rule(mock):
    a, b = mock.device(), mock.device()
    a.sign_in("me@example.com", "device-a")
    b.sign_in("me@example.com", "device-b")

    assert a.call("POST", "/v1/lease", {"lease": lease("s1", "device-a"), "replacing": None})[1]["granted"]

    _, refused = b.call("POST", "/v1/lease", {"lease": lease("s2", "device-b")})
    assert refused == {"granted": False, "held": lease("s1", "device-a")}

    # The holder renews its own.
    assert a.call("POST", "/v1/lease", {"lease": lease("s1b", "device-a")})[1]["granted"]

    # A session the asker's record shows closed is replaced.
    assert b.call("POST", "/v1/lease", {"lease": lease("s2", "device-b"), "replacing": "s1b"})[1]["granted"]

    # An expired lease is replaced by anyone.
    mock.clock["now"] = NOW + DAY
    assert a.call("POST", "/v1/lease", {"lease": lease("s3", "device-a", NOW + 2 * DAY)})[1]["granted"]

    # Releasing another session is a no-op; releasing the held one frees it.
    assert b.call("DELETE", "/v1/lease/s2") == (200, {})
    _, still = b.call("POST", "/v1/lease", {"lease": lease("s4", "device-b", NOW + 2 * DAY)})
    assert still["granted"] is False
    assert a.call("DELETE", "/v1/lease/s3") == (200, {})
    assert b.call("POST", "/v1/lease", {"lease": lease("s4", "device-b", NOW + 2 * DAY)})[1]["granted"]


def test_push_logs_a_ping_for_other_devices_with_a_token(mock):
    a, b = mock.device(), mock.device()
    a.sign_in("me@example.com", "device-a")
    b.sign_in("me@example.com", "device-b")
    assert b.call("PUT", "/v1/push-token", {"platform": "apns", "token": "abcd"}) == (200, {})

    a.call("POST", "/v1/batches", {"record": "x"})
    assert any("would ping device-b" in line for line in mock.logs)

    mock.logs.clear()
    b.call("POST", "/v1/batches", {"record": "y"})
    assert not any("would ping" in line for line in mock.logs)


def test_sign_out_and_unknown_tokens_answer_signed_out(mock):
    a, b = mock.device(), mock.device()
    a.sign_in("me@example.com", "device-a")
    b.sign_in("me@example.com", "device-b")
    b.call("PUT", "/v1/push-token", {"platform": "apns", "token": "abcd"})

    assert b.call("POST", "/v1/sign-out") == (200, {})
    assert b.call("GET", "/v1/entitlement") == (401, {"error": "signed_out"})
    mock.logs.clear()
    a.call("POST", "/v1/batches", {"record": "x"})
    assert not any("would ping" in line for line in mock.logs)

    # A token the store never issued, as after a restart.
    assert mock.device("stale").call("GET", "/v1/batches?after=0") == (401, {"error": "signed_out"})
    assert mock.device().call("GET", "/v1/entitlement") == (401, {"error": "signed_out"})


def test_devices_list_every_signed_in_device_with_when_it_was_last_seen(mock):
    a, b = mock.device(), mock.device()
    a.sign_in("me@example.com", "device-a", name="Pixel 8", platform="android")
    mock.clock["now"] = NOW + 1_000
    b.sign_in("me@example.com", "device-b")

    # The asking call stamps its own device first.
    status, reply = a.call("GET", "/v1/devices")
    assert status == 200
    assert sorted(reply["devices"], key=lambda d: d["deviceId"]) == [
        {"deviceId": "device-a", "name": "Pixel 8", "platform": "android", "lastSeenAt": NOW + 1_000},
        {"deviceId": "device-b", "name": None, "platform": None, "lastSeenAt": NOW + 1_000},
    ]

    # Any authenticated call stamps the caller's device.
    mock.clock["now"] = NOW + 5_000
    b.call("GET", "/v1/entitlement")
    seen = {d["deviceId"]: d["lastSeenAt"] for d in a.call("GET", "/v1/devices")[1]["devices"]}
    assert seen == {"device-a": NOW + 5_000, "device-b": NOW + 5_000}

    # A device that signs out leaves the list.
    b.call("POST", "/v1/sign-out")
    assert [d["deviceId"] for d in a.call("GET", "/v1/devices")[1]["devices"]] == ["device-a"]


def test_outside_the_happy_path(mock):
    a = mock.device()
    a.sign_in("me@example.com", "device-a")
    assert a.call("GET", "/v1/nothing") == (404, {"error": "not_found"})
    assert a.call("POST", "/v1/batches", {"nope": 1}) == (400, {"error": "mock_bad_request"})
    assert a.call("POST", "/v1/lease", {"lease": {"sessionUuid": "s", "holder": "h", "expiresAt": True}}) == (
        400,
        {"error": "mock_bad_request"},
    )
    assert a.call("GET", "/v1/batches?after=x") == (400, {"error": "mock_bad_request"})


# DynamoDB only: expiry, writes that race, and the Lambda event.


def test_an_account_expires_whole_after_seven_days(aws):
    clock = {"now": NOW}
    store = DynamoStore(aws, page_size=2, clock=lambda: clock["now"])
    logs: list[str] = []
    a = Client(handle_sender(store, logs))
    first = a.sign_in("me@example.com", "device-a")
    a.call("POST", "/v1/batches", {"record": "x"})

    clock["now"] = NOW + 7 * DAY - 1000
    assert a.call("GET", "/v1/entitlement") == (200, {"entitled": True})

    clock["now"] = NOW + 7 * DAY
    assert a.call("GET", "/v1/entitlement") == (401, {"error": "signed_out"})

    again = Client(handle_sender(store, logs)).sign_in("me@example.com", "device-a")
    assert again["accountId"] != first["accountId"]
    assert again["accountHasRecord"] is False


def test_racing_pushes_get_consecutive_seqs(aws):
    store = DynamoStore(aws, clock=lambda: NOW)
    rival = DynamoStore(aws, clock=lambda: NOW)
    signed = store.sign_in("me@example.com", "device-a")
    caller = store.caller(signed.token)

    # The rival pushes between this store's read of seq and its transaction, once.
    read = store._meta
    raced = []

    def meta_then_rival(c):
        meta = read(c)
        if not raced:
            raced.append(rival.push(rival.caller(signed.token), "rival")[0])
        return meta

    store._meta = meta_then_rival
    seq, _ = store.push(caller, "mine")
    assert (raced, seq) == ([1], 2)
    batches, more = store.pull(caller, 0)
    assert [(b["seq"], b["record"]) for b in batches] == [(1, "rival"), (2, "mine")]
    assert more is False


def test_racing_lease_rereads_and_refuses(aws):
    store = DynamoStore(aws, clock=lambda: NOW)
    rival = DynamoStore(aws, clock=lambda: NOW)
    signed = store.sign_in("me@example.com", "device-a")
    caller = store.caller(signed.token)

    # Both read an empty lease; the rival writes first, so this store's write fails and its
    # re-read sees the rival's lease.
    read = store._meta

    def meta_then_rival(c):
        meta = read(c)
        if "lease" not in meta and rival._meta(c).get("lease") is None:
            assert rival.acquire_lease(c, lease("s-rival", "device-b"), None).granted
        return meta

    store._meta = meta_then_rival
    answer = store.acquire_lease(caller, lease("s-mine", "device-a"), None)
    assert answer.granted is False
    assert answer.held == lease("s-rival", "device-b")


def test_lambda_handler_reads_a_v2_event(aws, monkeypatch, capsys):
    import base64

    from sync_mock import aws as lambda_module

    monkeypatch.setenv("TABLE_NAME", "sync-mock")
    monkeypatch.setattr(lambda_module, "_store", None)

    def event(method, path, body=None, token=None, query="", b64=False):
        raw = json.dumps(body) if body is not None else None
        if raw is not None and b64:
            raw = base64.b64encode(raw.encode()).decode()
        return {
            "version": "2.0",
            "rawPath": path,
            "rawQueryString": query,
            "headers": {"authorization": f"Bearer {token}"} if token else {},
            "requestContext": {"http": {"method": method, "path": path}},
            "body": raw,
            "isBase64Encoded": b64,
        }

    signed = lambda_module.handler(
        event("POST", "/v1/sign-in", {"email": "a@b.c", "code": "1", "deviceId": "d"}, b64=True), None
    )
    assert signed["statusCode"] == 200
    assert signed["headers"]["content-type"] == "application/json"
    token = json.loads(signed["body"])["token"]

    pushed = lambda_module.handler(event("POST", "/v1/batches", {"record": "x"}, token), None)
    assert json.loads(pushed["body"]) == {"seq": 1}
    pulled = lambda_module.handler(event("GET", "/v1/batches", token=token, query="after=0"), None)
    assert json.loads(pulled["body"]) == {"batches": [{"seq": 1, "record": "x"}], "more": False}

    unauthed = lambda_module.handler(event("GET", "/v1/entitlement"), None)
    assert (unauthed["statusCode"], json.loads(unauthed["body"])) == (401, {"error": "signed_out"})

    broken = lambda_module.handler(
        {**event("POST", "/v1/code"), "body": "%%%", "isBase64Encoded": True}, None
    )
    assert broken["statusCode"] == 400
    assert "GET    /v1/batches?after=0" in capsys.readouterr().out
