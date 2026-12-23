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
wsl.exe bash tools/build-wsl.sh testDebugUnitTest lintDebug assembleDebug
apk="out/radar-watch-$version.apk"
cp out/app-debug.apk "$apk"
# shellcheck disable=SC2016 # Expanded inside WSL.
signer="$(wsl.exe -e bash -c '"$(ls ~/android-sdk/build-tools/*/apksigner | tail -1)" verify --print-certs "$0"' "$apk")"
[[ "$signer" == *"$SIGNER"* ]] || { echo "The APK is signed with a different key"; exit 1; }
gh release create "v$version" "$apk" --target "$(git rev-parse HEAD)" --title "Radar Watch $version" --notes "$notes"
