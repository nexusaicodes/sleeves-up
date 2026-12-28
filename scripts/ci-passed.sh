#!/usr/bin/env bash
# CI's verdict: `ci-passed.sh <Changes' result> <Scripts' result> <Android's result> <did the change reach
# Android> <iOS's result> <did it reach iOS>`. A job counts only by having succeeded, or, for an app, by
# having been skipped because the change was found not to reach it. Every other result fails, named or not:
# GitHub reports `abandoned` for a job no runner ever took.
set -euo pipefail
[[ $# == 6 ]] || { echo "error: ci-passed.sh takes six arguments, and got $#" >&2; exit 1; }

echo "Changes: $1; Scripts: $2; Android: $3 (reached: $4); iOS: $5 (reached: $6)"
[[ "$1" == success ]] || { echo "error: what the change reaches was never worked out" >&2; exit 1; }

# needed <job> <result> <did the change reach it>
needed() {
    [[ "$2" == success || ( "$2" == skipped && "$3" == false ) ]] ||
        { echo "error: $1 ended as '$2' (reached: '$3')" >&2; exit 1; }
}
needed Scripts "$2" true
needed Android "$3" "$4"
needed iOS "$5" "$6"
