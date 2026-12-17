"""Runs the mock on this machine, in memory, for curl and quick checks. Devices use the deployed mock."""

from __future__ import annotations

import argparse
import sys

from .server import SyncMockServer
from .store import MemoryStore


def main() -> None:
    parser = argparse.ArgumentParser(prog="sync-mock", description=__doc__)
    parser.add_argument("--host", default="127.0.0.1", help="address to bind (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--page-size", type=int, default=50, help="batches per GET /v1/batches page")
    parser.add_argument("--verbose", action="store_true", help="log request and reply bodies")
    args = parser.parse_args()
    # Each log line shows at once, also when piped to a file or tee.
    sys.stdout.reconfigure(line_buffering=True)

    store = MemoryStore(page_size=args.page_size)
    server = SyncMockServer((args.host, args.port), store, verbose=args.verbose)
    host, port = server.server_address[:2]
    print(
        f"""sync-mock serving the happy path of docs/sync-api.md at http://{host}:{port}

  Any 6-digit code signs in, and every account is entitled.
  State is in memory only: a restart forgets every account.
"""
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
