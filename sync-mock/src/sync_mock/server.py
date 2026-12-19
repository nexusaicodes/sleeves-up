"""The mock on the standard library's threading HTTP server, on this machine: for the contract tests
and curl. Devices use the deployed mock (`aws`); every route lives in `routes`."""

from __future__ import annotations

import json
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

from .routes import MAX_BODY_BYTES, Request, handle
from .store import Store


class SyncMockServer(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, address, store: Store, log: Callable[[str], None] = print, verbose: bool = False):
        super().__init__(address, Handler)
        self.store = store
        self.log = log
        self.verbose = verbose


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

    # The standard per-request line goes to stderr; routes.handle logs its own.
    def log_message(self, format, *args):
        pass

    def _dispatch(self, method: str) -> None:
        url = urlsplit(self.path)
        body, problem = self._read_body()
        request = Request(
            method=method,
            path=url.path,
            query=url.query,
            authorization=self.headers.get("Authorization"),
            body=body,
            problem=problem,
        )
        status, reply = handle(self.server.store, request, self.server.log, self.server.verbose)
        data = json.dumps(reply).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _read_body(self) -> tuple[bytes | None, str | None]:
        """The body's bytes, or the transport fault that kept it from being read."""
        if self.headers.get("Transfer-Encoding"):
            return None, "chunked body"
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            return None, "Content-Length is not a number"
        if length > MAX_BODY_BYTES:
            return None, f"{length} bytes, over the {MAX_BODY_BYTES}-byte limit"
        return (self.rfile.read(length) if length else None), None
