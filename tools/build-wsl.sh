#!/bin/bash
# Build inside WSL on its native disk (much faster than /mnt/c). Usage: build-wsl.sh <gradle tasks>
set -euo pipefail
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
SRC="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$HOME/build/radar-watch"
mkdir -p "$WORK"
rsync -a --delete --exclude .git --exclude build --exclude .gradle --exclude out "$SRC/" "$WORK/"
cd "$WORK"
bash ./gradlew --console=plain "$@"
mkdir -p "$SRC/out"
find app/build/outputs/apk -name '*.apk' -exec cp {} "$SRC/out/" \;
