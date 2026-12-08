param(
    [string]$Ip = "",
    [int]$Port = 5555,
    [switch]$SkipBuild,
    [switch]$KeepStockLauncher,
    [switch]$Yes
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$BackupDir = Join-Path $Root "backup"
New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null

function Find-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        "$env:ANDROID_HOME\platform-tools\adb.exe",
        "$env:ANDROID_SDK_ROOT\platform-tools\adb.exe",
        "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    )
    foreach ($p in $candidates) {
        if ($p -and (Test-Path $p)) { return $p }
    }
    throw "ADB not found. Install Android Platform-Tools or set ANDROID_HOME."
}

$Adb = Find-Adb
Write-Host ""
Write-Host "===============================================" -ForegroundColor Cyan
Write-Host "  RoadOS - Android Head Unit Setup Installer" -ForegroundColor Cyan
Write-Host "===============================================" -ForegroundColor Cyan
Write-Host "Using ADB: $Adb"

# 1. Connect over Wi-Fi ADB or detect existing USB device
$target = ""
if ($Ip -ne "") {
    $endpoint = "$Ip`:$Port"
    Write-Host "[1/6] Connecting to head unit at $endpoint ..." -ForegroundColor Yellow
    & $Adb connect $endpoint
    $target = $endpoint
} else {
    $lines = (& $Adb devices) | Select-String "\s+device$"
    if ($lines.Count -eq 1) {
        $target = ($lines[0].ToString() -split "\s+")[0]
        Write-Host "[1/6] Found connected ADB device: $target" -ForegroundColor Green
    } else {
        $inputIp = Read-Host "Enter your car stereo Wi-Fi IP (e.g. 192.168.29.4, or blank to abort)"
        if ([string]::IsNullOrWhiteSpace($inputIp)) { throw "No ADB device selected." }
        $endpoint = "$($inputIp.Trim()):$Port"
        & $Adb connect $endpoint
        $target = $endpoint
    }
}

$adbArgs = @("-s", $target)

# Verify device responsive
$model = (& $Adb @adbArgs shell getprop ro.product.model).Trim()
$androidVer = (& $Adb @adbArgs shell getprop ro.build.version.release).Trim()
$wmSize = (& $Adb @adbArgs shell wm size).Trim()
if ([string]::IsNullOrWhiteSpace($model)) {
    throw "Unable to communicate with $target. Accept 'Allow USB debugging' on the stereo screen and retry."
}
Write-Host "Connected: $model | Android $androidVer | $wmSize" -ForegroundColor Green

# 2. Hardware probe & reversible backup
Write-Host "[2/6] Backing up current launcher & packages to backup/ ..." -ForegroundColor Yellow
$pkgs = & $Adb @adbArgs shell pm list packages
$pkgs | Out-File -Encoding utf8 (Join-Path $BackupDir "packages-backup.txt")
& $Adb @adbArgs shell cmd shortcut get-default-launcher 2>$null | Out-File -Encoding utf8 (Join-Path $BackupDir "home-before.txt")

$hasCarPlay = ($pkgs | Select-String "com.zjinnova.zlink") -ne $null
$hasMaps = ($pkgs | Select-String "com.google.android.apps.maps") -ne $null
$hasBc03 = ($pkgs | Select-String "com.bt.bc03") -ne $null
Write-Host "  Hardware capabilities -> CarPlay (ZLink): $hasCarPlay | Google Maps: $hasMaps | NWD BC03 BT: $hasBc03"

# 3. Build APKs
if (-not $SkipBuild) {
    Write-Host "[3/6] Compiling & signing RoadOS APKs (Launcher, OBD Ultra, BT Music) ..." -ForegroundColor Yellow
    python (Join-Path $Root "scripts\build.py") all
    if ($LASTEXITCODE -ne 0) { throw "Build failed." }
} else {
    Write-Host "[3/6] Skipping build (-SkipBuild)." -ForegroundColor DarkGray
}

# 4. Install all 3 APKs
Write-Host "[4/6] Installing RoadOS APKs onto $target ..." -ForegroundColor Yellow
$apks = @(
    (Join-Path $Root "dist\roados-launcher.apk"),
    (Join-Path $Root "dist\roados-obd.apk"),
    (Join-Path $Root "dist\roados-btmusic.apk")
)
foreach ($apk in $apks) {
    if (-not (Test-Path $apk)) { throw "Missing built APK: $apk" }
    Write-Host "  Installing $(Split-Path -Leaf $apk) ..."
    & $Adb @adbArgs install -r $apk
    if ($LASTEXITCODE -ne 0) { throw "Install failed for $apk" }
}

# 5. Grant permissions seamlessly
Write-Host "[5/6] Granting overlay, location, and Bluetooth permissions ..." -ForegroundColor Yellow
$permCmds = @(
    "appops set com.roados.launcher SYSTEM_ALERT_WINDOW allow",
    "pm grant com.roados.launcher android.permission.ACCESS_FINE_LOCATION",
    "pm grant com.roados.launcher android.permission.ACCESS_COARSE_LOCATION",
    "pm grant com.roados.obd android.permission.ACCESS_FINE_LOCATION",
    "pm grant com.roados.obd android.permission.ACCESS_COARSE_LOCATION",
    "pm grant com.roados.obd android.permission.BLUETOOTH_CONNECT",
    "pm grant com.roados.obd android.permission.BLUETOOTH_SCAN",
    "pm grant com.roados.btmusic android.permission.BLUETOOTH_CONNECT"
)
foreach ($c in $permCmds) {
    & $Adb @adbArgs shell $c 2>$null | Out-Null
}

# 6. Set default launcher & safely disable stock clutter
Write-Host "[6/6] Configuring RoadOS Home as default launcher ..." -ForegroundColor Yellow
& $Adb @adbArgs shell cmd package set-home-activity com.roados.launcher/.LauncherActivity 2>$null | Out-Null

$disabledFile = Join-Path $BackupDir "disabled-by-roados.txt"
$disabledList = @()

if (-not $KeepStockLauncher) {
    $confirm = "y"
    if (-not $Yes) {
        $confirm = Read-Host "Safely disable stock launcher/bottom bar (100% reversible via restore.ps1)? [y/N]"
    }
    if ($confirm -match "^[yY]$") {
        $stockCandidates = @(
            "com.android.launcher",
            "com.android.launchertheme",
            "com.nwd.statusbarbottom"
        )
        foreach ($pkg in $stockCandidates) {
            if ($pkgs | Select-String -SimpleMatch "package:$pkg") {
                Write-Host "  Disabling (--user 0): $pkg"
                & $Adb @adbArgs shell pm disable-user --user 0 $pkg
                $disabledList += $pkg
            }
        }
    }
}
$disabledList | Out-File -Encoding utf8 $disabledFile

Write-Host "Launching RoadOS Home & OBD service ..." -ForegroundColor Cyan
& $Adb @adbArgs shell am start-foreground-service -n com.roados.obd/.RoadObdService 2>$null | Out-Null
& $Adb @adbArgs shell am start -n com.roados.launcher/.LauncherActivity | Out-Null

Write-Host ""
Write-Host "Setup complete!" -ForegroundColor Green
Write-Host "  - Open RoadOS OBD -> Setup tab to configure your OBD MAC & Fuel Tank."
Write-Host "  - If a stock bottom bar is still cached in memory, reboot the head unit once."
Write-Host "  - Run .\scripts\restore.ps1 anytime to revert to the stock stereo launcher."
