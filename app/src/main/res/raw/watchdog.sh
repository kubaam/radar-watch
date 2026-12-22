#!/system/bin/sh
# Installed by Radar Watch. Restarts its service when Android kills it; removes itself with the app.
PKG=com.ambry.radarwatch
DIR=/data/adb/radar-watch

running() {
    pidof "$PKG" >/dev/null &&
        dumpsys activity services "$PKG/.service.WatchService" | grep -q 'isForeground=true'
}

echo $$ > "$DIR/pid"
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
while [ -d "$DIR" ]; do
    if ! pm path "$PKG" >/dev/null 2>&1; then
        # An app update makes the package vanish for a moment.
        sleep 60
        pm path "$PKG" >/dev/null 2>&1 || { rm -rf "$DIR" "$0"; exit 0; }
    fi
    if [ -f "$DIR/enabled" ] && ! running; then
        am start-foreground-service -n "$PKG/.service.WatchService" >/dev/null 2>&1
    fi
    sleep 30
done
