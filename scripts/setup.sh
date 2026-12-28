#!/usr/bin/env bash
# Readies a clone, and says what is still missing: the git hooks, a JDK 21, and the sync server's URL, which
# packaging either app needs (docs/build-and-ci.md).
set -euo pipefail
cd "$(dirname "$0")/.."

git config core.hooksPath githooks
echo "ok       git hooks (githooks/)"

if version="$(scripts/gradle.sh --version 2>&1)"; then
    echo "ok       JDK 21 and $(grep '^Gradle ' <<< "$version")"
else
    echo "missing  $(tail -1 <<< "$version")"
fi

if [[ -n "${ORG_GRADLE_PROJECT_SYNC_BASE_URL:-}" ]] ||
    grep -qs '^SYNC_BASE_URL=https://' "${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties"; then
    echo "ok       sync server for Android builds"
else
    echo "missing  sync server for Android builds: put SYNC_BASE_URL=https://… in ~/.gradle/gradle.properties"
fi

[[ "$(uname -s)" == Darwin ]] || exit 0
if [[ -f ios/Config/Sync.xcconfig ]]; then
    echo "ok       sync server for iOS builds"
else
    echo "missing  sync server for iOS builds: run ios/Config/write-sync-config.sh https://…"
fi
