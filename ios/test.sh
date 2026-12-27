#!/bin/sh
# Verifies iOS, on a machine as in CI: the shared code's tests on a simulator, then the app built from
# a freshly generated project and its own tests. The app's build reuses what the shared tests compile.
# DESTINATION picks another simulator, and any arguments go to xcodebuild.
set -eu
cd "$(dirname "$0")"
Config/gradle.sh :shared:iosSimulatorArm64Test --stacktrace
./generate.sh
xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp \
  -destination "${DESTINATION:-platform=iOS Simulator,arch=arm64,name=iPhone 17 Pro}" \
  -disableAutomaticPackageResolution \
  "$@" test
