#!/usr/bin/env bash
# CI's verdict: `ci-passed.sh <Changes' result> <each other job's result>…`. A job counts only by having
# succeeded, or by having been skipped because the change did not reach it. Every other result fails,
# named or not: GitHub reports `abandoned` for a job no runner ever took.
set -euo pipefail

echo "Changes: $1; the rest: ${*:2}"
[[ "$1" == success ]] || { echo "error: what the change reaches was never worked out" >&2; exit 1; }
for result in "${@:2}"; do
    case "$result" in
        success | skipped) ;;
        *) echo "error: a job this change needed ended as '$result'" >&2; exit 1 ;;
    esac
done
