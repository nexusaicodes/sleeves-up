#!/usr/bin/env bash
# Prints the path of a tool the build runs, `tools.sh <name>`, fetching its one pinned release into .tools/
# first if it is not there. Every download is held to the hash below. To move a tool, change its version and
# both hashes together; `make outdated` says when there is one to move to.
set -euo pipefail
cd "$(dirname "$0")/.."

XCODEGEN=2.49.1
SWIFTLINT=0.65.1
ACTIONLINT=1.7.12
SHELLCHECK=0.12.0

name="${1:?usage: tools.sh <xcodegen|swiftlint|actionlint|shellcheck>}"
machine="$(uname -s)-$(uname -m)"
github=https://github.com

# url, sha256 and the binary's path inside the archive.
case "$name $machine" in
    "xcodegen Darwin-"*)
        version=$XCODEGEN
        url=$github/yonaskolb/XcodeGen/releases/download/$version/xcodegen.zip
        sha256=85a9fc411a8d0c1679093b9cd56f6cc4d6b360758eb8a0819cc730e10730f63b
        binary=xcodegen/bin/xcodegen ;;
    "swiftlint Darwin-"*)
        version=$SWIFTLINT
        url=$github/realm/SwiftLint/releases/download/$version/portable_swiftlint.zip
        sha256=c1e429b0599cf1b516f369a2d9ec04eaf0e436f3c12b637df8851fa52ff694d0
        binary=swiftlint ;;
    "swiftlint Linux-x86_64")
        version=$SWIFTLINT
        url=$github/realm/SwiftLint/releases/download/$version/swiftlint_linux_amd64.zip
        sha256=caeed6f4a679c35539ffaf124f6c4ab4a8416917f7d8796279dc52b74026059d
        binary=swiftlint-static ;;
    "actionlint Darwin-arm64")
        version=$ACTIONLINT
        url=$github/rhysd/actionlint/releases/download/v$version/actionlint_${version}_darwin_arm64.tar.gz
        sha256=aba9ced2dee8d27fecca3dc7feb1a7f9a52caefa1eb46f3271ea66b6e0e6953f
        binary=actionlint ;;
    "actionlint Linux-x86_64")
        version=$ACTIONLINT
        url=$github/rhysd/actionlint/releases/download/v$version/actionlint_${version}_linux_amd64.tar.gz
        sha256=8aca8db96f1b94770f1b0d72b6dddcb1ebb8123cb3712530b08cc387b349a3d8
        binary=actionlint ;;
    "shellcheck Darwin-arm64")
        version=$SHELLCHECK
        url=$github/koalaman/shellcheck/releases/download/v$version/shellcheck-v$version.darwin.aarch64.tar.xz
        sha256=4ea9ce683eb2a3350fb87940161b0c2c15e5d98dff3f410860401c9c9664c11a
        binary=shellcheck-v$version/shellcheck ;;
    "shellcheck Linux-x86_64")
        version=$SHELLCHECK
        url=$github/koalaman/shellcheck/releases/download/v$version/shellcheck-v$version.linux.x86_64.tar.xz
        sha256=28827970d4166f58329182a0593f506ea54b40e34f18414ff43392baff9dc754
        binary=shellcheck-v$version/shellcheck ;;
    *) echo "error: no pinned $name for $machine; add it to scripts/tools.sh" >&2; exit 1 ;;
esac

# Named by its hash, so a changed pin is a new folder and a half-finished one is never taken for whole.
home=".tools/$name-$version-${sha256:0:12}"
if [[ ! -d "$home" ]]; then
    mkdir -p .tools
    work="$(mktemp -d .tools/fetch.XXXXXX)"
    trap 'rm -rf "$work"' EXIT
    archive="$work/${url##*/}"
    curl -fsSL --retry 3 -o "$archive" "$url"
    if ! echo "$sha256  $archive" | shasum -a 256 -c - >/dev/null 2>&1; then
        echo "error: $url is not the release scripts/tools.sh expects" >&2
        exit 1
    fi
    mkdir "$work/out"
    case "$archive" in
        *.zip) unzip -q "$archive" -d "$work/out" ;;
        *) tar -xf "$archive" -C "$work/out" ;;
    esac
    # Another run may have put it there meanwhile, and its copy is the same one.
    mv "$work/out" "$home" 2>/dev/null || [[ -d "$home" ]]
fi
echo "$PWD/$home/$binary"
