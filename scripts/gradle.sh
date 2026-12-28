#!/usr/bin/env bash
# Runs the repo's `./gradlew` on a JDK 21, which gradle/gradle-daemon-jvm.properties asks for: JAVA_HOME's
# if that is one, else Android Studio's own, else one macOS or the PATH knows. For the Makefile, the git
# hooks and Xcode's build phase, so that finding a JDK is written once.
set -euo pipefail

is_21() { [[ -n "$1" ]] && grep -qs '^JAVA_VERSION="21[."]' "$1/release"; }

candidates() {
    echo "${JAVA_HOME:-}"
    echo "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    /usr/libexec/java_home -v 21 2>/dev/null || true
    java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.home = //p' || true
}

jdk=
while read -r candidate; do
    if is_21 "$candidate"; then jdk="$candidate"; break; fi
done < <(candidates 2>/dev/null)
if [[ -z "$jdk" ]]; then
    echo "error: no JDK 21 found. Install Android Studio, which ships one, or set JAVA_HOME to one." >&2
    exit 1
fi

export JAVA_HOME="$jdk"
cd "$(dirname "$0")/.."
exec ./gradlew "$@"
