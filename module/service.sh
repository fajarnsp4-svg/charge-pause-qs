#!/system/bin/sh
# v2.1: tidak menjalankan watchdog. Hanya restore sekali saat boot.
MOD_DIR=$(cd "$(dirname "$0")" && pwd)
PIDFILE=$MOD_DIR/state/watch.pid

# Bersihkan watchdog dari versi lama bila masih tertinggal setelah update.
if [ -f "$PIDFILE" ]; then
  old=$(cat "$PIDFILE" 2>/dev/null)
  if [ -n "$old" ] && [ -r "/proc/$old/cmdline" ]; then
    cmd=$(tr '\0' ' ' < "/proc/$old/cmdline" 2>/dev/null)
    case "$cmd" in
      *"control.sh watch"*) kill "$old" 2>/dev/null ;;
    esac
  fi
  rm -f "$PIDFILE"
fi

sh "$MOD_DIR/scripts/control.sh" boot
exit 0
