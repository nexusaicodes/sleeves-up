"""The mock's state: what both stores answer, the lease grant rule, and the in-memory store.

A batch's `record` is stored as the text the client sent and is never interpreted: like the real
server, the mock keeps it without reading it. `MemoryStore` backs the local server (tests, curl on the Mac);
`dynamo.DynamoStore` backs the deployed one. Both answer through the same methods, so `routes`
never knows which it holds.
"""

from __future__ import annotations

import secrets
import threading
import time
import uuid
from dataclasses import dataclass, field
from typing import Protocol


def now_ms() -> int:
    return time.time_ns() // 1_000_000


@dataclass(frozen=True)
class SignIn:
    token: str
    account_id: str
    email: str
    has_record: bool


@dataclass(frozen=True)
class Caller:
    """Who holds a token. `expires` is the account's expiry in epoch seconds, 0 for never."""

    account_id: str
    email: str
    device_id: str
    token: str
    expires: int = 0


@dataclass(frozen=True)
class LeaseAnswer:
    granted: bool
    held: dict | None


def lease_grants(held: dict | None, lease: dict, replacing: str | None, now: int) -> bool:
    """docs/sync-api.md's grant rule: none held, expired, the asker's own, or the one it replaces."""
    return (
        held is None
        or now >= held["expiresAt"]
        or held["holder"] == lease["holder"]
        or (replacing is not None and held["sessionUuid"] == replacing)
    )


class Store(Protocol):
    def sign_in(
        self, email: str, device_id: str, name: str | None = None, platform: str | None = None
    ) -> SignIn:
        """A token for [device_id], creating the account on first use; lists the device by [name]."""

    def caller(self, token: str | None) -> Caller | None:
        """Who holds [token], or None when it is unknown, signed out or expired."""

    def pull(self, caller: Caller, after: int) -> tuple[list[dict], bool]:
        """Batches with seq > [after], oldest first, at most a page; and whether more follow."""

    def push(self, caller: Caller, record: str) -> tuple[int, list[str]]:
        """Appends a batch; returns its seq and the other devices a real server would ping."""

    def acquire_lease(self, caller: Caller, lease: dict, replacing: str | None) -> LeaseAnswer: ...

    def release_lease(self, caller: Caller, session_uuid: str) -> bool:
        """Clears the lease if it names [session_uuid]; True when it cleared."""

    def set_push_token(self, caller: Caller, token: str) -> None: ...

    def seen(self, caller: Caller) -> None:
        """Stamps the caller's device as heard from now: its `lastSeenAt`."""

    def devices(self, caller: Caller) -> list[dict]:
        """Every device signed in to the caller's account: deviceId, name, platform, lastSeenAt."""

    def sign_out(self, caller: Caller) -> None:
        """Revokes the token, drops the device's push token and takes it off the device list."""


@dataclass
class _Account:
    email: str
    account_id: str = field(default_factory=lambda: str(uuid.uuid4()))
    batches: list[str] = field(default_factory=list)
    lease: dict | None = None
    tokens: dict[str, str] = field(default_factory=dict)  # token -> device id
    push_tokens: dict[str, str] = field(default_factory=dict)  # device id -> APNs token (hex)
    devices: dict[str, dict] = field(default_factory=dict)  # device id -> its device-list entry


class MemoryStore:
    """Every read and write runs under one lock, since the HTTP server answers each request on its
    own thread. Nothing expires; a restart forgets everything."""

    def __init__(self, page_size: int = 50, clock=now_ms) -> None:
        self.page_size = page_size
        self.clock = clock
        self.lock = threading.Lock()
        self.accounts: dict[str, _Account] = {}  # lowercased email -> account
        self.by_id: dict[str, _Account] = {}
        self.signed_in: dict[str, str] = {}  # token -> account id

    def sign_in(
        self, email: str, device_id: str, name: str | None = None, platform: str | None = None
    ) -> SignIn:
        key = email.strip().lower()
        with self.lock:
            account = self.accounts.get(key)
            if account is None:
                account = self.accounts[key] = _Account(email=key)
                self.by_id[account.account_id] = account
            token = secrets.token_urlsafe(32)
            account.tokens[token] = device_id
            account.devices[device_id] = {
                "deviceId": device_id,
                "name": name,
                "platform": platform,
                "lastSeenAt": self.clock(),
            }
            self.signed_in[token] = account.account_id
            return SignIn(token, account.account_id, account.email, bool(account.batches))

    def caller(self, token: str | None) -> Caller | None:
        if not token:
            return None
        with self.lock:
            account_id = self.signed_in.get(token)
            if account_id is None:
                return None
            account = self.by_id[account_id]
            return Caller(account_id, account.email, account.tokens[token], token)

    def pull(self, caller: Caller, after: int) -> tuple[list[dict], bool]:
        start = max(after, 0)
        with self.lock:
            batches = self.by_id[caller.account_id].batches
            page = batches[start : start + self.page_size]
            more = start + len(page) < len(batches)
            return [{"seq": start + i + 1, "record": s} for i, s in enumerate(page)], more

    def push(self, caller: Caller, record: str) -> tuple[int, list[str]]:
        with self.lock:
            account = self.by_id[caller.account_id]
            account.batches.append(record)
            others = [d for d in account.push_tokens if d != caller.device_id]
            return len(account.batches), others

    def acquire_lease(self, caller: Caller, lease: dict, replacing: str | None) -> LeaseAnswer:
        with self.lock:
            account = self.by_id[caller.account_id]
            if lease_grants(account.lease, lease, replacing, self.clock()):
                account.lease = lease
                return LeaseAnswer(granted=True, held=None)
            return LeaseAnswer(granted=False, held=dict(account.lease))

    def release_lease(self, caller: Caller, session_uuid: str) -> bool:
        with self.lock:
            account = self.by_id[caller.account_id]
            if account.lease is not None and account.lease["sessionUuid"] == session_uuid:
                account.lease = None
                return True
            return False

    def set_push_token(self, caller: Caller, token: str) -> None:
        with self.lock:
            self.by_id[caller.account_id].push_tokens[caller.device_id] = token

    def seen(self, caller: Caller) -> None:
        with self.lock:
            device = self.by_id[caller.account_id].devices.get(caller.device_id)
            if device is not None:
                device["lastSeenAt"] = self.clock()

    def devices(self, caller: Caller) -> list[dict]:
        with self.lock:
            return [dict(d) for d in self.by_id[caller.account_id].devices.values()]

    def sign_out(self, caller: Caller) -> None:
        with self.lock:
            account = self.by_id[caller.account_id]
            account.tokens.pop(caller.token, None)
            self.signed_in.pop(caller.token, None)
            account.push_tokens.pop(caller.device_id, None)
            # A device signed in twice stays listed until its last token goes.
            if caller.device_id not in account.tokens.values():
                account.devices.pop(caller.device_id, None)
