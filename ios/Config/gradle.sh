#!/bin/sh
# Runs the repo's `./gradlew` with the JDK it needs, for Xcode's build phase and `ios/test.sh`. Gradle
# starts on any JDK; its daemon needs JetBrains Runtime 21 (gradle/gradle-daemon-jvm.properties):
# Android Studio's bundled one, or JAVA_HOME where there is no Android Studio (CI).
set -eu
if [ -z "${JAVA_HOME:-}" ]; then JAVA_HOME="$(/usr/libexec/java_home)"; export JAVA_HOME; fi
JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
[ -d "$JBR" ] || JBR="$JAVA_HOME"
cd "$(dirname "$0")/../.."
exec ./gradlew "$@" -Dorg.gradle.java.installations.paths="$JBR"
