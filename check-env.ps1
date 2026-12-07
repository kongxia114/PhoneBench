# check-env.ps1 - 检查 Android 开发环境是否齐全（重启后先跑这个）
#
# 用法：.\check-env.ps1

$ErrorActionPreference = 'Continue'

$checks = @(
    @{ Name = 'Visual Studio 2026 (MSBuild)'; Path = 'C:\Program Files\Microsoft Visual Studio\18\Community\MSBuild\Current\Bin\amd64\MSBuild.exe' },
    @{ Name = 'Android SDK (platform-tools\adb)'; Path = 'C:\Program Files (x86)\Android\android-sdk\platform-tools\adb.exe' },
    @{ Name = 'Android SDK build-tools 37'; Path = 'C:\Program Files (x86)\Android\android-sdk\build-tools\37.0.0' },
    @{ Name = 'Android platform 36'; Path = 'C:\Program Files (x86)\Android\android-sdk\platforms\android-36' },
    @{ Name = 'Android NDK r27c'; Path = 'C:\Program Files (x86)\Android\AndroidNDK\android-ndk-r27c\ndk-build.cmd' },
    @{ Name = 'OpenJDK 21 (VS bundled)'; Path = 'C:\Program Files\Android\openjdk\jdk-21.0.8\bin\java.exe' },
    @{ Name = 'Gradle wrapper'; Path = (Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) 'gradlew.bat') }
)

$failed = 0
foreach ($c in $checks) {
    if (Test-Path $c.Path) {
        Write-Host ("[ OK ] {0}" -f $c.Name) -ForegroundColor Green
    } else {
        Write-Host ("[FAIL] {0}`n       {1}" -f $c.Name, $c.Path) -ForegroundColor Red
        $failed++
    }
}

Write-Host ''
Write-Host '--- Versions ---'
$adb = 'C:\Program Files (x86)\Android\android-sdk\platform-tools\adb.exe'
if (Test-Path $adb) {
    (& $adb version 2>&1 | Select-Object -First 1) | ForEach-Object { Write-Host $_ }
    Write-Host '--- Connected devices ---'
    & $adb devices
}

if ($failed -gt 0) {
    Write-Host ''
    Write-Host "$failed item(s) missing. Check VS Installer workload 'Mobile development with C++'." -ForegroundColor Yellow
    exit 1
}
Write-Host ''
Write-Host 'Environment looks good.' -ForegroundColor Green
