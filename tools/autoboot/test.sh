#!/bin/bash
# The script must wait below 2 % and through an unready driver, and boot at 2 %. Runs on a computer.
set -euo pipefail
cd "$(dirname "$0")"
dir=$(mktemp -d); trap 'rm -rf "$dir"' EXIT
sed "s|/dev/kmsg|$dir/log|; s|sleep 5|sleep 0.1|; s|^reboot\$|touch $dir/booted|" radar-autoboot.sh > "$dir/run.sh"
CAPACITY="$dir/capacity" sh "$dir/run.sh" & pid=$!
for level in "" error 0 1; do
    echo "$level" > "$dir/capacity"; sleep 0.5
    [ ! -e "$dir/booted" ] || { echo "FAIL: booted at '$level'"; exit 1; }
done
echo 2 > "$dir/capacity"; wait $pid
[ -e "$dir/booted" ] && echo OK
