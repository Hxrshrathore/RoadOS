# RoadOS AI Setup & Customization Guide

You are setting up **RoadOS** on the user's Android car head unit over ADB (Wi-Fi or USB), modeled on a reversible, zero-flashing setup flow.

## Core Principles

1. **Always back up first.** Save `pm list packages` and the current default launcher under `backup/` before disabling any stock package. Never run `pm uninstall -k --user 0` on unknown system components when `pm disable-user --user 0` works and is cleanly reversible via `scripts/restore.*`.
2. **Verify on real pixels.** After installing, launch each activity on the head unit (`am start -n ...`), run `screencap -p`, pull the screenshot, and inspect layout fit inside the stereo's usable viewport (for example `1280x502` above a stock dock, or `1280x720` full screen).
3. **Never touch bootloader / system partitions / factory MCU firmware.** RoadOS operates in user-space APK packages + safe ADB `appops` / `pm` flags.

## Step-by-Step Playbook

### 1. Environment & ADB Connection
- Locate `adb`, `python3`, `javac`, and Android SDK (`build-tools` + `platforms/android-34`).
- Connect to the head unit IP on port `5555` (e.g. `adb connect 192.168.29.4:5555`) or verify a single USB device in `adb devices`.
- If offline/timeout: confirm laptop and stereo are on the **same Wi-Fi hotspot**, and Wi-Fi ADB (`5555`) or USB debugging is active in Settings / Car Factory Settings.

### 2. Hardware & Software Discovery
Run read-only probes to inspect the unit:
- `adb shell getprop ro.product.model` and `ro.build.version.release`
- `adb shell wm size` and `wm density` (note any bottom dock height subtracting usable activity height)
- `adb shell pm list packages` -> look for:
  - CarPlay bridge: `com.zjinnova.zlink`, `cn.manstep.phonlink`, `gb.xxy.hr`
  - Navigation: `com.google.android.apps.maps`, `com.waze`
  - Stock launchers / bars: `com.android.launcher`, `com.android.launchertheme`, `com.nwd.statusbarbottom`
  - Bluetooth hardware service: `com.bt.bc03` (NWD/GOC stack) vs standard Android A2DP
  - MCU volume key check: `adb shell settings get system mcu_system_volume` (present on NWD/Allwinner CarKit units)
- `adb shell dumpsys bluetooth_manager` -> identify paired ELM327 MAC address if present.

### 3. Vehicle & Head Unit Customization (Before Build)
- **`roados-obd/src/com/roados/obd/WagonRK10bEngine.java`:** Adapt displacement (`ENGINE_DISPLACEMENT_L`), gear ratios, or throttle ADC min/max (`THROTTLE_RAW_MIN` / `MAX`) if the user has a different car or throttle sensor range. Fuel tank capacity (`35.0f` L) and service/odo parameters can also be customized in code or tuned directly from **Setup** in the app.
- **`roados-launcher/src/com/roados/launcher/LauncherActivity.java` & `DockOverlayService.java`:** Ensure CarPlay/Maps/Music package names match what Step 2 discovered on the user's stereo (`com.zjinnova.zlink`, `com.google.android.apps.maps`, etc.).

### 4. Build, Deploy & Grant Permissions
Run:
```bash
python scripts/build.py all
```
Then run the interactive/flag installer (`scripts/setup.ps1` on Windows or `scripts/setup.sh` on macOS/Linux) OR manually install `dist/*.apk` and grant:
- `appops set com.roados.launcher SYSTEM_ALERT_WINDOW allow`
- `pm grant com.roados.launcher android.permission.ACCESS_FINE_LOCATION`
- `pm grant com.roados.launcher android.permission.ACCESS_COARSE_LOCATION`
- Same location + Bluetooth permissions (`BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` on Android 12+) for `com.roados.obd` and `com.roados.btmusic`.
- `cmd package set-home-activity com.roados.launcher/.LauncherActivity`

### 5. Stock Cleanup & Verification
- Only disable `com.android.launcher`, `com.android.launchertheme`, or `com.nwd.statusbarbottom` (`pm disable-user --user 0 <pkg>`) after backing up to `backup/disabled-by-roados.txt`. Remind the user to reboot once if a persistent stock statusbar process remains resident in RAM until reboot.
- Launch `com.roados.launcher/.LauncherActivity`, `com.roados.obd/.MainActivity`, and `com.roados.btmusic/.MainActivity`; check `logcat -d -b crash` is empty and inspect screenshots visually.
