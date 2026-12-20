"""The endpoints of docs/sync-api.md, happy path only, as one function both front ends call.

Every sign-in is entitled, so the apps' setup skips the purchase step. Any code is accepted. The
lease keeps the spec's full grant rule, since refusing a second open session is normal behaviour,
not a failure. The one modelled refusal is `signed_out`, for a token that is unknown, signed out or
past its account's expiry: that answer is what sends each device back through setup. Anything else
outside the happy path gets a `mock_…` or `not_found` error and a loud log line.
"""

from __future__ import annotations

import json
import re
import time
from collections.abc import Callable
from dataclasses import dataclass
from urllib.parse import parse_qs

from .store import Store

MAX_BODY_BYTES = 256 * 1024
LEASE_PATH = re.compile(r"^/v1/lease/([^/]+)$")
AUTHED_PATHS = frozenset(
    {
        "/v1/purchase",
        "/v1/entitlement",
        "/v1/batches",
        "/v1/lease",
        "/v1/push-token",
        "/v1/devices",
        "/v1/sign-out",
    }
)


class BadRequest(Exception):
    """A body or query the happy path never sends."""


@dataclass(frozen=True)
class Request:
    """One call as the front end received it. `problem` is a transport fault the front end found
    (a chunked body, a Content-Length that is not a number), answered as a bad request."""

    method: str
    path: str
    query: str = ""
    authorization: str | None = None
    body: bytes | None = None
    problem: str | None = None

    @property
    def target(self) -> str:
        return f"{self.path}?{self.query}" if self.query else self.path


def handle(
    store: Store, request: Request, log: Callable[[str], None] = print, verbose: bool = False
) -> tuple[int, dict]:
    """The status and JSON reply for [request]; logs one line for it, and its bodies when [verbose]."""
    call = _Call(store, request, log)
    try:
        if request.problem:
            raise BadRequest(request.problem)
        status, reply = call.route(_parse_body(request.body, call))
    except BadRequest as e:
        log(f"!! {request.method} {request.target}: bad request ({e}); the apps never send this")
        status, reply = 400, {"error": "mock_bad_request"}
    stamp = time.strftime("%H:%M:%S")
    log(f"{stamp} {request.method:6} {request.target} device={call.device} -> {status}")
    if verbose:
        if call.body is not None:
            log(f"         request  {json.dumps(_shorten(call.body))}")
        log(f"         reply    {json.dumps(_shorten(reply))}")
    return status, reply


def _parse_body(raw: bytes | None, call: _Call) -> dict | None:
    if not raw:
        return None
    if len(raw) > MAX_BODY_BYTES:
        raise BadRequest(f"{len(raw)} bytes, over the {MAX_BODY_BYTES}-byte limit")
    try:
        parsed = json.loads(raw)
    except (ValueError, UnicodeDecodeError) as e:
        raise BadRequest("body is not JSON") from e
    if not isinstance(parsed, dict):
        raise BadRequest("body is not a JSON object")
    call.body = parsed
    return parsed


def _shorten(value):
    """[value] with every `record` cut short, for logging; a record is never printed whole."""
    if isinstance(value, dict):
        return {
            k: (v[:16] + "…" if k == "record" and isinstance(v, str) else _shorten(v))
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


def _optional(body: dict, name: str) -> str | None:
    value = body.get(name)
    if value is not None and not isinstance(value, str):
        raise BadRequest(f"{name} not str")
    return value


class _Call:
    def __init__(self, store: Store, request: Request, log: Callable[[str], None]):
        self.store = store
        self.request = request
        self.log = log
        self.device = "-"
        self.body: dict | None = None

    def route(self, body: dict | None) -> tuple[int, dict]:
        store, log = self.store, self.log
        method, path = self.request.method, self.request.path

        if method == "POST" and path == "/v1/code":
            email = _field(body or {}, "email", str)
            log(f"   code for {email}: any 6 digits will do")
            return 200, {}

        if method == "POST" and path == "/v1/sign-in":
            body = body or {}
            email, device_id = _field(body, "email", str), _field(body, "deviceId", str)
            _field(body, "code", str)
            name, platform = _optional(body, "name"), _optional(body, "platform")
            signed = store.sign_in(email, device_id, name, platform)
            self.device = device_id[:8]
            log(f"   signed in {signed.email} on device {device_id} (account {signed.account_id})")
            return 200, {
                "token": signed.token,
                "accountId": signed.account_id,
                "entitled": True,
                "accountHasRecord": signed.has_record,
            }

        if path not in AUTHED_PATHS and not LEASE_PATH.match(path):
            log(f"!! {method} {path}: no such route")
            return 404, {"error": "not_found"}

        auth = self.request.authorization or ""
        token = auth.removeprefix("Bearer ").strip() if auth.startswith("Bearer ") else None
        caller = store.caller(token)
        if caller is None:
            return 401, {"error": "signed_out"}
        self.device = caller.device_id[:8]
        store.seen(caller)

        if method == "POST" and path == "/v1/purchase":
            return 200, {"entitled": True}

        if method == "GET" and path == "/v1/entitlement":
            return 200, {"entitled": True}

        if method == "GET" and path == "/v1/batches":
            try:
                after = int(parse_qs(self.request.query).get("after", ["0"])[0])
            except ValueError as e:
                raise BadRequest("after is not a number") from e
            batches, more = store.pull(caller, after)
            return 200, {"batches": batches, "more": more}

        if method == "POST" and path == "/v1/batches":
            seq, others = store.push(caller, _field(body or {}, "record", str))
            log(f"   batch seq {seq} stored")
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
            answer = store.acquire_lease(caller, lease, replacing)
            if answer.granted:
                expires = time.strftime("%Y-%m-%d %H:%M", time.gmtime(lease["expiresAt"] / 1000))
                log(
                    f"   lease granted: session {lease['sessionUuid']} to {lease['holder']}"
                    f" until {expires} UTC"
                )
                return 200, {"granted": True, "held": None}
            log(f"   lease refused: {answer.held['holder']} holds session {answer.held['sessionUuid']}")
            return 200, {"granted": False, "held": answer.held}

        if method == "DELETE" and (match := LEASE_PATH.match(path)):
            session = match.group(1)
            if store.release_lease(caller, session):
                log(f"   lease released: session {session}")
            return 200, {}

        if method == "PUT" and path == "/v1/push-token":
            body = body or {}
            _field(body, "platform", str)
            store.set_push_token(caller, _field(body, "token", str))
            log(f"   push token stored for {caller.device_id}")
            return 200, {}

        if method == "GET" and path == "/v1/devices":
            return 200, {"devices": store.devices(caller)}

        if method == "POST" and path == "/v1/sign-out":
            store.sign_out(caller)
            log(f"   signed out device {caller.device_id}")
            return 200, {}

        log(f"!! {method} {path}: method not served on this route")
        return 404, {"error": "not_found"}
