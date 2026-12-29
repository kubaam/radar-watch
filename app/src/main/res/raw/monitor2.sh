#!/system/bin/sh
# Captures frames that match PATTERN on a second Wi-Fi chip, usually a USB adapter, while wlan0 stays on the hotspot.
# Another interface of the built-in chip (often wlan1, p2p0 or swlan0) shares its one radio, so it is left alone.
# Waits for the adapter, also after it was unplugged. Runs until its standard input closes.
# Prints "# ..." for the log, READY and LOST when capturing starts and ends, and the frames.
# Usage: monitor2.sh PATTERN
NET=${NET:-/sys/class/net}
PAUSE=${PAUSE:-5}

chip() { cat "$NET/$1/phy80211/index" 2>/dev/null; }

second() {
    own=$(chip wlan0)
    [ -n "$own" ] || return 1
    for path in "$NET"/*; do
        other=$(chip "${path##*/}")
        [ -n "$other" ] && [ "$other" != "$own" ] && { echo "${path##*/}"; return 0; }
    done
    return 1
}

for path in "$NET"/*; do
    index=$(chip "${path##*/}")
    [ -n "$index" ] && echo "# Wi-Fi interface ${path##*/} on chip $index"
done
command -v iw >/dev/null && command -v tcpdump >/dev/null || { echo "# no iw or tcpdump for a second chip"; exit 1; }

hop() {
    while :; do
        for channel in 1 6 11 36 44 1 6 11 3 8 13 1 6 11 40 48 149; do # The usual 2.4 GHz channels reach farthest.
            [ -e "$NET/$1" ] && kill -0 $$ 2>/dev/null || return # $$ is the main shell also in here.
            iw dev "$1" set channel $channel 2>/dev/null && sleep 0.25 || sleep 0.05
        done
    done
}

while kill -0 $$ 2>/dev/null; do
    if card=$(second) && [ "$card" != "$refused" ]; then
        ip link set "$card" down 2>/dev/null
        if iw dev "$card" set type monitor 2>/dev/null && ip link set "$card" up; then
            refused=
            echo "# capturing on $card"
            echo READY
            hop "$card" &
            hopper=$!
            tcpdump -i "$card" -e -nn -l -s 256 2>/dev/null | grep --line-buffered -iE "$1"
            kill $hopper 2>/dev/null
            echo LOST
        else
            echo "# $card cannot capture"
            refused=$card
            iw dev "$card" set type managed 2>/dev/null
        fi
    elif [ -z "$card" ]; then
        refused= # Another adapter may get the same name.
    fi
    sleep "$PAUSE"
done &
worker=$!

cat > /dev/null
kill $worker 2>/dev/null
card=$(second) || exit 0
pkill -f "tcpdump -i $card -e -nn -l -s 256" 2>/dev/null
ip link set "$card" down 2>/dev/null
iw dev "$card" set type managed 2>/dev/null
exit 0
