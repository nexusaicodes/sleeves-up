#!/usr/bin/env bash
# Builds the signed .ipa to upload to App Store Connect, `release.sh <Apple team id>`, and reads the finished
# file back before saying so. `make release-ios` runs scripts/release-check.sh first. Upload the file with
# Apple's Transporter app; nothing here sends it.
set -euo pipefail
team="${1:-}"
if [[ ! "$team" =~ ^[A-Z0-9]{10}$ ]]; then
    echo "error: name the Apple team, ten letters and digits: make release-ios TEAM=ABCDE12345" >&2
    exit 1
fi
cd "$(dirname "$0")"
label="$(../scripts/version.sh ios label)"
build="$(../scripts/version.sh ios build)"
out=build/release
rm -rf "$out"

./generate.sh
xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp -configuration Release \
    -destination 'generic/platform=iOS' -disableAutomaticPackageResolution \
    -archivePath "$out/SleevesUp.xcarchive" -allowProvisioningUpdates \
    DEVELOPMENT_TEAM="$team" CODE_SIGN_STYLE=Automatic archive
xcodebuild -exportArchive -archivePath "$out/SleevesUp.xcarchive" -exportPath "$out" \
    -exportOptionsPlist ExportOptions.plist -allowProvisioningUpdates

ipa="$out/SleevesUp.ipa"
unzip -q "$ipa" -d "$out/read"
app="$out/read/Payload/SleevesUp.app"
widgets="$app/PlugIns/SleevesUpWidgets.appex"
value() { /usr/libexec/PlistBuddy -c "Print :$2" "$1" 2>/dev/null || true; }
expect() {
    [[ "$2" == "$3" ]] || { echo "error: $ipa has $1 '$2', not '$3'" >&2; exit 1; }
}
expect "bundle id" "$(value "$app/Info.plist" CFBundleIdentifier)" com.nexusai.sleevesup
for bundle in "$app" "$widgets"; do
    expect "version" "$(value "$bundle/Info.plist" CFBundleShortVersionString)" "$label"
    expect "build number" "$(value "$bundle/Info.plist" CFBundleVersion)" "$build"
done
# Signing for the store turns the entitlements file's development push into production.
codesign -d --entitlements "$out/entitlements.plist" --xml "$app" 2>/dev/null
expect "push environment" "$(value "$out/entitlements.plist" aps-environment)" production
[[ "$(value "$out/entitlements.plist" get-task-allow)" != true ]] ||
    { echo "error: $ipa is signed for debugging" >&2; exit 1; }
rm -rf "$out/read" "$out/entitlements.plist"
echo "Ready to upload: ios/$ipa, version $label ($build)."
