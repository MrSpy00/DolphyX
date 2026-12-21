# Testing & Verification

## Automated tests

```powershell
.\gradlew.bat testDebugUnitTest --no-daemon --console=plain
```

**Result (2.4.0):** 96/96 passing, 0 failures, 0 skipped.

**Lint:** `lintDebug` 0 errors, 46 warnings (dependency updates, documented cleartext base config, battery-optimisation info).

**Emulator verification (21 Dec 2026, v2.4.0):** the `Medium_Phone_API_37.0` emulator opened all 17
routes on both the debug build and the R8-minified signed release — 0 fatal exceptions. Checked in
the UI: NFC unavailable state disables Read/Write/Emulate while Vault stays usable; LAN without a
network shows an explicit error and disabled scan; Cast discovery reports its result and the stop
action appears while running; plugins loading/refresh and the reworked plugin cards render cleanly.

**Device verification (10 Dec 2026, v2.3.0):** 14 routes opened on Honor Magic `PTP-N49`
(Android 17 / API 37) at 100% and 130% system font scale, in Turkish and English, dark and
light themes. No fatal exceptions.

Interaction checks run on the same build:

| Check | Method | Result |
| :--- | :--- | :--- |
| Dock navigation | Tapped each slot in order (Bluetooth → İşlevler → Ayarlar) | Correct screen every time |
| NFC segmented tabs | Tapped Oku / Yaz / Emüle / Kasa and asserted tab body | Correct body each time |
| IR segmented tabs | Tapped Gözat / Evrensel / Favoriler / Özel | Correct body each time |
| Tools catalogue | Tapped every row from the first screen and after scrolling | All rows reached their route |
| Theme switch | Tapped Sistem / Koyu / Açık in settings | Applied without restart |
| LAN under VPN | Opened scanner with an active VPN | Scan disabled, explicit warning, no fake hosts |

| Suite | Tests | Coverage |
| :--- | :---: | :--- |
| `IrProtocolEncoderTest` | 12 | NEC, NECext, NEC42, Samsung32, SIRC, RC5, RC6, raw, repeats, RC5 toggle, 16-bit address, carrier range |
| `SecurityAndPluginTest` | 5 | SHA-256, permission allowlist, keystore |
| `NetworkAndNfcTest` | 4 | LAN/QR/NDEF |
| `HidKeyMapperTest` | 4 | HID report mapping |
| `CustomIrSignalTest` | 2 | Custom IR record validation |
| `IrFileImporterTest` | 4 | `.ir` parsed/raw, multi-line raw, 0x bytes |
| `ChatFramingTest` | 3 | Chunking, UTF-8 reassembly, partial frame |
| `ChatCryptoTest` | 14 | ECDH agreement, P-256 point validation, v2 counter/AAD, replay rejection, legacy fallback, capability frame |
| `CastEngineTest` | 5 | Range parsing, SSDP LOCATION, AVTransport URL, prompt cancellation of discovery |
| `IppPrintClientTest` | 3 | IPP 1.1 header, status code, URI path sanitisation |
| `NetworkHardeningTest` | 14 | Private/LAN classification, SSDP LOCATION filter, XXE rejection, XML escaping, range parsing, constant-time token compare |
| `RtspUrlTest` | 7 | RTSP/RTSPS validation, token round-trip, tamper rejection, credential-free label |
| `LedCommandBuilderTest` | 9 | Preset parsing, colour/brightness fill, clamping, hex parsing, malformed presets |
| `ScooterTelemetryTest` | 5 | Name matching, battery decode, UTF-8 text, frame log cap |
| `IrToyCodecTest` | 5 | VID/PID match, handshake frame, IRIO reply validation |

## Build verification

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease --no-daemon --console=plain
```

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release.apk` (signed when `keystore.properties` exists)
- SDK: min 26 / target 36 / compile 36; Java 17

## Device smoke test

Device: Honor Magic `PTP-N49`, Android 17 (API 37).

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
$routes = @('home','tools','settings','ble','chat','ir','nfc','network','hid','lan','printer','camera','cast','plugins','led','scooter','usb_ir')
foreach ($route in $routes) {
  adb shell am start -n com.aegissoft.dolphyx.debug/com.aegissoft.dolphyx.MainActivity --es dolphyx_route $route
  Start-Sleep -Seconds 2
}
adb logcat -d -t 300 | Select-String "FATAL EXCEPTION"
```

**Result:** all 17 routes open on debug and release builds; 0 fatal exceptions.

Additional live checks:

- BLE scan returned live devices and rendered results.
- Dolphy Chat hosting started and showed the localized "hosting" state.
- IR: category → brand → model → key transmission exercised (AC remote).
- QR share server started and exposed a stop action.
- Printer and camera mDNS discovery started and reported localized status.
- Settings, NFC write tab, LAN, HID, plugins, and cast routes rendered correctly.

## Manual / hardware checks

| Feature | Requirement |
| :--- | :--- |
| HID | Pair the phone with a PC/TV as a Bluetooth keyboard |
| NFC write | Physical NDEF tag |
| IR | Device with a consumer IR emitter |
| IPP print | IPP/AirPrint printer on the same Wi-Fi |
| Camera | RTSP/ONVIF camera on the same Wi-Fi |
| DLNA cast | DLNA MediaRenderer on the same network |
| Chat | Two devices running DolphyX |

## Reproducible screenshots

Screenshots in [`docs/screenshots`](screenshots) were captured on the device above with the
release build at 100% font scale in the system dark theme. Use `adb shell screencap -p`;
cropping is unnecessary because the app draws edge-to-edge itself.
