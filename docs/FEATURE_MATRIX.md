# Feature Matrix

Status legend: **Complete** | **Experimental / Partial (needs hardware validation)** | **Out of scope (defensive)**

| Area | Feature | Status | Module |
| :--- | :--- | :---: | :--- |
| Navigation | 3-tab capsule dock with fixed hit targets, animated selection, square FAB | Complete | `MainActivity`, `DolphyFloatingDock` |
| Design | Monochrome OLED, 28dp cards, white pills, pixel art, Material `Surface` interactions | Complete | `Theme.kt`, `DolphyXComponents.kt` |
| Personalisation | Light/dark/system, 6 accents + Material You, pixel font, UI scale, reduce motion | Complete | `SettingsScreen`, `Theme.kt` |
| Functions | Containers/Tiles, Standard/Compact | Complete | `ToolsScreen` |
| Localisation | Turkish + English, 589 keys | Complete | `values/`, `values-tr/` |
| BLE | Scan, bonded-first, RSSI, OUI, GATT | Complete | `BleDiagnosticEngine` |
| Chat | BLE GATT nearby chat with ECDH + AES-256-GCM, fingerprint UI, replay-protected v2 frames, user-selectable encryption policy | Complete | `BleChatEngine`, `ChatCrypto`, `ChatScreen` |
| IR | 2,460 remotes / 58,766 signals, 45 categories | Complete | `IrDatabaseHelper`, `IrRemoteScreen` |
| IR | Favorites, universal remote, custom signals | Complete | `DolphyXViewModel`, `CustomIrRepository` |
| IR | Flipper `.ir` import | Complete | `IrFileImporter` |
| IR | USB IR dongle (USB IR Toy detect, IRIO handshake, receive) | Partial (needs hardware validation) | `UsbIrEngine`, `IrToyCodec`, `UsbIrScreen` |
| NFC | Read, NDEF write, erase, encrypted vault | Complete | `NfcEngine`, `NfcWriterEngine`, `NfcVaultRepository` |
| NFC | Type-4 HCE profiles | Complete | `DolphyXHceService` |
| HID | Keyboard, media, trackpad | Complete | `BluetoothHidController`, `HidRemoteScreen` |
| Network | Interface summary (real Wi-Fi under VPN), TCP probe, HTTPS check | Complete | `NetworkDiagnosticEngine`, `NetworkQrScreen` |
| Network | `/24` LAN scan (blocked under VPN), DNS/TLS | Complete | `LanScannerEngine` |
| Printer | IPP/AirPrint discovery | Complete | `PrinterDiscoveryEngine` |
| Printer | IPP Print-Job (PDF/text/image) | Complete | `IppPrintClient` |
| Camera | RTSP/ONVIF discovery, manual URL | Complete | `CameraDiscoveryEngine`, `CameraScreen` |
| Camera | In-app RTSP player (Media3 ExoPlayer, RTP-over-TCP, token route) | Complete | `RtspUrl`, `PlayerScreen` |
| Cast | DLNA SSDP + AVTransport playback | Complete | `DlnaCastEngine`, `CastScreen` |
| Cast | Range-capable local media server | Complete | `LocalMediaServer` |
| QR | Pure Kotlin QR + token server | Complete | `QrMatrixGenerator`, `SecureLocalQrServer` |
| Plugins | SHA-256 + permission allowlist, no execution | Complete | `SandboxedPluginEngine` |
| Widget | IR/NFC/app shortcuts | Complete | `DolphyXQuickWidgetProvider` |
| Smart home | ELK-BLEDOM LED strip (preset frames + raw hex) | Experimental (needs hardware validation) | `LedStripEngine`, `LedCommandBuilder`, `LedScreen` |
| Scooter | Read-only telemetry (standard GATT + raw notification hex) | Experimental (needs hardware validation) | `ScooterTelemetryEngine`, `ScooterTelemetry`, `ScooterScreen` |
| Security | BLE spam/jammer, TWS hijack, BadUSB, phishing, brute force, unrestricted code execution | Out of scope | - |
| Security | IR jammer category | Out of scope | Filtered from IRDB queries |

## Known limits

- Chat uses ECDH + AES-256-GCM v2 frames (counter + AAD) between 2.4.0 peers. Older peers fall back to v1 or plaintext; the Settings switch Require encrypted chat is on by default and refuses to send without a verified session when enabled.
- IPP printing depends on the printer accepting `application/pdf`, `text/plain`, or an image format; self-signed `ipps` certificates are rejected.
- The in-app RTSP player forces RTP over TCP and accepts only tsp:// and tsps:// URLs; the camera list still offers an external-player fallback.
- DLNA playback depends on the renderer accepting AVTransport; DRM content is unsupported.
- Hardware-dependent features (HID host pairing, NFC tags, IR blaster, USB IR dongle, LED strip, scooter telemetry) require physical devices. LED presets come from a community model table and are not validated against a strip; the USB IR Toy build supports detection and receive only because the TX frame format could not be verified.
