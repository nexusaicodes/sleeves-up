"""Runs the mock on the local network and prints the URL and the build lines that point both apps at it."""

from __future__ import annotations

import argparse
import socket
import sys

from .server import SyncMockServer
from .store import Store


def lan_address() -> str:
    """This machine's IPv4 address on the local network: a UDP connect picks the route and sends nothing."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
        try:
            probe.connect(("192.0.2.1", 9))  # TEST-NET-1, never routed anywhere
            return probe.getsockname()[0]
        except OSError:
            return "127.0.0.1"


def main() -> None:
    parser = argparse.ArgumentParser(prog="sync-mock", description=__doc__)
    parser.add_argument("--host", default="0.0.0.0", help="address to bind (default: every interface)")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--page-size", type=int, default=50, help="batches per GET /v1/batches page")
    parser.add_argument("--verbose", action="store_true", help="log request and reply bodies")
    args = parser.parse_args()
    # Each log line shows at once, also when piped to a file or tee.
    sys.stdout.reconfigure(line_buffering=True)

    server = SyncMockServer((args.host, args.port), Store(page_size=args.page_size), verbose=args.verbose)
    url = f"http://{lan_address()}:{server.server_address[1]}"
    print(
        f"""sync-mock serving the happy path of docs/sync-api.md at {url}

  Android (debug):  ./gradlew :app:installDebug -PSYNC_BASE_URL={url} \\
                      -Dorg.gradle.java.installations.paths="$JBR"
  iOS (Debug):      xcodebuild … -configuration Debug SYNC_BASE_URL={url}

  Any 6-digit code signs in, and every account is entitled (setup skips the purchase).
  State is in memory only: after a restart every device is answered signed_out and sets up again.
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
