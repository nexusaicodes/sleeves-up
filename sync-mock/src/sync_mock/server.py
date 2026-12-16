"""The endpoints of docs/sync-api.md over the standard library's threading HTTP server, happy path only.

Every sign-in is entitled, so the apps' setup skips the purchase step. Any code is accepted. The
lease keeps the spec's full grant rule, since refusing a second open session is normal behaviour,
not a failure. The one modelled refusal is `signed_out`, for a token this process never issued:
state lives in memory, so after a restart that answer is what sends each device back through setup.
Anything else outside the happy path gets a `mock_…` or `not_found` error and a loud log line.
"""

from __future__ import annotations

import json
import re
import time
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from .store import Caller, Store

MAX_BODY_BYTES = 256 * 1024
LEASE_PATH = re.compile(r"^/v1/lease/([^/]+)$")


class BadRequest(Exception):
    """A body or query the happy path never sends."""


class SyncMockServer(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, address, store: Store, log: Callable[[str], None] = print, verbose: bool = False):
        super().__init__(address, Handler)
        self.store = store
        self.log = log
        self.verbose = verbose


def _shorten(value):
    """[value] with every `sealed` cut short, for logging; ciphertext is never printed whole."""
    if isinstance(value, dict):
        return {
            k: (v[:16] + "…" if k == "sealed" and isinstance(v, str) else _shorten(v))
            for k, v in value.items()
        }
    if isinstance(value, list):
        return [_shorten(v) for v in value]
    return value


def _field(body: dict, name: str, kind: type):
    value = body.get(name)
    # bool is an int in Python; a lease's expiresAt must be a real number of milliseconds.
    if not isinstance(value, kind) or (kind is int and isinstance(value, bool)):
        raise BadRequest(f"{name} missing or not {kind.__name__}")
    return value


class Handler(BaseHTTPRequestHandler):
    server: SyncMockServer
    server_version = "sync-mock/1.0"

    def do_GET(self):
        self._dispatch("GET")

    def do_POST(self):
        self._dispatch("POST")

    def do_PUT(self):
        self._dispatch("PUT")

    def do_DELETE(self):
        self._dispatch("DELETE")

    # The standard per-request line goes to stderr; _reply logs its own.
    def log_message(self, format, *args):
        pass

    def _dispatch(self, method: str) -> None:
        self._device = "-"
        self._request_body = None
        url = urlsplit(self.path)
        try:
            body = self._read_body()
            status, reply = self._route(method, url.path, parse_qs(url.query), body)
        except BadRequest as e:
            self.server.log(f"!! {method} {self.path}: bad request ({e}); the apps never send this")
            status, reply = 400, {"error": "mock_bad_request"}
        self._reply(method, status, reply)

    def _read_body(self) -> dict | None:
        if self.headers.get("Transfer-Encoding"):
            raise BadRequest("chunked body")
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError as e:
            raise BadRequest("Content-Length is not a number") from e
        if length > MAX_BODY_BYTES:
            raise BadRequest(f"{length} bytes, over the {MAX_BODY_BYTES}-byte limit")
        if length == 0:
            return None
        try:
            parsed = json.loads(self.rfile.read(length))
        except (ValueError, UnicodeDecodeError) as e:
            raise BadRequest("body is not JSON") from e
        if not isinstance(parsed, dict):
            raise BadRequest("body is not a JSON object")
        self._request_body = parsed
        return parsed

    def _caller(self) -> Caller | None:
        auth = self.headers.get("Authorization", "")
        token = auth.removeprefix("Bearer ").strip() if auth.startswith("Bearer ") else None
        caller = self.server.store.caller(token)
        if caller is not None:
            self._device = caller.device_id[:8]
        return caller

    def _route(self, method: str, path: str, query: dict, body: dict | None) -> tuple[int, dict]:
        store = self.server.store
        log = self.server.log

        if method == "POST" and path == "/v1/code":
            email = _field(body or {}, "email", str)
            log(f"   code for {email}: any 6 digits will do")
            return 200, {}

        if method == "POST" and path == "/v1/sign-in":
            body = body or {}
            email, device_id = _field(body, "email", str), _field(body, "deviceId", str)
            _field(body, "code", str)
            token, account, has_record = store.sign_in(email, device_id)
            self._device = device_id[:8]
            log(f"   signed in {account.email} on device {device_id} (account {account.account_id})")
            return 200, {
                "token": token,
                "accountId": account.account_id,
                "entitled": True,
                "accountHasRecord": has_record,
            }

        known = path in {
            "/v1/purchase",
            "/v1/entitlement",
            "/v1/batches",
            "/v1/lease",
            "/v1/push-token",
            "/v1/sign-out",
        }
        if not known and not LEASE_PATH.match(path):
            log(f"!! {method} {path}: no such route")
            return 404, {"error": "not_found"}

        caller = self._caller()
        if caller is None:
            return 401, {"error": "signed_out"}
        account = caller.account

        if method == "POST" and path == "/v1/purchase":
            return 200, {"entitled": True}

        if method == "GET" and path == "/v1/entitlement":
            return 200, {"entitled": True}

        if method == "GET" and path == "/v1/batches":
            try:
                after = int(query.get("after", ["0"])[0])
            except ValueError as e:
                raise BadRequest("after is not a number") from e
            batches, more = store.pull(account, after)
            return 200, {"batches": batches, "more": more}

        if method == "POST" and path == "/v1/batches":
            seq, others = store.push(caller, _field(body or {}, "sealed", str))
            log(f"   batch seq {seq} stored ({len(account.batches)} in all)")
            for device in others:
                log(f"   would ping {device} (APNs is not sent by the mock)")
            return 200, {"seq": seq}

        if method == "POST" and path == "/v1/lease":
            body = body or {}
            raw = body.get("lease")
            if not isinstance(raw, dict):
                raise BadRequest("lease missing")
            lease = {
                "sessionUuid": _field(raw, "sessionUuid", str),
                "holder": _field(raw, "holder", str),
                "expiresAt": _field(raw, "expiresAt", int),
            }
            replacing = body.get("replacing")
            if replacing is not None and not isinstance(replacing, str):
                raise BadRequest("replacing is not a string")
            answer = store.acquire_lease(account, lease, replacing)
            if answer.granted:
                expires = time.strftime("%Y-%m-%d %H:%M", time.localtime(lease["expiresAt"] / 1000))
                log(f"   lease granted: session {lease['sessionUuid']} to {lease['holder']} until {expires}")
                return 200, {"granted": True, "held": None}
            log(f"   lease refused: {answer.held['holder']} holds session {answer.held['sessionUuid']}")
            return 200, {"granted": False, "held": answer.held}

        if method == "DELETE" and (match := LEASE_PATH.match(path)):
            session = match.group(1)
            if store.release_lease(account, session):
                log(f"   lease released: session {session}")
            return 200, {}

        if method == "PUT" and path == "/v1/push-token":
            body = body or {}
            _field(body, "platform", str)
            store.set_push_token(caller, _field(body, "token", str))
            log(f"   push token stored for {caller.device_id}")
            return 200, {}

        if method == "POST" and path == "/v1/sign-out":
            store.sign_out(caller)
            log(f"   signed out device {caller.device_id}")
            return 200, {}

        log(f"!! {method} {path}: method not served on this route")
        return 404, {"error": "not_found"}

    def _reply(self, method: str, status: int, reply: dict) -> None:
        data = json.dumps(reply).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
        stamp = time.strftime("%H:%M:%S")
        self.server.log(f"{stamp} {method:6} {self.path} device={self._device} -> {status}")
        if self.server.verbose:
            if self._request_body is not None:
                self.server.log(f"         request  {json.dumps(_shorten(self._request_body))}")
            self.server.log(f"         reply    {json.dumps(_shorten(reply))}")
