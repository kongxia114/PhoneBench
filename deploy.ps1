# deploy.ps1 - 安装并启动 APK（需要手机开启 USB 调试或模拟器已运行）
#
# 用法：
#   .\deploy.ps1                 # 安装 debug APK 并启动
#   .\deploy.ps1 -Launch:$false  # 只安装不启动
#   .\deploy.ps1 -Release        # 安装 release APK

[CmdletBinding()]
param(
    [switch]$Release,
    [bool]$Launch = $true
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$adb = 'C:\Program Files (x86)\Android\android-sdk\platform-tools\adb.exe'
$pattern = if ($Release) { 'app\build\outputs\apk\release\*.apk' } else { 'app\build\outputs\apk\debug\*.apk' }

if (-not (Test-Path $adb)) { throw "adb not found: $adb" }

$apk = Get-ChildItem (Join-Path $root $pattern) -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $apk) { throw "APK not found, run .\build.ps1 first" }

$devices = & $adb devices | Select-String -Pattern '\tdevice$'
if (-not $devices) { throw "No device/emulator connected (adb devices)" }

Write-Host "==> Installing $($apk.Name)" -ForegroundColor Cyan
& $adb install -r $apk.FullName
if ($LASTEXITCODE -ne 0) { throw "adb install failed" }

if ($Launch) {
    Write-Host "==> Starting com.cpustress/.MainActivity" -ForegroundColor Cyan
    & $adb shell am start -n com.cpustress/.MainActivity
}
