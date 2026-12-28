#!/system/bin/sh
# Puts the built-in Qualcomm Wi-Fi chip into monitor mode and prints frames that match PATTERN.
# Unlike a normal scan this also hears stations that never advertise a network.
# Runs until its standard input closes, which also happens when the app dies. Normal Wi-Fi is off meanwhile.
# Usage: monitor.sh restore | monitor.sh PATTERN
MODE=/sys/module/wlan/parameters/con_mode
STATE=/data/adb/radar-watch/monitor

restore() {
    [ -f $STATE ] || return 0 # Already restored; doing it again would leave Wi-Fi off.
    ip link set wlan0 down 2>/dev/null
    sleep 2 # The driver answers "try again" when switched right after going down.
    for _ in 1 2 3; do
        [ "$(cat $MODE)" = 0 ] && break
        echo 0 > $MODE 2>/dev/null || sleep 2
    done
    [ "$(sed -n 2p $STATE 2>/dev/null)" = on ] && svc wifi enable
    rm -f $STATE
}

[ -w $MODE ] || { echo UNSUPPORTED; exit 1; }
[ "$1" = restore ] && { restore; exit 0; }
command -v iw >/dev/null && command -v tcpdump >/dev/null || { echo UNSUPPORTED; exit 1; }

case "$(cmd wifi status | head -1)" in *enabled*) wifi=on ;; *) wifi=off ;; esac
printf '%s\n%s\n' $$ $wifi > $STATE
trap restore EXIT
trap 'exit 1' HUP INT TERM

svc wifi disable
sleep 3
ip link set wlan0 down
sleep 2
for _ in 1 2 3; do
    echo 4 > $MODE 2>/dev/null && break
    sleep 2
done
[ "$(cat $MODE)" = 4 ] && ip link set wlan0 up || { echo BUSY; exit 1; }
echo READY

while :; do
    for channel in 1 6 11 36 44 1 6 11 3 8 13 1 6 11 40 48 149; do # The usual 2.4 GHz channels reach farthest.
        iw dev wlan0 set channel $channel 2>/dev/null && sleep 0.25 || sleep 0.05
    done
done &
hopper=$!
while :; do # Switching Wi-Fi or a hotspot in the phone takes the interface down, which ends tcpdump.
    ip link set wlan0 up 2>/dev/null
    tcpdump -i wlan0 -e -nn -l -s 256 2>/dev/null | grep --line-buffered -iE "$1"
    sleep 2
done &
printer=$!

cat > /dev/null
kill $hopper $printer 2>/dev/null
pkill -P $$ 2>/dev/null
pkill -f 'tcpdump -i wlan0 -e -nn -l -s 256' 2>/dev/null
exit 0
