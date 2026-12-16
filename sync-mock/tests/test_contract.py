"""Drives the mock over real HTTP through two devices, as the apps would on the happy path."""

from __future__ import annotations

import json
import threading
import urllib.error
import urllib.request

import pytest

from sync_mock.server import SyncMockServer
from sync_mock.store import Store

NOW = 1_800_000_000_000
DAY = 24 * 60 * 60 * 1000


class Client:
    def __init__(self, base: str, token: str | None = None):
        self.base = base
        self.token = token

    def call(self, method: str, path: str, body: dict | None = None) -> tuple[int, dict]:
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(self.base + path, data=data, method=method)
        request.add_header("Accept", "application/json")
        if data is not None:
            request.add_header("Content-Type", "application/json")
        if self.token:
            request.add_header("Authorization", f"Bearer {self.token}")
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                return response.status, json.loads(response.read())
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read())

    def sign_in(self, email: str, device: str) -> dict:
        assert self.call("POST", "/v1/code", {"email": email}) == (200, {})
        status, reply = self.call(
            "POST", "/v1/sign-in", {"email": email, "code": "000000", "deviceId": device}
        )
        assert status == 200
        self.token = reply["token"]
        return reply


@pytest.fixture
def mock():
    clock = {"now": NOW}
    logs: list[str] = []
    store = Store(page_size=2, clock=lambda: clock["now"])
    server = SyncMockServer(("127.0.0.1", 0), store, log=logs.append)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    base = f"http://127.0.0.1:{server.server_address[1]}"
    yield base, clock, logs
    server.shutdown()
    server.server_close()


def lease(session: str, holder: str, expires: int = NOW + DAY) -> dict:
    return {"sessionUuid": session, "holder": holder, "expiresAt": expires}


def test_two_devices_set_up_push_and_pull(mock):
    base, _, _ = mock
    a, b = Client(base), Client(base)

    first = a.sign_in("Me@Example.com", "device-a")
    assert first["entitled"] is True
    assert first["accountHasRecord"] is False
    assert first["accountId"] == first["accountId"].lower()

    seqs = [a.call("POST", "/v1/batches", {"sealed": f"YmF0Y2g{i}"})[1]["seq"] for i in range(3)]
    assert seqs == [1, 2, 3]

    joined = b.sign_in("me@example.com", "device-b")
    assert joined["accountId"] == first["accountId"]
    assert joined["accountHasRecord"] is True

    status, page = b.call("GET", "/v1/batches?after=0")
    assert status == 200
    assert [x["seq"] for x in page["batches"]] == [1, 2]
    assert page["more"] is True
    _, rest = b.call("GET", "/v1/batches?after=2")
    assert rest == {"batches": [{"seq": 3, "sealed": "YmF0Y2g2"}], "more": False}

    assert a.call("GET", "/v1/entitlement") == (200, {"entitled": True})
    assert a.call("POST", "/v1/purchase", {"store": "play", "productId": "sync", "proof": "x"}) == (
        200,
        {"entitled": True},
    )


def test_lease_follows_the_grant_rule(mock):
    base, clock, _ = mock
    a, b = Client(base), Client(base)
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
    clock["now"] = NOW + DAY
    assert a.call("POST", "/v1/lease", {"lease": lease("s3", "device-a", NOW + 2 * DAY)})[1]["granted"]

    # Releasing another session is a no-op; releasing the held one frees it.
    assert b.call("DELETE", "/v1/lease/s2") == (200, {})
    _, still = b.call("POST", "/v1/lease", {"lease": lease("s4", "device-b", NOW + 2 * DAY)})
    assert still["granted"] is False
    assert a.call("DELETE", "/v1/lease/s3") == (200, {})
    assert b.call("POST", "/v1/lease", {"lease": lease("s4", "device-b", NOW + 2 * DAY)})[1]["granted"]


def test_push_logs_a_ping_for_other_devices_with_a_token(mock):
    base, _, logs = mock
    a, b = Client(base), Client(base)
    a.sign_in("me@example.com", "device-a")
    b.sign_in("me@example.com", "device-b")
    assert b.call("PUT", "/v1/push-token", {"platform": "apns", "token": "abcd"}) == (200, {})

    a.call("POST", "/v1/batches", {"sealed": "eA=="})
    assert any("would ping device-b" in line for line in logs)

    logs.clear()
    b.call("POST", "/v1/batches", {"sealed": "eQ=="})
    assert not any("would ping" in line for line in logs)


def test_sign_out_and_unknown_tokens_answer_signed_out(mock):
    base, _, logs = mock
    a, b = Client(base), Client(base)
    a.sign_in("me@example.com", "device-a")
    b.sign_in("me@example.com", "device-b")
    b.call("PUT", "/v1/push-token", {"platform": "apns", "token": "abcd"})

    assert b.call("POST", "/v1/sign-out") == (200, {})
    assert b.call("GET", "/v1/entitlement") == (401, {"error": "signed_out"})
    logs.clear()
    a.call("POST", "/v1/batches", {"sealed": "eA=="})
    assert not any("would ping" in line for line in logs)

    # A token this process never issued, as after a restart.
    assert Client(base, "stale").call("GET", "/v1/batches?after=0") == (401, {"error": "signed_out"})
    assert Client(base).call("GET", "/v1/entitlement") == (401, {"error": "signed_out"})


def test_outside_the_happy_path(mock):
    base, _, _ = mock
    a = Client(base)
    a.sign_in("me@example.com", "device-a")
    assert a.call("GET", "/v1/nothing") == (404, {"error": "not_found"})
    assert a.call("POST", "/v1/batches", {"nope": 1}) == (400, {"error": "mock_bad_request"})
    assert a.call("POST", "/v1/lease", {"lease": {"sessionUuid": "s", "holder": "h", "expiresAt": True}}) == (
        400,
        {"error": "mock_bad_request"},
    )
