"""The mock's whole state, in memory: accounts, their sealed batches, the lease and sign-ins.

Batches are stored as the base64 text the client sent and are never decoded: like the real server,
the mock cannot read the record. Every read and write runs under one lock, since the HTTP server
answers each request on its own thread.
"""

from __future__ import annotations

import secrets
import threading
import time
import uuid
from dataclasses import dataclass, field


def now_ms() -> int:
    return time.time_ns() // 1_000_000


@dataclass
class Account:
    email: str
    account_id: str = field(default_factory=lambda: str(uuid.uuid4()))
    batches: list[str] = field(default_factory=list)
    lease: dict | None = None
    tokens: dict[str, str] = field(default_factory=dict)  # token -> device id
    push_tokens: dict[str, str] = field(default_factory=dict)  # device id -> APNs token (hex)


@dataclass(frozen=True)
class Caller:
    account: Account
    device_id: str
    token: str


@dataclass(frozen=True)
class LeaseAnswer:
    granted: bool
    held: dict | None


class Store:
    def __init__(self, page_size: int = 50, clock=now_ms) -> None:
        self.page_size = page_size
        self.clock = clock
        self.lock = threading.Lock()
        self.accounts: dict[str, Account] = {}  # lowercased email -> account
        self.signed_in: dict[str, str] = {}  # token -> lowercased email

    def sign_in(self, email: str, device_id: str) -> tuple[str, Account, bool]:
        """A token for [device_id], creating the account on first use; also whether it holds a record."""
        key = email.strip().lower()
        with self.lock:
            account = self.accounts.setdefault(key, Account(email=key))
            token = secrets.token_urlsafe(32)
            account.tokens[token] = device_id
            self.signed_in[token] = key
            return token, account, bool(account.batches)

    def caller(self, token: str | None) -> Caller | None:
        """Who holds [token], or None when no sign-in issued it (the server restarted, or it signed out)."""
        if not token:
            return None
        with self.lock:
            key = self.signed_in.get(token)
            if key is None:
                return None
            account = self.accounts[key]
            return Caller(account, account.tokens[token], token)

    def pull(self, account: Account, after: int) -> tuple[list[dict], bool]:
        """Batches with seq > [after], oldest first, at most a page; and whether the page stopped short."""
        start = max(after, 0)
        with self.lock:
            page = account.batches[start : start + self.page_size]
            more = start + len(page) < len(account.batches)
            return [{"seq": start + i + 1, "sealed": s} for i, s in enumerate(page)], more

    def push(self, caller: Caller, sealed: str) -> tuple[int, list[str]]:
        """Appends a batch; returns its seq and the other devices a real server would ping."""
        with self.lock:
            caller.account.batches.append(sealed)
            others = [d for d in caller.account.push_tokens if d != caller.device_id]
            return len(caller.account.batches), others

    def acquire_lease(self, account: Account, lease: dict, replacing: str | None) -> LeaseAnswer:
        """docs/sync-api.md's grant rule: none held, expired, the asker's own, or the one it replaces."""
        with self.lock:
            held = account.lease
            if (
                held is None
                or self.clock() >= held["expiresAt"]
                or held["holder"] == lease["holder"]
                or (replacing is not None and held["sessionUuid"] == replacing)
            ):
                account.lease = lease
                return LeaseAnswer(granted=True, held=None)
            return LeaseAnswer(granted=False, held=dict(held))

    def release_lease(self, account: Account, session_uuid: str) -> bool:
        """Clears the lease if it names [session_uuid]; anything else is a no-op. True when it cleared."""
        with self.lock:
            if account.lease is not None and account.lease["sessionUuid"] == session_uuid:
                account.lease = None
                return True
            return False

    def set_push_token(self, caller: Caller, token: str) -> None:
        with self.lock:
            caller.account.push_tokens[caller.device_id] = token

    def sign_out(self, caller: Caller) -> None:
        """Revokes the token and drops the device's push token."""
        with self.lock:
            caller.account.tokens.pop(caller.token, None)
            self.signed_in.pop(caller.token, None)
            caller.account.push_tokens.pop(caller.device_id, None)
