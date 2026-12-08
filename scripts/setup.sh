#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BACKUP_DIR="$ROOT/backup"
mkdir -p "$BACKUP_DIR"

IP=""
PORT="5555"
SKIP_BUILD=0
KEEP_STOCK=0
AUTO_YES=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --ip) IP="$2"; shift 2 ;;
    --port) PORT="$2"; shift 2 ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    --keep-stock) KEEP_STOCK=1; shift ;;
    -y|--yes) AUTO_YES=1; shift ;;
    *) echo "Unknown option: $1"; exit 1 ;;
  esac
done

find_adb() {
  if command -v adb >/dev/null 2>&1; then
    command -v adb
    return
  fi
  for p in "${ANDROID_HOME:-}/platform-tools/adb" "${ANDROID_SDK_ROOT:-}/platform-tools/adb" \
           "$HOME/Library/Android/sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb"; do
    if [[ -x "$p" ]]; then
      echo "$p"
      return
    fi
  done
  echo "ADB not found. Install Android Platform-Tools or set ANDROID_HOME." >&2
  exit 1
}

ADB="$(find_adb)"
echo "==============================================="
echo "  RoadOS - Android Head Unit Setup Installer"
echo "==============================================="
echo "Using ADB: $ADB"

TARGET=""
if [[ -n "$IP" ]]; then
  ENDPOINT="${IP}:${PORT}"
  echo "[1/6] Connecting to $ENDPOINT ..."
  "$ADB" connect "$ENDPOINT"
  TARGET="$ENDPOINT"
else
  DEV_LINE=$("$ADB" devices | awk '/\tdevice$/ {print $1}' | head -n 1 || true)
  if [[ -n "$DEV_LINE" ]]; then
    TARGET="$DEV_LINE"
    echo "[1/6] Found connected ADB device: $TARGET"
  else
    read -rp "Enter car stereo Wi-Fi IP (e.g. 192.168.29.4): " INPUT_IP
    [[ -z "$INPUT_IP" ]] && { echo "Aborted."; exit 1; }
    ENDPOINT="${INPUT_IP}:${PORT}"
    "$ADB" connect "$ENDPOINT"
    TARGET="$ENDPOINT"
  fi
fi

MODEL=$("$ADB" -s "$TARGET" shell getprop ro.product.model | tr -d '\r')
VER=$("$ADB" -s "$TARGET" shell getprop ro.build.version.release | tr -d '\r')
RES=$("$ADB" -s "$TARGET" shell wm size | tr -d '\r')
[[ -z "$MODEL" ]] && { echo "Cannot talk to $TARGET. Accept ADB prompt on stereo screen."; exit 1; }
echo "Connected: $MODEL | Android $VER | $RES"

echo "[2/6] Backing up package state to backup/ ..."
"$ADB" -s "$TARGET" shell pm list packages | tr -d '\r' > "$BACKUP_DIR/packages-backup.txt"
"$ADB" -s "$TARGET" shell cmd shortcut get-default-launcher 2>/dev/null | tr -d '\r' > "$BACKUP_DIR/home-before.txt" || true

if [[ "$SKIP_BUILD" -eq 0 ]]; then
  echo "[3/6] Compiling & signing RoadOS APKs ..."
  python3 "$ROOT/scripts/build.py" all
else
  echo "[3/6] Skipping build (--skip-build)."
fi

echo "[4/6] Installing RoadOS APKs ..."
for apk in "$ROOT/dist/roados-launcher.apk" "$ROOT/dist/roados-obd.apk" "$ROOT/dist/roados-btmusic.apk"; do
  [[ ! -f "$apk" ]] && { echo "Missing $apk"; exit 1; }
  echo "  Installing $(basename "$apk") ..."
  "$ADB" -s "$TARGET" install -r "$apk"
done

echo "[5/6] Granting permissions ..."
for cmd in \
  "appops set com.roados.launcher SYSTEM_ALERT_WINDOW allow" \
  "pm grant com.roados.launcher android.permission.ACCESS_FINE_LOCATION" \
  "pm grant com.roados.launcher android.permission.ACCESS_COARSE_LOCATION" \
  "pm grant com.roados.obd android.permission.ACCESS_FINE_LOCATION" \
  "pm grant com.roados.obd android.permission.ACCESS_COARSE_LOCATION" \
  "pm grant com.roados.obd android.permission.BLUETOOTH_CONNECT" \
  "pm grant com.roados.obd android.permission.BLUETOOTH_SCAN" \
  "pm grant com.roados.btmusic android.permission.BLUETOOTH_CONNECT"; do
  "$ADB" -s "$TARGET" shell "$cmd" >/dev/null 2>&1 || true
done

echo "[6/6] Setting RoadOS Home as default launcher ..."
"$ADB" -s "$TARGET" shell cmd package set-home-activity com.roados.launcher/.LauncherActivity >/dev/null 2>&1 || true

DISABLED_FILE="$BACKUP_DIR/disabled-by-roados.txt"
: > "$DISABLED_FILE"
if [[ "$KEEP_STOCK" -eq 0 ]]; then
  CONFIRM="n"
  if [[ "$AUTO_YES" -eq 1 ]]; then
    CONFIRM="y"
  else
    read -rp "Safely disable stock launcher/bottom bar (reversible via restore.sh)? [y/N]: " CONFIRM
  fi
  if [[ "$CONFIRM" =~ ^[Yy]$ ]]; then
    for pkg in com.android.launcher com.android.launchertheme com.nwd.statusbarbottom; do
      if grep -Fxq "package:$pkg" "$BACKUP_DIR/packages-backup.txt"; then
        echo "  Disabling (--user 0): $pkg"
        "$ADB" -s "$TARGET" shell pm disable-user --user 0 "$pkg"
        echo "$pkg" >> "$DISABLED_FILE"
      fi
    done
  fi
fi

"$ADB" -s "$TARGET" shell am start-foreground-service -n com.roados.obd/.RoadObdService >/dev/null 2>&1 || true
"$ADB" -s "$TARGET" shell am start -n com.roados.launcher/.LauncherActivity >/dev/null

echo ""
echo "Setup complete! Run ./scripts/restore.sh anytime to revert cleanly."
