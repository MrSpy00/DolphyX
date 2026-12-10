# AGENTS.md — DolphyX

Guidance for contributors and coding agents working in this repository.

## Project identity

- **App:** DolphyX — monochrome hardware and RF diagnostic suite for Android.
- **Package:** `com.aegissoft.dolphyx` (debug builds use the `.debug` suffix).
- **License:** GPL-3.0. Upstream: [unvoiddd/Dolphy-App](https://github.com/unvoiddd/Dolphy-App).
- **Stack:** Kotlin, Jetpack Compose, Gradle 9.x, AGP 8.x, JDK 17, minSdk 26, targetSdk 36.

## Build and verify

```powershell
.\gradlew.bat testDebugUnitTest --no-daemon --console=plain
.\gradlew.bat assembleDebug assembleRelease --no-daemon --console=plain
```

- Unit tests are JUnit 4 under `app/src/test/java/com/aegissoft/dolphyx/`.
- Every new engine needs at least one unit test; keep the suite green.
- Device smoke test: `adb install -r`, open each route, then check `adb logcat` for
  `FATAL EXCEPTION`. Do not claim hardware behavior that was not exercised on a device.
- Release signing reads `keystore.properties` or `DOLPHYX_KEYSTORE_PATH`,
  `DOLPHYX_KEYSTORE_PASSWORD`, `DOLPHYX_KEYSTORE_ALIAS`, `DOLPHYX_KEY_PASSWORD`.
  Never commit the keystore or its passwords.

## UI rules (binding)

1. Edge-to-edge with `safeDrawingPadding()`; content never sits under the status bar,
   notch, or navigation bar.
2. Zero emoji in the UI. Use `Icons.Rounded.*` or Canvas/SVG.
3. All user-facing text lives in `app/src/main/res/values/strings.xml` and
   `values-tr/strings.xml`, with identical key sets. No hardcoded UI strings or
   machine-local paths in code or docs.
4. Interactive surfaces use Material `Surface`, not raw `Modifier.clickable`, so the
   ripple follows the shape.
5. Touch targets are at least 48dp. Dock slots keep fixed widths; selection changes
   accent and label only, never the hit target.
6. Cards use a single border, 28dp radius, and no nested outlined cards.
7. Text must not clip: `FlowRow` for chips, titles `maxLines = 2`, subtitles
   `maxLines = 3`. Loading, empty, error, and permission-denied states are explicit.
8. Motion stays in the 180–300ms range and respects reduced-motion settings.

## Data and security

- No cloud account, analytics, ads, or telemetry. Everything runs on-device or on the
  local network.
- Sensitive preferences and the NFC vault use AES-256-GCM through Android Keystore.
- Chat uses ephemeral ECDH (P-256) + HKDF-SHA256 + AES-256-GCM, with a visible key
  fingerprint and an explicit plaintext fallback for older peers.
- Plugins are verified by canonical SHA-256 and a permission allowlist; never execute
  plugin code.
- Cleartext HTTP stays disabled except for the loopback QR server.

## Defensive scope

These are intentionally absent and must not be added: BLE spam/jammer, TWS hijack,
BadUSB/DuckyScript, phishing, unauthorized brute force, unrestricted
root/Shizuku/Rhino/Python/DEX execution, and the IR jammer database category.

## Code conventions

- Central configuration lives in `gradle.properties` → `BuildConfig` → `DolphyXConfig`.
  Protocol constants may stay in the engine that owns them.
- Keep changes consistent with the surrounding files; no dead code or unused resources.
- Pixel art is generated with Aseprite via `tools/pixel_*.lua`; source files live in
  `tools/art/` and only PNGs go into `res/drawable-nodpi/`.
- Documentation: `README.md` is the public front page; `docs/` holds the design system,
  feature matrix, project overview, and verification notes. Keep numbers that can drift
  (test counts, build sizes, live scan results) in the dated verification section only.
