#!/bin/sh
# Generates SleevesUp.xcodeproj from project.yml, the same on every machine: with one XcodeGen
# release, checked against its hash and kept in ios/build, and with GRDB held to the revision in
# Package.resolved. To move XcodeGen, change its version and its zip's SHA-256 together.
set -eu
XCODEGEN_VERSION=2.48.0
XCODEGEN_SHA256=620c9f0dc10849f94728ab5df52d225ebab8187439dd6fee1925e59e80dff892

cd "$(dirname "$0")"
tool="build/xcodegen-$XCODEGEN_VERSION"
zip="$tool.zip"
matches() { echo "$XCODEGEN_SHA256  $zip" | shasum -a 256 -c - >/dev/null 2>&1; }
if ! matches; then
  mkdir -p build
  curl -fsSL --retry 3 -o "$zip" \
    "https://github.com/yonaskolb/XcodeGen/releases/download/$XCODEGEN_VERSION/xcodegen.zip"
  matches || { echo "error: $zip is not the XcodeGen release this script expects" >&2; exit 1; }
fi
unzip -qo "$zip" -d "$tool"
"$tool/xcodegen/bin/xcodegen" generate

resolved=SleevesUp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm
mkdir -p "$resolved"
cp Package.resolved "$resolved/"
