# RoadOS — Apple-Inspired Open Suite for Android Car Stereos

Turn any sluggish, ad-cluttered Android head unit into a **minimalist CarPlay-Ultra-inspired cockpit** with live GPS maps, album-art Bluetooth audio, a floating glass dock, and 24×7 OBD-II ECU diagnostics — installed over Wi-Fi ADB without flashing firmware, with 100% reversible stock restore.

> Designed to be installed either **via your AI coding assistant** ([`PROMPT.md`](PROMPT.md)) or with **one setup script** ([`scripts/setup.ps1`](scripts/setup.ps1) / [`scripts/setup.sh`](scripts/setup.sh)) over local Wi-Fi or USB ADB.

---

## Screenshots

| RoadOS Home (Maps + Media/CarPlay + ECU) | RoadOS BT Music (Live Art & Volume) | RoadOS App Drawer |
| :---: | :---: | :---: |
| ![RoadOS Home](docs/screenshots/launcher-home.png) | ![RoadOS BT Music](docs/screenshots/bt-music.png) | ![RoadOS App Drawer](docs/screenshots/launcher-drawer.png) |

| CarPlay Ultra OBD Cockpit | Fuel Quantity, Economy & Trips | 24×7 Mechanic & Frame Data |
| :---: | :---: | :---: |
| ![RoadOS OBD Ultra](docs/screenshots/cockpit-ultra.png) | ![Fuel & Trips](docs/screenshots/obd-fuel-trips.png) | ![24x7 Mechanic](docs/screenshots/obd-mechanic.png) |

---

## The Problem We Are Solving

Aftermarket Android car stereos (especially Allwinner / Unisoc / NWD CarKit head units) usually suffer from the same four headaches:

1. **Cluttered, sluggish stock launchers** — giant generic speedometer GIFs, dead weather cards, and zero integration with real navigation or car telemetry.
2. **Broken Bluetooth music for non-CarPlay phones** — stock `btmusic` apps have outdated UIs, no album artwork, no MCU volume slider, and on `com.bt.bc03` / `goc_data` chipsets, duplicate audio socket threads frequently cause music to play 1–2 seconds and go silent.
3. **Basic OBD apps don't fit car stereos** — generic ELM327 apps require manual reconnects, show uncalibrated raw ADC values (e.g. `16%–75%` idle-to-WOT throttle or fake `24/35L` fuel guesses when the ECM has no float PID), and drop connections when other apps want OBD access.
4. **No unified car dashboard** — switching between Google Maps, CarPlay (`ZLink`), Bluetooth audio, and live engine health takes 4–5 taps while driving.

**RoadOS** solves all four cleanly in pure native Android Java (zero bloat frameworks, ~90–175 KB per APK).

---

## What RoadOS Installs

### 1. `roados-launcher/` — **RoadOS Home & Apple Glass Dock** (`com.roados.launcher`)
- **Live GPS Minimap Card:** Pulls real `GPS_PROVIDER` / `NETWORK_PROVIDER` coordinates + bearing, renders dark-filtered OpenStreetMap street tiles directly in-card (`LiveMapTileView`), resolves street/locality names via `Geocoder`, and provides 1-tap `Open Maps`, `Search`, and `Fuel Near` shortcuts to Google Maps.
- **Combined Media + CarPlay Hub:** Displays live **Album Art cover**, ambient color-tinted glass glow matching the cover art, scrolling track/artist metadata, animated equalizer bars, direct AVRCP + MediaKey `Prev` / `Play-Pause` / `Next` controls, Sound EQ launch, and a unified **`CarPlay` (`ZLink`) Connect** button.
- **Live Weather Card:** Auto-updates city/temperature/wind/humidity using Open-Meteo with a 3D Apple Weather illustration (tap to change city).
- **Live ECU Summary Card:** Polls `RoadOS OBD` via `ContentProvider` + broadcasts for Speed, Gear, RPM, Coolant, Battery Voltage, Fuel Economy, and Mechanic Score.
- **Apple Glass Bottom Dock (`DockOverlayService`) & App Drawer:** Persistent overlay dock with spring ease-out animations.

### 2. `roados-obd/` — **RoadOS OBD Ultra & 24×7 Mechanic** (`com.roados.obd`)
- **CarPlay Ultra Animated Cluster:** Radial gradient sector gauges with 56 precision perimeter ticks and machined needles (`ENGINE RPM`, `SPEED km/h`, `ENGINE LOAD %`), bottom crescent indicators (`TIMING`, `PK RPM`, `MAP`), **30-bar hash Throttle meter**, **pill-segmented Fuel tank bar**, live scrolling **RPM + Throttle spline telemetry graph**, and **Coolant / Battery micro-rings**. Tap RPM or Speed dial to cycle Ultra color themes.
- **Dual ELM327 Transport + TCP Bridge:** Connects automatically via Android `BluetoothSocket` RFCOMM **and** NWD `/dev/socket/goc_spp` serial bridge, plus exposes a local `127.0.0.1:35000` ELM327 TCP bridge for multi-app sharing.
- **Calibrated Telemetry & Estimator (`WagonRK10bEngine`):** Speed-density fuel flow & economy calculation (`km/L`, `L/h`, `DFCO`), RPM/speed gear ratio inference, calibrated pedal mapping (`16%–75%` raw OBD throttle mapped to `0%–100%`), Mode 01/02/03/04/06/07/09 ECU diagnostics, auto trip recording (`trips.json`), 35 L fuel tank tracker (`Low E 3L` / `Full 35L` / `+5L` / `+10L`), and 24×7 Mechanic Health scoring (`0–100%`).

### 3. `roados-btmusic/` — **RoadOS BT Music** (`com.roados.btmusic`)
- **Apple Music Dark Player (`1280×502` dock-safe viewport):** Binds directly to `com.bt.bc03/.BTService` (`com.bt.BTFeature` AIDL) and listens to `com.bt.ACTION_AVRCP_MUSIC_ID3` (with `Parcelable` `com.bt.BTDevice` support and media-key fallbacks).
- **Live HD Album Artwork & Ambient Backdrop:** Fetches `600×600` artwork via iTunes Search API + local LRU/disk cache (with procedural vinyl gradient offline fallback) and extracts the dominant cover color to smoothly animate the backdrop, wave visualizer (`WaveSpectrumView`), and segmented progress track (`SegmentedTrackBarView`).
- **Real MCU Hardware Master Volume Bar:** Reads & writes `mcu_system_volume` (`0–40`) via `ACTION_REQUEST_SET_SYSTEM_VOLUME` + interactive drag/tap volume slider (with standard `AudioManager` `STREAM_MUSIC` fallback on non-NWD stereos).
- **1-Tap BT Audio Recovery (`FIX AUDIO`):** Safely restarts stalled `com.bt.bc03` A2DP audio pipelines when `/dev/socket/goc_data` wedges.

---

## Supported Hardware & Prerequisites

### Compatible Head Units
- **Tested Hardware:** **Diamond 2K Android Head Unit** (`NWD / CarKit 8925`, Android 10, `1280×720` panel / `1280×502` above bottom bar, `com.bt.bc03` Bluetooth stack, `com.zjinnova.zlink` CarPlay, `/dev/socket/goc_spp` serial bridge) paired with a **generic Amazon ELM327 v2.1 Bluetooth OBD-II adapter** in a **Maruti Suzuki WagonR K10B (`CalID 33920-67LD*00002`)**.
- **Should Work On:** Most **Android 7.0–13+ aftermarket car stereos** (Allwinner T3/T5, Unisoc UIS7862/8581, MediaTek AC8227L/AC8257, FYT, Topway) running landscape displays (`1024×600` to `1920×720+`). Non-NWD units gracefully use standard Android Bluetooth RFCOMM, `AudioManager` media keys/volume, and `Accessibility/Overlay` dock controls.
- **Not Supported:** Non-Android factory OEM stereos (Linux-only / Toyota Entune / Hyundai ccNC / QNX / CarPlay-dongle-only screens without Android OS).

### Compatible OBD-II Adapters & Vehicles
- **Adapters:** Bluetooth Classic **ELM327 v1.5 or v2.1** (`00:00:00:...` / `OBDII` paired to the stereo).
- **Vehicles:** Tuned out of the box for **Maruti Suzuki WagonR K10B (998cc, 35L tank, calibrated 0111 throttle ADC)**, and easily configurable in the **Setup** tab (or [`WagonRK10bEngine.java`](roados-obd/src/com/roados/obd/WagonRK10bEngine.java)) for any OBD-II ISO 15765-4 / CAN petrol vehicle.

### PC Prerequisites
- PC and car stereo on the **same Wi-Fi network / mobile hotspot** (or USB-A to USB-A debugging cable).
- **Android Platform-Tools (`adb`)**, **Python 3.8+**, **JDK 11–20**, and **Android SDK Platform 34 + Build-Tools 34.0.0** (standard Android Studio SDK install — `scripts/build.py` auto-detects paths on Windows, macOS, and Linux).
- On the car stereo: enable **USB / Network Debugging** (`Settings → System → About → tap Build number 7 times → Developer options`, or inside your head unit's Factory Settings).

---

## Quick Start

### Option A: AI-Assistant Setup (Recommended)

Open this repository in **Claude Code**, **Antigravity**, or **Cursor**, copy the contents of [`PROMPT.md`](PROMPT.md), fill in your car's IP and specs, and paste it into your assistant.

The assistant will:
1. Auto-connect to your head unit over Wi-Fi ADB (`adb connect <IP>:5555`).
2. Probe your screen resolution, CarPlay/Maps apps, BT hardware stack, and paired OBD MAC address.
3. Back up your installed packages into `backup/`.
4. Tune vehicle/launcher settings, compile all 3 APKs cleanly (`scripts/build.py`), install them, and grant overlay + GPS + Bluetooth permissions.
5. Set `RoadOS Home` as default launcher and safely verify screenshots.

### Option B: One-Command Script Installer

**Windows (PowerShell):**
```powershell
git clone https://github.com/Hxrshrathore/RoadOS
cd android-stereo
.\scripts\setup.ps1 -Ip 192.168.29.4
```

**macOS / Linux:**
```bash
git clone https://github.com/Hxrshrathore/RoadOS
cd android-stereo
chmod +x scripts/*.sh
./scripts/setup.sh --ip 192.168.29.4
```

**Build APKs Only (Without Installing):**
```bash
python scripts/build.py all
# Outputs signed APKs to dist/roados-launcher.apk, dist/roados-obd.apk, dist/roados-btmusic.apk
```

---

## Configuration Tips After First Launch

1. **OBD Tank & Odometer Calibration:** Open **RoadOS OBD → Setup** to enter your true Odometer (`km`) and MAC if auto-detection isn't used, and use **Fuel & Trips → Low E (3L) / Full Tank (35L) / +5L / +10L** to sync the tank computer on refuels (Suzuki K10B ECMs do not expose the dashboard float level over standard PID `012F`).
2. **Stock Bottom Bar Unload:** If `com.nwd.statusbarbottom` was disabled during setup (`pm disable-user --user 0 com.nwd.statusbarbottom`), perform **one stereo reboot** (or ACC off/on) so the cached stock bar process exits and `DockOverlayService` takes over cleanly.
3. **Weather City:** Tap the Weather card on **RoadOS Home** to auto-detect location or pin any city manually.

---

## 100% Reversible Stock Restore

Nothing is deleted from your stereo firmware. Every disabled stock package is recorded in `backup/disabled-by-roados.txt`. To return everything to factory stock at any time:

**Windows:**
```powershell
.\scripts\restore.ps1 -Ip 192.168.29.4
# Add -UninstallRoadOS if you also want to remove the RoadOS APKs
```

**macOS / Linux:**
```bash
./scripts/restore.sh --ip 192.168.29.4
# Add --uninstall if you also want to remove the RoadOS APKs
```

---

## Repository Structure

```text
android-stereo/
├── README.md                 # Project overview, hardware matrix, quick start
├── PROMPT.md                 # Copy-paste prompt for AI-assisted setup
├── CLAUDE.md                 # AI assistant instructions & device probing guide
├── LICENSE                   # MIT License
├── scripts/
│   ├── build.py              # Cross-platform aapt2/javac/d8/apksigner builder
│   ├── setup.ps1 / setup.sh  # Interactive ADB connector, backup, build & deploy
│   └── restore.ps1 / .sh     # 1-click reversible stock launcher restore
├── roados-launcher/          # RoadOS Home Bento Launcher + Live GPS Map + Glass Dock
├── roados-obd/               # CarPlay Ultra ECU Cockpit, Fuel/Trips & 24x7 Mechanic
├── roados-btmusic/           # Apple Music BT A2DP Player, HD Art & MCU Volume
└── docs/screenshots/         # Real captured head-unit screenshots
```

## License

Released under the [MIT License](LICENSE).
