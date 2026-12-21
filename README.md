<p align="center">
  <img src="assets/logo.png" width="128" height="128" alt="DolphyX logo" />
</p>

<h1 align="center">DolphyX</h1>

<p align="center">
  <strong>Monochrome hardware &amp; RF diagnostic suite for Android — BLE, IR, NFC, HID, LAN, IPP, DLNA.</strong><br>
  <em>Android için monokrom donanım ve RF tanı paketi — BLE, IR, NFC, HID, LAN, IPP, DLNA.</em>
</p>

<p align="center">
  <img src="assets/banner.gif" width="480" alt="DolphyX animated pixel banner">
</p>

<p align="center">
  <a href="https://github.com/MrSpy00/DolphyX/releases"><img src="https://img.shields.io/badge/Release-v2.4.0-F4F4F4?style=for-the-badge&logo=android&logoColor=0A0A0A" alt="Release v2.4.0"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-2A2A2A?style=for-the-badge" alt="License GPL-3.0"></a>
  <a href="https://developer.android.com/about/versions"><img src="https://img.shields.io/badge/Android-8.0+_(API_26+)-3D3D3D?style=for-the-badge&logo=android&logoColor=F4F4F4" alt="Android API 26+"></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin 2.2"></a>
  <a href="https://aegissoft.com.tr"><img src="https://img.shields.io/badge/aegisSoft-181717?style=for-the-badge" alt="aegisSoft"></a>
  <a href="https://github.com/MrSpy00"><img src="https://img.shields.io/badge/Author-mrSpy-181717?style=for-the-badge&logo=github" alt="mrSpy"></a>
</p>

<p align="center">
  <a href="#-türkçe"><img src="assets/flags/tr.svg" width="26" height="26" alt="Türkçe bayrağı"> <strong>Türkçe</strong></a>
  &nbsp;&nbsp;&nbsp;
  <a href="#-english"><img src="assets/flags/gb.svg" width="26" height="26" alt="English flag"> <strong>English</strong></a>
</p>

<p align="center">
  <img src="docs/screenshots/home.png" width="24%" alt="Bluetooth home">
  <img src="docs/screenshots/tools.png" width="24%" alt="Functions">
  <img src="docs/screenshots/ir.png" width="24%" alt="IR remotes">
  <img src="docs/screenshots/chat.png" width="24%" alt="Dolphy Chat">
</p>

---

<h1 align="left"><img src="assets/flags/tr.svg" width="30" height="30" alt="Türkçe bayrağı"> Türkçe</h1>

## Genel Bakış

**DolphyX**, [unvoiddd/Dolphy-App](https://github.com/unvoiddd/Dolphy-App) projesini temel alan; orijinalin monokrom tasarım dilini koruyup üzerine yeni modüller, hata düzeltmeleri ve güvenlik iyileştirmeleri ekleyen bağımsız bir **aegisSoft** geliştirmesidir. Bu depo, temel alınan projenin bir türevi/modifiye sürümüdür; orijinal geliştiriciye ve GPL-3.0 lisansına saygı gösterir.

Uygulama; kök (root) gerektirmeden BLE, kızılötesi, NFC, Bluetooth HID, yerel ağ, IPP yazdırma ve DLNA yayınını tek bir monokrom arayüzde toplar. Tüm işlemler cihaz üzerinde ve yerel ağda çalışır; bulut hesabı, telemetri veya reklam yoktur.

**Dokümantasyon:** [Proje özeti](docs/PROJECT.md) · [Tasarım sistemi](docs/DESIGN_SYSTEM.md) · [Özellik matrisi](docs/FEATURE_MATRIX.md) · [Test ve doğrulama](docs/TESTING.md)

## Öne Çıkanlar

| Modül | Yetenek |
| :--- | :--- |
| **Bluetooth / BLE** | Eşleşmiş cihaz önceliği, RSSI, OUI üretici çözümleme, GATT servis/karakteristik keşfi |
| **Dolphy Chat** | BLE GATT üzerinden yakın sohbet; ECDH P-256 + AES-256-GCM (sayaç + AAD ile v2 çerçeve), anahtar parmak izi, yeni satır çerçeveleme, ayarlardan seçilebilir "yalnızca şifreli sohbet" (varsayılan açık) |
| **IR** | 2.460 kumanda / 58.766 sinyal; 45 kategori, marka/model arama, favoriler, evrensel kumanda, 8 protokol + raw özel sinyal, RC5 toggle, protokol tekrarları, Flipper `.ir` içe aktarma |
| **IR (USB)** | USB IR Toy algılama, IRIO el sıkışması ve salt-okunur alma (deneysel; gönderme biçimi doğrulanana kadar kapalı) |
| **NFC** | Etiket okuma (UID/tech/NDEF), metin/URL/Wi-Fi (WSC)/vCard yazma, silme, AES-256-GCM kasası, Type-4 HCE (gerçek NDEF boyutuna göre CC) |
| **HID** | Eşleşmiş PC/TV için Bluetooth klavye, medya tuşları, trackpad (rapor protokolü, API 28+) |
| **Ağ** | TCP port yoklama, HTTPS kontrolü, `/24` LAN taraması, DNS/TLS incelemesi |
| **Yazıcı** | IPP/AirPrint mDNS keşfi + gerçek IPP 1.1 Print-Job (PDF/metin/görsel) |
| **Kamera** | RTSP/ONVIF mDNS keşfi, elle RTSP adresi, uygulama içi Media3 RTSP oynatıcı (RTP/TCP) veya harici oynatıcı |
| **Cast** | SSDP DLNA keşfi, AVTransport ile TV'ye yayın, token + Range destekli yerel HTTP sunucusu |
| **QR** | Saf Kotlin QR üretimi, token korumalı yerel paylaşım sunucusu |
| **LED** | ELK-BLEDOM ailesi şeritler: model ön ayarları, renk/beyaz/parlaklık/efekt, ham hex (deneysel) |
| **Scooter** | Salt-okunur GATT telemetrisi: batarya, üretici, model, seri no, yazılım + ham bildirim hex'i |
| **Eklenti** | Kanonik SHA-256 + yetki beyaz listesi; kod çalıştırma yok |
| **Widget** | IR/NFC/uygulama kısayolları; `exported=false`, monokrom |

## Tasarım

- **Monokrom OLED:** `#0A0A0A` zemin, `#2A2A2A` kartlar, 28dp köşe, beyaz 64dp pill butonlar.
- **Kapsül dock:** Sabit genişlikli üç yuva; aktif sekme yalnızca vurgu ve etiketle belirginleşir, böylece dokunma hedefi parmağın altında kaymaz. Kare FAB görünürlüğü ve eylemi ayarlanabilir.
- **Tema:** Açık, koyu ve sistem modu; edge-to-edge sistem çubukları, okunabilir sistem ikonları.
- **Kişiselleştirme:** 6 vurgu + Material You (Rainbow varsayılan, Dolphy, Red, Green, Purple, Cyan), Flipper pixel font, %85–135 arayüz ölçeği, reduce motion, Functions Containers/Tiles ve Standard/Compact.
- **Pixel sanat:** Aseprite ile üretilen maskot ve banner (`px_dolphin.png`, `px_scene.png`).
- **Erişilebilirlik:** Edge-to-edge + `safeDrawingPadding()`, 48dp dokunma hedefleri, kesilmeyen metinler, sıfır emoji.
- **Diller:** Türkçe ve İngilizce tam string eşitliği (589 anahtar).

## Savunmacı Kapsam

Aşağıdaki saldırı/suistimal bileşenleri **bilinçli olarak yoktur**: BLE spam/jammer, TWS hijack, BadUSB/DuckyScript, phishing, yetkisiz kamera/router brute-force, kısıtlamasız root/Shizuku/Rhino/Python/DEX çalıştırma. IR jammer kategorisi veritabanından filtrelenir.

## Kurulum ve Derleme

**Gereksinimler:** JDK 17, Android SDK 36, Gradle Wrapper (depoda hazır).

```bash
git clone https://github.com/MrSpy00/DolphyX.git
cd DolphyX
```

```powershell
# Birim testleri
.\gradlew.bat testDebugUnitTest

# Debug APK
.\gradlew.bat assembleDebug

# Release APK
.\gradlew.bat assembleRelease
```

Çıktılar:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

Kurulum:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.aegissoft.dolphyx.debug/com.aegissoft.dolphyx.MainActivity
```

Üretim imzası için `keystore.properties` veya `DOLPHYX_KEYSTORE_*` ortam değişkenleri kullanılabilir; ardından `.\build_and_install.ps1`.

## Proje Yapısı

```text
DolphyX/
├── app/src/main/java/com/aegissoft/dolphyx/
│   ├── core/{config,security,service}   # BuildConfig, Keystore AES-256-GCM, FGS
│   ├── data/                            # IRDB, OUI, NFC kasası, özel IR kayıtları
│   ├── engine/
│   │   ├── ble/                         # BLE tarayıcı + Dolphy Chat
│   │   ├── ir/                          # Protokol kodlayıcı, verici, .ir içe aktarma
│   │   ├── nfc/                         # Okuyucu, NDEF yazıcı, HCE
│   │   ├── hid/                         # Bluetooth HID
│   │   ├── cast/                        # DLNA + yerel medya sunucusu
│   │   └── network/                     # LAN, mDNS, IPP, RTSP, QR
│   └── ui/{theme,components,screens,widget}
├── docs/                                # Tasarım, eşitlik matrisi, raporlar, ekranlar
├── assets/                              # README logosu ve bayrak SVG'leri
├── tools/                               # Aseprite pixel sanat betikleri
└── scripts/                             # Varlık paketleme
```

## Doğrulama

- **96/96 JUnit 4 testi** başarılı; `lintDebug` 0 hata.
- Honor Magic `PTP-N49` (Android 17 / API 37) üzerinde tüm rotalar açıldı: `home, tools, settings, ble, chat, ir, nfc, network, hid, lan, printer, camera, cast, plugins` — **0 fatal**.
- 2.4.0: `Medium_Phone_API_37.0` emülatöründe debug ve R8'li imzalı release ile 17 rota açıldı (`led, scooter, usb_ir` dahil) — **0 fatal**.
- BLE taraması canlı sonuç döndürdü; IR kategorisi → marka → model → tuş gönderimi doğrulandı; QR sunucusu ve Chat hosting başlatıldı.

## Ekran Görüntüleri

| Bluetooth | Functions | IR | Chat |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="220"> | <img src="docs/screenshots/tools.png" width="220"> | <img src="docs/screenshots/ir.png" width="220"> | <img src="docs/screenshots/chat.png" width="220"> |

| Yazıcı | Kamera | Cast | Ayarlar |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/printer.png" width="220"> | <img src="docs/screenshots/camera.png" width="220"> | <img src="docs/screenshots/cast.png" width="220"> | <img src="docs/screenshots/settings.png" width="220"> |

| BLE | NFC | LAN | Ağ ve QR |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/ble.png" width="220"> | <img src="docs/screenshots/nfc.png" width="220"> | <img src="docs/screenshots/lan.png" width="220"> | <img src="docs/screenshots/network.png" width="220"> |

| HID | Eklentiler | LED | Scooter |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/hid.png" width="220"> | <img src="docs/screenshots/plugins.png" width="220"> | <img src="docs/screenshots/led.png" width="220"> | <img src="docs/screenshots/scooter.png" width="220"> |

| USB IR | |
| :---: | :---: |
| <img src="docs/screenshots/usb_ir.png" width="220"> | |

---

<h1 align="left"><img src="assets/flags/gb.svg" width="30" height="30" alt="English flag"> English</h1>

## Overview

**DolphyX** is an independent **aegisSoft** project based on [unvoiddd/Dolphy-App](https://github.com/unvoiddd/Dolphy-App). It keeps the original monochrome design language and adds new modules, bug fixes, and security hardening on top. This repository is a modified derivative of the upstream project and credits the original author and its GPL-3.0 license.

The app brings BLE, infrared, NFC, Bluetooth HID, local networking, IPP printing, and DLNA casting into one monochrome interface without root. Everything runs on-device or on the local network; there is no cloud account, telemetry, or advertising.

**Documentation:** [Project overview](docs/PROJECT.md) · [Design system](docs/DESIGN_SYSTEM.md) · [Feature matrix](docs/FEATURE_MATRIX.md) · [Testing & verification](docs/TESTING.md)

## Highlights

| Module | Capability |
| :--- | :--- |
| **Bluetooth / BLE** | Bonded-device priority, RSSI, OUI vendor lookup, GATT service/characteristic discovery |
| **Dolphy Chat** | Nearby chat over BLE GATT; ECDH P-256 + AES-256-GCM (v2 frames with counter + AAD), key fingerprint, newline framing, user-selectable "encrypted chat only" (on by default) |
| **IR** | 2,460 remotes / 58,766 signals; 45 categories, brand/model search, favorites, universal remote, 8 protocols + raw custom signals, RC5 toggle, protocol repeats, Flipper `.ir` import |
| **IR (USB)** | USB IR Toy detection, IRIO handshake and receive-only sampling (experimental; transmit disabled until the frame format is verified) |
| **NFC** | Tag reading (UID/tech/NDEF), text/URL/Wi-Fi (WSC)/vCard writing, erase, AES-256-GCM vault, Type-4 HCE (CC derived from the real NDEF size) |
| **HID** | Bluetooth keyboard, media keys, and trackpad for a paired PC/TV (report protocol, API 28+) |
| **Network** | TCP port probe, HTTPS check, `/24` LAN scan, DNS/TLS inspection |
| **Printer** | IPP/AirPrint mDNS discovery + real IPP 1.1 Print-Job (PDF/text/image) |
| **Camera** | RTSP/ONVIF mDNS discovery, manual RTSP address, in-app Media3 RTSP player (RTP over TCP) or external player |
| **Cast** | SSDP DLNA discovery, AVTransport playback, token + Range-capable local HTTP server |
| **QR** | Pure Kotlin QR generation, token-protected local share server |
| **LED** | ELK-BLEDOM family strips: model presets, colour/white/brightness/effect, raw hex (experimental) |
| **Scooter** | Read-only GATT telemetry: battery, manufacturer, model, serial, firmware + raw notification hex |
| **Plugins** | Canonical SHA-256 + permission allowlist; no code execution |
| **Widget** | IR/NFC/app shortcuts; `exported=false`, monochrome |

## Design

- **Monochrome OLED:** `#0A0A0A` background, `#2A2A2A` cards, 28dp corners, white 64dp pill buttons.
- **Capsule dock:** Three fixed-width slots; the active tab only gains a highlight and label, so the tap target never shifts under a finger. Square FAB visibility and action are configurable.
- **Theme:** Light, dark and system modes with edge-to-edge system bars and matching system icons.
- **Personalisation:** 6 accents + Material You (Rainbow default, Dolphy, Red, Green, Purple, Cyan), Flipper pixel font, 85–135% UI scale, reduce motion, Functions Containers/Tiles and Standard/Compact styles.
- **Pixel art:** Aseprite-generated mascot and banner (`px_dolphin.png`, `px_scene.png`).
- **Accessibility:** Edge-to-edge + `safeDrawingPadding()`, 48dp touch targets, no clipped text, zero emoji.
- **Languages:** Full Turkish and English string parity (589 keys).

## Defensive Scope

The following attack/abuse components are **intentionally absent**: BLE spam/jammer, TWS hijack, BadUSB/DuckyScript, phishing, unauthorized camera/router brute force, and unrestricted root/Shizuku/Rhino/Python/DEX execution. The IR jammer category is filtered from the database.

## Build & Install

**Requirements:** JDK 17, Android SDK 36, Gradle Wrapper (included).

```bash
git clone https://github.com/MrSpy00/DolphyX.git
cd DolphyX
```

```powershell
# Unit tests
.\gradlew.bat testDebugUnitTest

# Debug APK
.\gradlew.bat assembleDebug

# Release APK
.\gradlew.bat assembleRelease
```

Outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

Install:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.aegissoft.dolphyx.debug/com.aegissoft.dolphyx.MainActivity
```

For release signing use `keystore.properties` or the `DOLPHYX_KEYSTORE_*` environment variables, then run `.\build_and_install.ps1`.

## Verification

- **96/96 JUnit 4 tests** pass; `lintDebug` reports 0 errors.
- All routes opened on a Honor Magic `PTP-N49` (Android 17 / API 37): `home, tools, settings, ble, chat, ir, nfc, network, hid, lan, printer, camera, cast, plugins` — **0 fatal**.
- 2.4.0: the `Medium_Phone_API_37.0` emulator opened 17 routes (including `led, scooter, usb_ir`) on both the debug build and the R8-minified signed release — **0 fatal**.
- Live BLE scan returned real devices; IR category → brand → model → key transmission was exercised; QR server and Chat hosting started successfully.

## Privacy & Security

- No analytics, ads, accounts, or cloud sync.
- Sensitive preferences and the NFC vault are encrypted with AES-256-GCM via Android Keystore.
- Cleartext HTTP is permitted only for the user's own LAN: every DLNA/IPP/media request is checked against a private-address guard (`LocalNetwork`) and the platform gate stays closed everywhere else. The QR server binds loopback by default.
- HCE requires device unlock; exported components are minimized (`RECEIVER_NOT_EXPORTED`, `exported=false` widget).
- Chat peers that run this build derive an ephemeral ECDH key and exchange AES-256-GCM v2 frames (counter + AAD) with the key fingerprint shown so both sides can compare it out of band. The "Require encrypted chat" switch is on by default; when off, older peers can keep using v1 or plaintext, and the UI warns about it. Local media stays on the device/LAN.

## Screenshots

| Bluetooth | Functions | IR | Chat |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="220"> | <img src="docs/screenshots/tools.png" width="220"> | <img src="docs/screenshots/ir.png" width="220"> | <img src="docs/screenshots/chat.png" width="220"> |

| Printer | Camera | Cast | Settings |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/printer.png" width="220"> | <img src="docs/screenshots/camera.png" width="220"> | <img src="docs/screenshots/cast.png" width="220"> | <img src="docs/screenshots/settings.png" width="220"> |

| LED | Scooter | USB IR |
| :---: | :---: | :---: |
| <img src="docs/screenshots/led.png" width="220"> | <img src="docs/screenshots/scooter.png" width="220"> | <img src="docs/screenshots/usb_ir.png" width="220"> |

Captured on the release build at 100% font scale in the system dark theme.

---

## Credits & License / Emeği Geçenler ve Lisans

This project is based on **[unvoiddd/Dolphy-App](https://github.com/unvoiddd/Dolphy-App)** (GPL-3.0). The original project and its author are credited for the concept, feature set, and design language. DolphyX is an independent derivative with substantial modifications, new modules, and fixes by **aegisSoft / mrSpy** (2026). See [NOTICE](NOTICE) for the modification statement.

Bu proje **[unvoiddd/Dolphy-App](https://github.com/unvoiddd/Dolphy-App)** (GPL-3.0) projesini temel alır. Konsept, özellik seti ve tasarım dili için orijinal proje ve geliştiricisi anılır. DolphyX; **aegisSoft / mrSpy** tarafından kapsamlı değişiklikler, yeni modüller ve düzeltmeler içeren bağımsız bir türevdir (2026). Değişiklik beyanı için [NOTICE](NOTICE) dosyasına bakın.

- **License:** [GNU General Public License v3.0](LICENSE)
- **Upstream:** <https://github.com/unvoiddd/Dolphy-App>
- **Developer:** [aegisSoft](https://aegissoft.com.tr) · [mrSpy](https://github.com/MrSpy00)

<p align="center">
  <sub>DolphyX is not affiliated with or endorsed by the upstream author or any hardware vendor.<br>
  DolphyX, orijinal geliştirici veya herhangi bir donanım üreticisiyle bağlantılı değildir.</sub>
</p>
