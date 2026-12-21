# DolphyX — Project Overview

> **Project:** DolphyX — monochrome hardware & RF diagnostic suite for Android
> **Package:** `com.aegissoft.dolphyx` · **Version:** 2.4.0 (`versionCode 7`)
> **Organization:** aegisSoft · **Lead developer:** mrSpy · **License:** GPL-3.0
> **Upstream:** [unvoiddd/Dolphy-App](https://github.com/unvoiddd/Dolphy-App)

## What it is

DolphyX is a clean, local-first Android toolkit for wireless protocol research and hardware diagnostics. It keeps the original Dolphy concept and monochrome design language, then adds fixes, new legitimate modules, and defensive hardening.

No root, no cloud account, no analytics.

## Architecture

```text
app/src/main/java/com/aegissoft/dolphyx/
├── MainActivity.kt                  # Edge-to-edge shell, fixed-slot capsule dock, 18 routes
├── core/
│   ├── config/                      # BuildConfig-backed central configuration
│   ├── security/                    # Keystore AES-256-GCM, encrypted preferences
│   └── service/                     # Foreground service (Android 8+)
├── data/                            # IRDB, OUI, NFC vault, custom IR signals
├── engine/
│   ├── ble/                         # BLE scanner/GATT + Dolphy Chat
│   ├── ir/                          # Protocol encoder, transmitter, .ir importer
│   ├── nfc/                         # Reader, NDEF writer, Type-4 HCE
│   ├── hid/                         # Bluetooth HID keyboard/media/trackpad
│   ├── cast/                        # DLNA SSDP/AVTransport + local media server
│   ├── media/                       # RTSP URL validation + player token
│   ├── led/                         # ELK-BLEDOM preset frames
│   ├── usb/                         # USB IR Toy detection + IROIO receive
│   ├── network/                     # LAN, DNS/TLS, mDNS, IPP, RTSP, QR
│   └── plugin/                      # Manifest verification, allowlist
└── ui/
    ├── theme/                       # Monochrome tokens, accents, dynamic colour, fonts, scale
    ├── components/                  # Cards, headers, segments, dock, dropdowns, rows
    ├── widget/                      # Home-screen shortcut widget
    └── screens/                     # 18 screens
```

## Modules

| Module | Status | Notes |
| :--- | :--- | :--- |
| BLE scan + bonded devices + GATT | Complete | Bonded-first, `TRANSPORT_LE`, RSSI, OUI |
| Dolphy Chat | Complete | GATT server/client, ECDH + AES-256-GCM (v2 counter/AAD), selectable plaintext fallback, 200-message history |
| IR database | Complete | 2,460 remotes / 58,766 signals, 45 categories |
| IR favorites / universal / custom | Complete | 8 protocols + raw, local persistence |
| `.ir` import | Complete | Flipper parsed + raw signals |
| NFC read/write/vault/HCE | Complete | AES-256-GCM vault, unlock-gated HCE |
| Bluetooth HID | Complete | Paired host only |
| LAN / DNS / TLS | Complete | `/24` TCP scan, certificate view |
| IPP printing | Complete | mDNS `rp` path + binary Print-Job |
| Camera discovery | Complete | RTSP/ONVIF mDNS; in-app Media3 RTSP player or external hand-off |
| LED strip | Experimental | ELK-BLEDOM family, preset + raw hex frames, hardware-unvalidated |
| Scooter telemetry | Experimental | Read-only standard GATT readings + raw notification hex |
| USB IR dongle | Partial | USB IR Toy detect, IRIO handshake, receive; no TX until framing is verified |
| DLNA cast | Complete | SSDP + AVTransport, Range-capable media server |
| QR sharing | Complete | Loopback-first, 128-bit token |
| Plugin verification | Complete | Canonical SHA-256 + allowlist; no execution |
| Widget | Complete | `exported=false`, immutable PendingIntent |

## Defensive scope

Intentionally excluded: BLE spam/jammer, TWS hijack, BadUSB/DuckyScript, phishing, unauthorized brute force, unrestricted root/Shizuku/Rhino/Python/DEX execution, and the IR jammer category.

## Configuration

All branding, URLs, asset names, and default limits live in `gradle.properties` / `BuildConfig` and `DolphyXConfig`. UI text lives only in `values/strings.xml` and `values-tr/strings.xml`. No absolute paths, device serials, or personal data are stored in the repository.

## Build

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease --no-daemon
```

See [TESTING.md](TESTING.md) for verification details.

## Release history

| Version | Date | Summary |
| :--- | :--- | :--- |
| 2.4.0 (`versionCode 7`) | 2026-12-21 | Critical runtime/network fixes (HID API 26 crash, LAN cleartext guard, authenticated media server, XXE-safe DLNA, IPP 1.1, permission flow), hardened chat v2, IR/NFC/data fixes, accessibility + localisation polish, cancellable scans/discovery with explicit loading, empty and error states, NFC-disabled tab guards, plugin layout polish, in-app RTSP player, LED strip, scooter telemetry, USB IR dongle, R8 release build, 96 unit tests |
| 2.3.0 (`versionCode 6`) | 2026-12-10 | Chat link encryption (ECDH P-256 + HKDF + AES-256-GCM, fingerprint UI, plaintext fallback), API 33- callback compatibility, Android 17 verification |
| 2.2.1 (`versionCode 5`) | 2026-11-25 | Dock navigation fix, no rectangular ripple edges, real interface identity under VPN, plugin meta strings, 540-key parity |
| 2.2.0 (`versionCode 4`) | 2026-11-25 | Adaptive layout pass, light/dark/system themes, six accents + Material You, Aseprite logo, honest state reporting |
| 2.1.0 (`versionCode 3`) | 2026-11 | Monochrome rebuild, BLE chat, IR import, camera discovery, DLNA cast, IPP printing |
| 2.0.0 | 2026-11 | Feature-parity pass on the clean-room rewrite |

## Signing

The release keystore (`keystore/dolphyx.p12`) and `keystore.properties` stay untracked. Keep an offline backup: losing them prevents shipping updates under the same application id. CI can supply `DOLPHYX_KEYSTORE_PATH`, `DOLPHYX_KEYSTORE_PASSWORD`, `DOLPHYX_KEYSTORE_ALIAS`, and `DOLPHYX_KEY_PASSWORD` instead.
