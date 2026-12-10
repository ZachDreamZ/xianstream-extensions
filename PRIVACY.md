# Privacy Policy — XianStream Extensions

**Effective Date:** December 10, 2026

XianStream Extensions (`app.xianstream.extension.*`) are open-source, client-side video source plugins built to comply with **Huawei AppGallery**, **HarmonyOS Pure Mode**, and **Android 15** privacy and security standards.

## 1. Zero Data Collection & Zero Telemetry
- None of the extensions in this repository collect, log, store, or transmit personal data, device identifiers, advertising IDs, location data, or usage analytics.
- No third-party analytics, crash reporting, or advertising SDKs are bundled in any extension APK.

## 2. Local-Only Configuration
- User-entered settings (such as self-hosted Jellyfin/Emby API keys, Plex tokens, or custom RSS/YouTube feed URLs) are stored **exclusively on-device** inside Android's private `SharedPreferences` (`Context.MODE_PRIVATE`).
- Cloud backup and device-to-device data extraction are explicitly disabled (`android:allowBackup="false"`, `android:fullBackupContent="false"`, and `data_extraction_rules.xml`).

## 3. Direct Network Connections
- Network requests are sent directly from your device to the endpoints you explicitly select or configure (for example, official YouTube Atom XML feeds or your own local Jellyfin/Emby/Plex server).
- All extensions enforce HTTPS by default via `network_security_config.xml`.

## 4. Zero Android Runtime Permissions
- Extension APKs request **zero** Android permissions (`0 <uses-permission>` entries).

## 5. Contact
For privacy questions or compliance requests, open an issue in [ZachDreamZ/xianstream-extensions](https://github.com/ZachDreamZ/xianstream-extensions/issues).
