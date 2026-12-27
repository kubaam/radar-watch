#!/bin/bash
# Makes a rooted POCO F1 with a userdebug LineageOS turn itself on when a charger is connected and the
# battery has at least 2 %. Usage: install.sh [remove]. ADB=path/to/adb when it is not on PATH.
set -euo pipefail
export MSYS_NO_PATHCONV=1 # Git Bash would rewrite the paths in the phone.
ADB="${ADB:-adb}"
TMP=/data/local/tmp/radar-autoboot
cd "$(dirname "$0")"

root() { "$ADB" shell su -c "'$1'"; }

[ "$("$ADB" shell getprop ro.product.device | tr -d '\r')" = beryllium ] || { echo "Not a POCO F1" >&2; exit 1; }
[ "$("$ADB" shell getprop ro.build.type | tr -d '\r')" = userdebug ] || { echo "Needs a userdebug build, others lack the su domain" >&2; exit 1; }

# Magisk may cover folders of /system with its own, so write through a plain view of the partition.
VIEW=/data/local/tmp/radar-system
RW='set -e; dev=$(grep " / ext4 " /proc/mounts | cut -d " " -f 1); blockdev --setrw $dev; mount -o remount,rw /'
RW="$RW; mkdir -p $VIEW; mount --bind / $VIEW; trap \"sync; umount $VIEW; rmdir $VIEW; mount -o remount,ro /\" EXIT"
FILES="$VIEW/system/etc/init/radar-autoboot.rc $VIEW/system/etc/radar-autoboot.sh $VIEW/system/addon.d/99-radar-autoboot.sh"

if [ "${1:-}" = remove ]; then
    root "$RW; rm -f $FILES"
    echo "Removed"
    exit 0
fi

"$ADB" shell mkdir -p $TMP
"$ADB" push radar-autoboot.rc radar-autoboot.sh 99-radar-autoboot.sh $TMP/ >/dev/null
root "$RW; cd $TMP
cp radar-autoboot.rc $VIEW/system/etc/init/
cp radar-autoboot.sh $VIEW/system/etc/
cp 99-radar-autoboot.sh $VIEW/system/addon.d/
chown 0:0 $FILES
chmod 644 $VIEW/system/etc/init/radar-autoboot.rc
chmod 755 $VIEW/system/etc/radar-autoboot.sh $VIEW/system/addon.d/99-radar-autoboot.sh
chcon u:object_r:system_file:s0 $FILES
cmp radar-autoboot.rc $VIEW/system/etc/init/radar-autoboot.rc
cmp radar-autoboot.sh $VIEW/system/etc/radar-autoboot.sh
cmp 99-radar-autoboot.sh $VIEW/system/addon.d/99-radar-autoboot.sh
ls -lZ $FILES
cd /
rm -r $TMP"
echo "Installed"
