#!/usr/bin/env bash
# What must hold before a build made to upload: `release-check.sh <android|ios>`. It names every failure
# rather than the first. The signing keys are the build's own to check. docs/build-and-ci.md, Releasing.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
app="$1"
case "$app" in android | ios) ;; *) echo "usage: release-check.sh <android|ios>" >&2; exit 1 ;; esac
cd "$(git rev-parse --show-toplevel)"

failed=0
refuse() { echo "release: $1" >&2; failed=1; }

label="$("$here/version.sh" "$app" label)"
build="$("$here/version.sh" "$app" build)"

[[ -z "$(git status --porcelain)" ]] ||
    refuse "the working tree has changes, so the build would match no commit. Commit or stash them."

git fetch --quiet --tags origin refs/heads/main
git merge-base --is-ancestor HEAD FETCH_HEAD ||
    refuse "this commit is not on main. A store build comes from main's merge commit."

git rev-parse -q --verify "refs/tags/$app/v$label" > /dev/null &&
    refuse "$app/v$label is already tagged, so $label is live. Raise the version."

last="$(git tag --list "$app/v*" --sort=-version:refname | head -1)"
if [[ -n "$last" ]]; then
    shipped="$("$here/version.sh" "$app" build "$last" 2>/dev/null || true)"
    [[ -z "$shipped" || "$build" -gt "$shipped" ]] ||
        refuse "build number $build is not above $shipped, which $last shipped. The store would refuse it."
fi

# The server each app's own build reads. A placeholder builds, and would ship an app whose sync is dead.
if [[ "$app" == android ]]; then
    url="${ORG_GRADLE_PROJECT_SYNC_BASE_URL:-$(sed -n 's/^SYNC_BASE_URL=//p' \
        "${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties" 2>/dev/null | tail -1 || true)}"
else
    # An xcconfig writes the scheme's slashes as `/$()/`.
    # shellcheck disable=SC2016
    url="$(sed -n 's/^SYNC_BASE_URL = //p' ios/Config/Sync.xcconfig 2>/dev/null | sed 's#/$()/#//#' || true)"
fi
if [[ ! "$url" =~ ^https://[^/]+\.[^/]+ || "$url" =~ ^https://[^/]*\.(invalid|test|example|localhost)(/|:|$) ]]; then
    refuse "the sync server is '${url:-not set}', not a real https one. See docs/build-and-ci.md, Sync server URL."
fi

[[ "$failed" == 0 ]] || exit 1
echo "release: $app $label ($build), from $(git rev-parse --short HEAD) on main."
