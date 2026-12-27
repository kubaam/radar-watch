#!/system/bin/sh
# Runs only while a switched-off phone is charging. Starts Android once the battery has enough to boot.
CAPACITY=${CAPACITY:-/sys/class/power_supply/battery/capacity}
MIN_PERCENT=2

while :; do
    level=$(cat "$CAPACITY" 2>/dev/null)
    case "$level" in
        ''|*[!0-9]*) ;; # The battery driver is not ready yet.
        *) [ "$level" -ge "$MIN_PERCENT" ] && break ;;
    esac
    sleep 5
done
echo "radar_autoboot: battery at $level %, starting Android" > /dev/kmsg
reboot
