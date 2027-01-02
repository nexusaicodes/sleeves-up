#!/bin/sh
# Generates SleevesUp.xcodeproj from project.yml, the same on every machine: with the one XcodeGen release
# scripts/tools.sh pins, and with GRDB held to the revision in Package.resolved.
set -eu
cd "$(dirname "$0")"
xcodegen="$(../scripts/tools.sh xcodegen)"
"$xcodegen" generate

resolved=SleevesUp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm
mkdir -p "$resolved"
cp Package.resolved "$resolved/"
