#!/usr/bin/env bash
# Lints what Gradle does not: `lint.sh scripts` for the repo's shell scripts and GitHub workflows, those not
# yet committed included, and `lint.sh swift` for the iOS app, further arguments going to SwiftLint.
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ "${1:-}" == swift ]]; then
    swiftlint="$(scripts/tools.sh swiftlint)"
    cd ios
    exec "$swiftlint" lint --strict --quiet "${@:2}"
fi
[[ "${1:-}" == scripts ]] || { echo "usage: lint.sh <scripts|swift>" >&2; exit 1; }

shellcheck="$(scripts/tools.sh shellcheck)"
actionlint="$(scripts/tools.sh actionlint)"

shell=()
while IFS= read -r file; do shell+=("$file"); done < <(git ls-files -co --exclude-standard '*.sh' githooks)
"$shellcheck" "${shell[@]}"
"$actionlint" -shellcheck "$shellcheck"
echo "Scripts: ${#shell[@]} shell files and every workflow pass."
