# DeepChat one-command APK builder (Windows PowerShell 5.1+)
#
# What it does:
#   1. downloads a JDK 17 (required by the Android Gradle Plugin 8.x)
#   2. downloads the Android command-line tools and installs platform 34 + build-tools 34
#   3. downloads Gradle 8.7
#   4. runs "gradle assembleRelease" and copies the APK to <Root>\DeepChat.apk
#
# Usage (normal PowerShell window, NOT necessarily admin):
#   powershell -ExecutionPolicy Bypass -File .\build-apk.ps1
#   powershell -ExecutionPolicy Bypass -File .\build-apk.ps1 -Root D:\AndroidBuild
#
# Total download is roughly 1 GB. Nothing is written outside <Root>.
# Every step is skipped when its result already exists, so re-running is safe.

param(
    [string]$Root = 'D:\AndroidBuild',
    [string]$Project = $PSScriptRoot
)

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$ProgressPreference = 'SilentlyContinue'   # makes Invoke-WebRequest much faster

function Say($m)  { Write-Host ""; Write-Host "=== $m ===" -ForegroundColor Cyan }
function Info($m) { Write-Host "    $m" -ForegroundColor Gray }
function Warn($m) { Write-Host "WARN: $m" -ForegroundColor Yellow }
function Fail($m) {
    Write-Host ""
    Write-Host "ERROR: $m" -ForegroundColor Red
    Write-Host "If it is a download problem, open the URL in a browser, download the file"
    Write-Host "manually into :  $Root\_cache"
    Read-Host "Press Enter to exit"
    exit 1
}

function Get-File($url, $name) {
    $cache = Join-Path $Root '_cache'
    New-Item -ItemType Directory -Force -Path $cache | Out-Null
    $dest = Join-Path $cache $name
    if ((Test-Path $dest) -and ((Get-Item $dest).Length -gt 1MB)) {
        Info "cached: $name"
        return $dest
    }
    Info "downloading $name"
    $tmp = "$dest.part"
    if (Test-Path $tmp) { Remove-Item $tmp -Force }
    try {
        Invoke-WebRequest -Uri $url -OutFile $tmp -UseBasicParsing -TimeoutSec 900
    } catch {
        Warn "Invoke-WebRequest failed ($($_.Exception.Message)); retrying with curl.exe"
        & curl.exe -L --retry 3 --retry-delay 2 --max-time 3600 -o "$tmp" $url
        if ($LASTEXITCODE -ne 0) { Fail "could not download $url" }
    }
    if (-not (Test-Path $tmp) -or (Get-Item $tmp).Length -lt 1MB) {
        Fail "downloaded file is too small: $url"
    }
    Move-Item $tmp $dest -Force
    Info "saved $name ($([math]::Round((Get-Item $dest).Length/1MB,0)) MB)"
    return $dest
}

function Unzip($zip, $dest) {
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    $tar = Join-Path $env:SystemRoot 'system32\tar.exe'
    if (Test-Path $tar) {
        & $tar -xf $zip -C $dest
        if ($LASTEXITCODE -eq 0) { return }
        Warn "tar failed, falling back to Expand-Archive"
    }
    Expand-Archive -Path $zip -DestinationPath $dest -Force
}

# ---------------------------------------------------------------- 0. checks
Say "Checking prerequisites"
if (-not (Test-Path $Project)) { Fail "project folder not found: $Project" }
if (-not (Test-Path (Join-Path $Project 'app\build.gradle'))) {
    Fail "this script must sit in the DeepChat folder (app\build.gradle was not found)"
}
New-Item -ItemType Directory -Force -Path $Root | Out-Null
Info "install root : $Root"
Info "project      : $Project"

# ---------------------------------------------------------------- 1. JDK 17
Say "JDK 17"
$jdkHome = Join-Path $Root 'jdk'
$javac = Get-ChildItem -Path $jdkHome -Filter 'javac.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $javac) {
    $zip = Get-File 'https://aka.ms/download-jdk/microsoft-jdk-17-windows-x64.zip' 'microsoft-jdk-17-windows-x64.zip'
    Info "extracting JDK"
    Unzip $zip $jdkHome
    $javac = Get-ChildItem -Path $jdkHome -Filter 'javac.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
}
if (-not $javac) { Fail "javac.exe not found after extracting the JDK" }
$env:JAVA_HOME = Split-Path (Split-Path $javac.FullName -Parent) -Parent
Info "JAVA_HOME = $env:JAVA_HOME"

# ---------------------------------------------------------------- 2. Android SDK
Say "Android SDK"
$sdk = Join-Path $Root 'sdk'
$sdkManager = Join-Path $sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
if (-not (Test-Path $sdkManager)) {
    $zip = Get-File 'https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip' 'commandlinetools-win.zip'
    $tmp = Join-Path $Root '_cmdline_tmp'
    if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
    Unzip $zip $tmp
    New-Item -ItemType Directory -Force -Path (Join-Path $sdk 'cmdline-tools') | Out-Null
    if (Test-Path (Join-Path $sdk 'cmdline-tools\latest')) { Remove-Item (Join-Path $sdk 'cmdline-tools\latest') -Recurse -Force }
    Move-Item (Join-Path $tmp 'cmdline-tools') (Join-Path $sdk 'cmdline-tools\latest')
    Remove-Item $tmp -Recurse -Force
}
if (-not (Test-Path $sdkManager)) { Fail "sdkmanager.bat not found at $sdkManager" }

Info "accepting SDK licenses"
$yes = @(); 1..30 | ForEach-Object { $yes += 'y' }
$yes -join "`r`n" | & $sdkManager --sdk_root="$sdk" --licenses 2>&1 | Out-Null

Info "installing platform 34 / build-tools 34 / platform-tools (about 200 MB)"
& $sdkManager --sdk_root="$sdk" 'platform-tools' 'platforms;android-34' 'build-tools;34.0.0' 2>&1 |
    ForEach-Object { if ($_ -match '\[=+') { } else { Write-Host "    $_" -ForegroundColor DarkGray } }
if ($LASTEXITCODE -ne 0) { Warn "sdkmanager reported an error, trying to continue anyway" }
if (-not (Test-Path (Join-Path $sdk 'platforms\android-34'))) { Fail "platform android-34 was not installed" }

# ---------------------------------------------------------------- 3. Gradle
Say "Gradle 8.7"
$gradleHome = Join-Path $Root 'gradle'
$gradleBat = Get-ChildItem -Path $gradleHome -Filter 'gradle.bat' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $gradleBat) {
    $zip = Get-File 'https://services.gradle.org/distributions/gradle-8.7-bin.zip' 'gradle-8.7-bin.zip'
    Unzip $zip $gradleHome
    $gradleBat = Get-ChildItem -Path $gradleHome -Filter 'gradle.bat' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
}
if (-not $gradleBat) { Fail "gradle.bat not found after extracting Gradle" }
Info "gradle = $($gradleBat.FullName)"

# ---------------------------------------------------------------- 4. local.properties
Say "Writing local.properties"
$localProps = Join-Path $Project 'local.properties'
$sdkDirForProps = ($sdk -replace '\\', '/')
Set-Content -Path $localProps -Value "sdk.dir=$sdkDirForProps" -Encoding ASCII
Info "sdk.dir=$sdkDirForProps"

# ---------------------------------------------------------------- 5. build
Say "Building (first run downloads Gradle dependencies, please wait)"
Push-Location $Project
try {
    & $gradleBat assembleRelease --no-daemon --stacktrace
    $code = $LASTEXITCODE
} finally {
    Pop-Location
}
if ($code -ne 0) { Fail "gradle assembleRelease failed, see the log above" }

$apk = Get-ChildItem -Path (Join-Path $Project 'app\build\outputs\apk\release') -Filter '*.apk' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $apk) { Fail "build succeeded but no APK was found" }

$out = Join-Path $Root 'DeepChat.apk'
Copy-Item $apk.FullName $out -Force
Say "DONE"
Write-Host "APK : $out" -ForegroundColor Green
Write-Host "size: $([math]::Round((Get-Item $out).Length/1MB,1)) MB" -ForegroundColor Green
Write-Host ""
Write-Host "Copy it to the phone and install (allow 'unknown sources')."
Start-Process explorer.exe -ArgumentList "/select,`"$out`""
