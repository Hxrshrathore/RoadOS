param(
    [string]$Ip = "",
    [int]$Port = 5555,
    [switch]$UninstallRoadOS
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$BackupDir = Join-Path $Root "backup"

function Find-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    foreach ($p in @("$env:ANDROID_HOME\platform-tools\adb.exe", "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")) {
        if ($p -and (Test-Path $p)) { return $p }
    }
    throw "ADB not found."
}

$Adb = Find-Adb
if ($Ip -ne "") { & $Adb connect "$Ip`:$Port" }
$target = ((& $Adb devices) | Select-String "\s+device$" | Select-Object -First 1).ToString().Split()[0]
if (-not $target) { throw "No ADB device connected." }

$disabledFile = Join-Path $BackupDir "disabled-by-roados.txt"
$toEnable = @("com.android.launcher", "com.android.launchertheme", "com.nwd.statusbarbottom")
if (Test-Path $disabledFile) {
    $saved = Get-Content $disabledFile | Where-Object { $_ -and $_.Trim() -ne "" }
    if ($saved.Count -gt 0) { $toEnable = $saved }
}

Write-Host "Restoring stock packages on $target ..." -ForegroundColor Yellow
foreach ($pkg in $toEnable) {
    Write-Host "  Enabling $pkg ..."
    & $Adb -s $target shell pm enable $pkg 2>$null | Out-Null
}
& $Adb -s $target shell pm clear-package-preferred-activities com.roados.launcher 2>$null | Out-Null

if ($UninstallRoadOS) {
    foreach ($p in @("com.roados.launcher", "com.roados.obd", "com.roados.btmusic")) {
        Write-Host "  Uninstalling $p ..."
        & $Adb -s $target uninstall $p 2>$null | Out-Null
    }
}

Write-Host "Restored! Press HOME on the head unit (or reboot once for stock bars to reload)." -ForegroundColor Green
