#!/usr/bin/env bash
# Lints the repo's own shell scripts and GitHub workflows, those not yet committed included.
set -euo pipefail
cd "$(dirname "$0")/.."

shellcheck="$(scripts/tools.sh shellcheck)"
actionlint="$(scripts/tools.sh actionlint)"

shell=()
while IFS= read -r file; do shell+=("$file"); done < <(git ls-files -co --exclude-standard '*.sh' githooks)
"$shellcheck" "${shell[@]}"
"$actionlint" -shellcheck "$shellcheck"
echo "Scripts: ${#shell[@]} shell files and every workflow pass."
