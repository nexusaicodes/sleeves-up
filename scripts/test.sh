#!/usr/bin/env bash
# Tests the scripts and git hooks: each rule against a case it must let through and a defect it must refuse,
# in a throwaway repository of its own.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# Nothing of this machine's git reaches the throwaway repositories: a hook runs with GIT_DIR set, and a
# person's own configuration may sign commits or name other hooks.
unset "${!GIT_@}"
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@example.invalid GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@example.invalid

count=0
failed=0
fail() { echo "FAILED: $1" >&2; sed 's/^/    /' "$work/out" >&2; failed=1; }
# passes <what> <command…>, and refuses <what> <words the refusal must hold> <command…>.
passes() { count=$((count + 1)); "${@:2}" > "$work/out" 2>&1 || fail "$1"; }
refuses() {
    count=$((count + 1))
    if "${@:3}" > "$work/out" 2>&1 || ! grep -qF -- "$2" "$work/out"; then fail "$1"; fi
}

# --- ci-passed.sh
verdict="$repo/scripts/ci-passed.sh"
passes "every job succeeded" "$verdict" success success success true success true
passes "an app was not reached" "$verdict" success success skipped false success true
for result in failure cancelled abandoned timed_out ''; do
    refuses "iOS ended as '$result'" "iOS ended as '$result'" "$verdict" success success success true "$result" true
done
refuses "Changes failed, so the rest were skipped" "never worked out" "$verdict" failure skipped skipped '' skipped ''
refuses "Changes passed and named no app" "Android ended as 'skipped'" "$verdict" success success skipped '' skipped ''
refuses "an app the change reaches was skipped" "iOS ended as 'skipped'" "$verdict" success success success true skipped true
refuses "Scripts was skipped" "Scripts ended as 'skipped'" "$verdict" success skipped success true success true

# --- changed-apps.sh
reach() { [[ "$(printf '%s\n' "${@:2}" | "$repo/scripts/changed-apps.sh" - | xargs)" == "$1" ]]; }
passes "shared code reaches both" reach "android=true ios=true" shared/src/commonMain/kotlin/A.kt
passes "the Makefile and scripts reach both" reach "android=true ios=true" Makefile scripts/gradle.sh
passes "the Android app reaches Android" reach "android=true ios=false" android/src/main/java/A.kt
passes "Android's strings reach iOS" reach "android=true ios=true" android/src/main/res/values-ar/strings.xml
passes "an iOS resource reaches iOS" reach "android=false ios=true" ios/Common/Localizable.xcstrings
passes "Swift reaches both, for verifyDocMap" reach "android=true ios=true" ios/SleevesUp/A.swift
passes "iOS's version reaches both, for verifyVersions" reach "android=true ios=true" ios/project.yml
passes "a skill reaches Android, for verifyDocMap" reach "android=true ios=false" .claude/skills/parity/SKILL.md
passes "a README reaches neither" reach "android=false ios=false" README.md release-assets/README.md
passes "a path that only contains another is not it" reach "android=false ios=false" x/shared/A.kt
passes "an unknown base reaches both" sh -c "'$repo/scripts/changed-apps.sh' '' | grep -c true | grep -qx 2"

# --- ios/test.sh and the Makefile's checks, beside stand-ins for what they run: each logs its call, and fails
# if $broken names it
mkdir -p "$work/app/ios" "$work/app/scripts" "$work/bin"
cp "$repo/ios/test.sh" "$work/app/ios/"
cp "$repo/Makefile" "$work/app/"
for tool in app/scripts/gradle.sh app/scripts/lint.sh app/ios/generate.sh bin/xcodebuild; do
    # shellcheck disable=SC2016 # for the stand-in to expand
    printf '#!/bin/sh\necho "ran ${0##*/} $*"\n[ "$broken" != "${0##*/}" ]\n' > "$work/$tool"
    chmod +x "$work/$tool"
done
ios_tests() { PATH="$work/bin:$PATH" broken="$1" "$work/app/ios/test.sh"; }
passes "both of iOS's test runs passed" ios_tests ''
refuses "the shared tests failed, and the app's still ran" "ran xcodebuild" ios_tests gradle.sh
refuses "the app's tests failed" "ran xcodebuild" ios_tests xcodebuild
refuses "no project was generated" "ran generate.sh" ios_tests generate.sh
# checks <broken tool> <make arguments>: without the flags of a make that runs these tests.
checks() { PATH="$work/bin:$PATH" broken="$1" MAKEFLAGS='' make -C "$work/app" "${@:2}"; }
passes "iOS's lint and tests passed" checks '' check-ios
refuses "Swift lint failed, and the tests still ran" "ran xcodebuild" checks lint.sh check-ios
passes "ARGS stays out of Swift lint" sh -c "MAKEFLAGS='' make -C '$work/app' -n check-ios ARGS=-x | grep -qx 'scripts/lint.sh swift'"
refuses "a Kotlin check failed, and Gradle was told to go on" "--continue" checks gradle.sh check-android

# --- the hooks
git init -q --bare "$work/remote.git"
git init -q -b main "$work/clone"
cd "$work/clone"
git remote add origin "$work/remote.git"
hook() { git config core.hooksPath "$repo/githooks"; }
unhook() { git config core.hooksPath /dev/null; }
# version <build number> <label>: both apps' files, as release tags are held to them.
version() {
    mkdir -p ios
    printf 'VERSION_CODE=%s\nVERSION_NAME=%s\n' "$1" "$2" > gradle.properties
    printf '    MARKETING_VERSION: "%s"\n    CURRENT_PROJECT_VERSION: "%s"\n' "$2" "$1" > ios/project.yml
}
commit() { unhook; git add -A; git commit -q --allow-empty -m "$1"; hook; }

unhook
version 2026010101 5.0
commit first
git push -q origin main

stage() { git reset -q; mkdir -p "$(dirname "$1")"; echo x > "$1"; git add -f "$1"; git commit -q -m x; }
for secret in upload.jks clé.p12 a/b.keystore AuthKey_1.p8 dist.p12 key.pem x.mobileprovision keystore.properties \
    android/keystore.properties local.properties; do
    refuses "$secret is committed" "  $secret" stage "$secret"
done
git reset -q
rm -rf ./*.jks a ./*.p8 ./*.p12 ./*.pem ./*.mobileprovision keystore.properties android local.properties
passes "a file that is no secret is committed" stage notes.txt
passes "a template for a secret is committed" stage keystore.properties.template
unhook; git push -q origin main; hook

tagged() { git tag "$1" && git push -q origin "refs/tags/$1"; }
refuses "a tag in no release's form" "is not a release tag" tagged v5.0
refuses "a tag for another version" "app is version 5.0" tagged android/v5.1
passes "Android's release tag" tagged android/v5.0
passes "iOS's release tag" tagged ios/v5.0
git switch -q -c develop
commit unreleased
git tag -d ios/v5.0 android/v5.0 > /dev/null
refuses "a tag off main" "is not on main" tagged ios/v5.0
git tag -d ios/v5.0 v5.0 android/v5.1 > /dev/null
passes "a branch" git push -q origin develop

# --- release-check.sh, for an Android 5.1 cut from main after 5.0 went live
git switch -q main
version 2026020101 5.1
commit "5.1"
unhook
git push -q origin main
git tag android/v5.0 HEAD~1 -f > /dev/null
export GRADLE_USER_HOME="$work/gradle" ORG_GRADLE_PROJECT_SYNC_BASE_URL=https://sync.example.com
release() { "$repo/scripts/release-check.sh" "$1"; }
sync() { ORG_GRADLE_PROJECT_SYNC_BASE_URL="$1" release android; }
passes "a release from main" release android
refuses "the first iOS release with no server named" "not set" release ios
mkdir -p ios/Config && echo 'ios/Config/' > .git/info/exclude
# shellcheck disable=SC2016 # what ios/Config/write-sync-config.sh writes, for Xcode to read
printf 'SYNC_BASE_URL = https:/$()/sync.example.com\n' > ios/Config/Sync.xcconfig
passes "the first iOS release" release ios
refuses "a placeholder server" "not a real https one" sync https://sync.invalid
refuses "a server over http" "not a real https one" sync http://sync.example.com
echo x > stray
refuses "a build of uncommitted work" "working tree has changes" release android
rm stray
git tag android/v5.1
refuses "a version already live" "already tagged" release android
git tag -d android/v5.1 > /dev/null
version 2026010101 5.2
commit "5.2"
unhook
refuses "a commit not on main" "not on main" release android
git push -q origin main
refuses "a build number no higher than the last" "not above 2026010101" release android

[[ "$failed" == 0 ]] || exit 1
echo "Script tests: $count cases pass."
