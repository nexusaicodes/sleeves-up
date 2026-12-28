#!/usr/bin/env bash
# Says which apps a change reaches, as `android=true|false` and `ios=true|false` lines for CI's outputs:
# `changed-apps.sh <base commit>` for what HEAD changed since it, `changed-apps.sh -` for paths on stdin.
# With no base, or one git does not have, both are reached.
set -euo pipefail

both='shared/|scripts/|Makefile$|build-logic/|gradle/|gradlew(\.bat)?$|build\.gradle\.kts$|settings\.gradle\.kts$|gradle\.properties$|\.github/(workflows/ci\.yml$|actions/)'
# verifyDocMap reads CLAUDE.md, docs/ and Claude's skills against the tree, iOS's Swift included; verifyVersions reads
# project.yml, and verifyIosLicenseCoverage Package.resolved.
android="^($both|android/|config/|\.editorconfig$|CLAUDE\.md$|docs/[^/]+\.(md|txt)$|\.claude/skills/.*\.md$|ios/(project\.yml$|Package\.resolved$|.*\.swift$))"
# What ios/project.yml bundles from Android, and what the iOS tests compare with it.
ios="^($both|ios/|android/schemas/|android/src/main/res/(raw|font)/|android/src/main/res/values(-ar)?/strings\.xml$|android/.*/NudgeCatalog\.kt$)"

base="${1:-}"
if [[ "$base" == - ]]; then
    changed="$(cat)"
elif git cat-file -e "$base^{commit}" 2>/dev/null; then
    changed="$(git diff --name-only "$base" HEAD)"
else
    printf 'android=true\nios=true\n'
    exit
fi

reaches() { if grep -qE "$1" <<< "$changed"; then echo true; else echo false; fi; }
echo "android=$(reaches "$android")"
echo "ios=$(reaches "$ios")"
