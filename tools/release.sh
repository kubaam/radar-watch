#!/bin/bash
# Test, build and publish the version from app/build.gradle.kts as a GitHub release, which phones then install
# by themselves. Usage in Git Bash on Windows: bash tools/release.sh "Release notes"
set -euo pipefail
cd "$(dirname "$0")/.."
# Phones refuse an update signed with any other key, and a reinstall would lose the settings and the link.
SIGNER=7a209a099aecd9ac14504325d3d185b8b596218fa13a29bc861795210978826d
notes="${1:?release notes are missing}"
version="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)"
code="$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)"
[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first"; exit 1; }
git fetch -q --tags origin
[ -n "$(git branch -r --contains HEAD)" ] || { echo "Push the commit first"; exit 1; }
last="$(git tag -l 'v*' | sort -V | tail -1)"
if [ -n "$last" ]; then
    lastcode="$(git show "$last:app/build.gradle.kts" | sed -n 's/.*versionCode = \([0-9]*\).*/\1/p')"
    [ "$code" -gt "$lastcode" ] || { echo "versionCode must be higher than $lastcode of $last"; exit 1; }
fi
wsl.exe bash tools/build-wsl.sh testFullDebugUnitTest lintStandardDebug assembleRelease
standard="out/radar-watch-$version-standard.apk"
full="out/radar-watch-$version-full.apk"
cp out/app-standard-release.apk "$standard"
cp out/app-full-release.apk "$full"
# shellcheck disable=SC2016 # Expanded inside WSL.
manifest="$(wsl.exe -e bash -c '"$(ls ~/android-sdk/build-tools/*/aapt2 | tail -1)" dump xmltree --file AndroidManifest.xml "$0"' "$standard")"
[[ "$manifest" == *radarwatch* ]] || { echo "Cannot read the manifest"; exit 1; }
if grep -qE 'debuggable.*true|NOTIFICATION_LISTENER|ACCESSIBILITY|_SMS' <<< "$manifest"; then
    echo "Play Protect would block the standard APK"
    exit 1
fi
for apk in "$full" "$standard"; do
    # shellcheck disable=SC2016 # Expanded inside WSL.
    signer="$(wsl.exe -e bash -c '"$(ls ~/android-sdk/build-tools/*/apksigner | tail -1)" verify --print-certs "$0"' "$apk")"
    [[ "$signer" == *"$SIGNER"* ]] || { echo "The APK is signed with a different key"; exit 1; }
done
gh release create "v$version" "$full#FULL - rooted phones, also reads Waze ($version)" "$standard#STANDARD - ordinary phones, no root ($version)" --draft --target "$(git rev-parse HEAD)" --title "Radar Watch $version" --notes "$notes"
# Versions up to 1.4.0 update to the first APK, and only the full one keeps everything they can do. GitHub sorts by name.
first="$(gh api repos/kubaam/radar-watch/releases --jq ".[] | select(.tag_name == \"v$version\") | .assets[0].name")"
[ "$first" = "$(basename "$full")" ] || { echo "The first APK is '$first', the release stays a draft"; exit 1; }
gh release edit "v$version" --draft=false --latest
