#!/bin/sh
# Builds the app from a freshly generated project, without running it: `build.sh simulator` for a debug
# build, `build.sh device` for the Release build a store gets, unsigned, which needs no Apple team and so
# shows on any Mac that Release compiles and links. Further arguments go to xcodebuild.
set -eu
cd "$(dirname "$0")"
kind="${1:?usage: build.sh <simulator|device>}"
shift
case "$kind" in
  simulator) set -- -configuration Debug -destination 'generic/platform=iOS Simulator' ARCHS=arm64 "$@" ;;
  device) set -- -configuration Release -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO "$@" ;;
  *) echo "usage: build.sh <simulator|device>" >&2; exit 1 ;;
esac
./generate.sh
xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp -disableAutomaticPackageResolution "$@" build
