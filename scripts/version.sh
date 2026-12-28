#!/usr/bin/env bash
# Prints what an app declares at a commit, `version.sh <android|ios> <label|build> [commit]`, or in the
# working tree when no commit is named: the label is the version a store shows, the build the number it
# orders uploads by.
set -euo pipefail

case "$1 $2" in
    "android label") file=gradle.properties pattern='^VERSION_NAME=(.*)$' ;;
    "android build") file=gradle.properties pattern='^VERSION_CODE=(.*)$' ;;
    "ios label") file=ios/project.yml pattern='^ *MARKETING_VERSION: *"?([^" ]*).*$' ;;
    "ios build") file=ios/project.yml pattern='^ *CURRENT_PROJECT_VERSION: *"?([^" ]*).*$' ;;
    *) echo "usage: version.sh <android|ios> <label|build> [commit]" >&2; exit 1 ;;
esac
cd "$(git rev-parse --show-toplevel)"
if [[ -n "${3:-}" ]]; then text="$(git show "$3:$file")"; else text="$(cat "$file")"; fi
found="$(sed -nE "s/$pattern/\\1/p" <<< "$text")"
[[ -n "$found" ]] || { echo "error: $file gives no $2 for $1" >&2; exit 1; }
echo "$found"
