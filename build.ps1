# build.ps1 - 一键编译：C++ 原生库 + APK
#
# 用法：
#   .\build.ps1                 # 编译 arm64-v8a + x86_64 的 .so，再打 debug APK
#   .\build.ps1 -Config Release # Release 原生库 + release APK
#   .\build.ps1 -SkipApk        # 只编译原生库
#   .\build.ps1 -Abis ARM64,x64 # 指定 ABI（ARM=armeabi-v7a，ARM64=arm64-v8a）

[CmdletBinding()]
param(
    [ValidateSet('Debug', 'Release')]
    [string]$Config = 'Debug',

    [string[]]$Abis = @('ARM64', 'x64'),

    [switch]$SkipApk
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$msbuild = 'C:\Program Files\Microsoft Visual Studio\18\Community\MSBuild\Current\Bin\amd64\MSBuild.exe'
$jdk = 'C:\Program Files\Android\openjdk\jdk-21.0.8'
$nativeProject = Join-Path $root 'native\CpuStressTest.Native.vcxproj'

if (-not (Test-Path $msbuild)) { throw "MSBuild not found: $msbuild" }
if (-not (Test-Path $jdk)) { throw "JDK 21 not found: $jdk" }

$env:JAVA_HOME = $jdk

foreach ($abi in $Abis) {
    Write-Host "==> Building native lib for $abi ($Config)" -ForegroundColor Cyan
    & $msbuild $nativeProject "/p:Configuration=$Config" "/p:Platform=$abi" /v:m /nologo
    if ($LASTEXITCODE -ne 0) { throw "Native build failed for $abi" }
}

if (-not $SkipApk) {
    $task = if ($Config -eq 'Release') { ':app:assembleRelease' } else { ':app:assembleDebug' }
    Write-Host "==> Running Gradle $task" -ForegroundColor Cyan
    Push-Location $root
    try {
        & (Join-Path $root 'gradlew.bat') $task --console=plain
        if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }
    } finally {
        Pop-Location
    }
    $apk = Get-ChildItem (Join-Path $root 'app\build\outputs\apk') -Recurse -Filter '*.apk' |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($apk) { Write-Host "APK: $($apk.FullName)" -ForegroundColor Green }
}
