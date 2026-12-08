I want to set up **RoadOS** on my Android car stereo (`roados-launcher`, `roados-obd`, and `roados-btmusic`). Follow `CLAUDE.md` in this repository.

Here is my setup:
- **Head unit Wi-Fi IP:** `<e.g. 192.168.29.4>` (or `USB`)
- **Car make / model / year:** `<e.g. Maruti WagonR K10B 2012 / Honda City / ...>`
- **Engine displacement (cc) & Fuel tank (L):** `<e.g. 998cc, 35L>`
- **Current odometer (km):** `<e.g. 33168>`
- **Preferred CarPlay / Android Auto app:** `<e.g. ZLink / AutoKit / Headunit Reloaded>`
- **Bluetooth OBD-II adapter MAC (if known):** `<optional — auto-detect if blank>`
- **Apps I want on Home / Dock:** `<Google Maps, Spotify, BT Music, CarPlay, RoadOS OBD>`

Please:
1. Check prerequisites (`adb`, `python`, JDK, Android SDK) and connect to my head unit over ADB.
2. Inspect my stereo hardware (`wm size`, `pm list packages`, BT stack `com.bt.bc03` vs standard Android, GPS & paired OBD devices) and back up existing packages before changing anything.
3. Tune the vehicle profile (displacement, fuel tank capacity, throttle ADC bounds if needed, CarPlay/Maps package names) and build all APKs using `python scripts/build.py`.
4. Install all three apps, grant overlay (`SYSTEM_ALERT_WINDOW`), location, and Bluetooth permissions, set `RoadOS Home` as default launcher, and verify screenshots over `adb screencap`.
5. Keep everything 100% reversible so `scripts/restore.ps1` or `scripts/restore.sh` restores stock anytime.
