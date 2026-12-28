#!/bin/sh
# Verifies iOS, on a machine as in CI: the shared code's tests on a simulator, then the app built from
# a freshly generated project and its own tests. The app's build reuses what the shared tests compile.
# Tests that fail in the first do not stop the second, so one run reports both, and either fails it.
# DESTINATION picks another simulator, and any arguments go to xcodebuild. The results are left in
# build/tests.xcresult, which Xcode opens.
set -eu
cd "$(dirname "$0")"
failed=0
../scripts/gradle.sh :shared:iosSimulatorArm64Test --stacktrace || failed=1
./generate.sh
rm -rf build/tests.xcresult
xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp \
  -destination "${DESTINATION:-platform=iOS Simulator,arch=arm64,name=iPhone 17 Pro}" \
  -disableAutomaticPackageResolution \
  -resultBundlePath build/tests.xcresult \
  "$@" test || failed=1
exit "$failed"
