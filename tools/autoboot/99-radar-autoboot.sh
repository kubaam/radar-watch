#!/sbin/sh
#
# ADDOND_VERSION=2
#
# Keeps the Radar Watch auto power-on across LineageOS updates.
#

. /tmp/backuptool.functions

list_files() {
cat <<EOF
etc/init/radar-autoboot.rc
etc/radar-autoboot.sh
EOF
}

case "$1" in
  backup)
    list_files | while read -r FILE; do backup_file "$S/$FILE"; done
  ;;
  restore)
    list_files | while read -r FILE; do
      [ -f "$C/$S/$FILE" ] && restore_file "$S/$FILE"
    done
  ;;
esac
