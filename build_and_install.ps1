$ErrorActionPreference = "Stop"

$ProjectRoot = $PSScriptRoot
$SdkRoot = if ($env:ANDROID_HOME) {
    $env:ANDROID_HOME
} elseif ($env:ANDROID_SDK_ROOT) {
    $env:ANDROID_SDK_ROOT
} else {
    $localProps = Join-Path $ProjectRoot "local.properties"
    if (Test-Path $localProps) {
        $sdkLine = Get-Content $localProps | Where-Object { $_ -match "^sdk\.dir=" } | Select-Object -First 1
        if ($sdkLine) {
            ($sdkLine -replace "^sdk\.dir=", "").Replace("\\", "\").Replace("\:", ":")
        }
    }
}

if (-not $SdkRoot -or -not (Test-Path $SdkRoot)) {
    throw "Android SDK not found. Set ANDROID_HOME, ANDROID_SDK_ROOT, or sdk.dir in local.properties."
}

$Adb = Join-Path $SdkRoot "platform-tools\adb.exe"
$BuildToolsDir = Get-ChildItem (Join-Path $SdkRoot "build-tools") -Directory | Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
$ApkSigner = Join-Path $BuildToolsDir.FullName "apksigner.bat"
$ApkPath = Join-Path $ProjectRoot "app\build\outputs\apk\release\app-release.apk"

$ConnectedDevices = (& $Adb devices) | Select-Object -Skip 1 | Where-Object { $_ -match "\sdevice$" }
if ($ConnectedDevices.Count -eq 0) { throw "No ADB device connected. Start wireless debugging and retry." }
$AdbDeviceArgs = @()
if ($env:ANDROID_SERIAL) {
    $AdbDeviceArgs = @("-s", $env:ANDROID_SERIAL)
} elseif ($ConnectedDevices.Count -gt 1) {
    throw "Multiple ADB devices; set ANDROID_SERIAL to one of:`n$($ConnectedDevices -join "`n")"
}

Push-Location $ProjectRoot
try {
    Write-Host "[1/5] Running unit tests (testDebugUnitTest)..." -ForegroundColor Cyan
    & "$ProjectRoot\gradlew.bat" testDebugUnitTest --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Unit tests failed with exit code $LASTEXITCODE" }

    Write-Host "[2/5] Running Android Lint (lintDebug)..." -ForegroundColor Cyan
    & "$ProjectRoot\gradlew.bat" lintDebug --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Lint failed with exit code $LASTEXITCODE" }

    Write-Host "[3/5] Building release APK (assembleRelease)..." -ForegroundColor Cyan
    & "$ProjectRoot\gradlew.bat" assembleRelease --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "assembleRelease failed with exit code $LASTEXITCODE" }

    if (-not (Test-Path $ApkPath)) { throw "Release APK not found at $ApkPath" }

    Write-Host "[4/5] Verifying APK v2/v3 signature via apksigner..." -ForegroundColor Cyan
    & $ApkSigner verify --verbose --print-certs $ApkPath
    if ($LASTEXITCODE -ne 0) { throw "apksigner verification failed with exit code $LASTEXITCODE" }

    Write-Host "[5/5] Installing release APK on connected device..." -ForegroundColor Cyan
    & $Adb @AdbDeviceArgs install -r $ApkPath
    if ($LASTEXITCODE -ne 0) { throw "adb install failed with exit code $LASTEXITCODE" }

    Write-Host "[DONE] DolphyX built, verified, and installed successfully." -ForegroundColor Green
}
finally {
    Pop-Location
}
