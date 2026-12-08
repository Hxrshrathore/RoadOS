#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BACKUP_DIR="$ROOT/backup"
IP=""
PORT="5555"
UNINSTALL=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --ip) IP="$2"; shift 2 ;;
    --port) PORT="$2"; shift 2 ;;
    --uninstall) UNINSTALL=1; shift ;;
    *) echo "Unknown option: $1"; exit 1 ;;
  esac
done

ADB=$(command -v adb || echo "$HOME/Android/Sdk/platform-tools/adb")
[[ -n "$IP" ]] && "$ADB" connect "${IP}:${PORT}"
TARGET=$("$ADB" devices | awk '/\tdevice$/ {print $1}' | head -n 1)
[[ -z "$TARGET" ]] && { echo "No ADB device connected."; exit 1; }

PKGS=("com.android.launcher" "com.android.launchertheme" "com.nwd.statusbarbottom")
if [[ -f "$BACKUP_DIR/disabled-by-roados.txt" ]]; then
  mapfile -t SAVED < "$BACKUP_DIR/disabled-by-roados.txt"
  [[ ${#SAVED[@]} -gt 0 ]] && PKGS=("${SAVED[@]}")
fi

for pkg in "${PKGS[@]}"; do
  [[ -z "$pkg" ]] && continue
  echo "Enabling $pkg ..."
  "$ADB" -s "$TARGET" shell pm enable "$pkg" >/dev/null 2>&1 || true
done

"$ADB" -s "$TARGET" shell pm clear-package-preferred-activities com.roados.launcher >/dev/null 2>&1 || true

if [[ "$UNINSTALL" -eq 1 ]]; then
  for pkg in com.roados.launcher com.roados.obd com.roados.btmusic; do
    "$ADB" -s "$TARGET" uninstall "$pkg" >/dev/null 2>&1 || true
  done
fi

echo "Restored! Reboot the stereo or press HOME to return to stock UI."
