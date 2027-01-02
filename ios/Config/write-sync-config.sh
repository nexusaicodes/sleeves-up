#!/bin/sh
# Writes Config/Sync.xcconfig, the git-ignored file naming the sync server for the iOS app's builds
# (docs/build-and-ci.md): `Config/write-sync-config.sh https://…`. CI runs it with its secret.
set -eu
case "${1:-}" in
  https://*) ;;
  *) echo "usage: $0 https://…  (the sync server's URL)" >&2; exit 1 ;;
esac
# `//` opens a comment in an xcconfig, so the scheme's slashes are split by an empty `$()`.
# shellcheck disable=SC2016 # the `$()` is for Xcode to read, not this shell
printf 'SYNC_BASE_URL = https:/$()/%s\n' "${1#https://}" > "$(dirname "$0")/Sync.xcconfig"
