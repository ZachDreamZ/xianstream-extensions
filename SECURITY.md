# Security Policy — XianStream Extensions

## Security & Huawei Pure Mode Guarantees
Every extension APK published from this repository is built and verified against the following baseline:

1. **Extension Isolation**: Declares `<uses-feature android:name="xianstream.extension" />` and `xianstream.extensionLib = 2.0`, ensuring clean separation from legacy Mihon/Tachiyomi manga plugins.
2. **APK Signature Scheme v2 & v3**: Every release APK is signed using RSA 2048-bit keys with V1, V2, and V3 signing enabled and verified in CI via `apksigner verify --verbose`.
3. **No Committed Secrets**: Signing keystores are never committed to Git. Maintainers inject `XIANSTREAM_KEYSTORE_B64`, `XIANSTREAM_KEYSTORE_PASSWORD`, `XIANSTREAM_KEY_ALIAS`, and `XIANSTREAM_KEY_PASSWORD` via encrypted GitHub Actions Secrets.
4. **HTTPS-First Network Policy**: Blanket `usesCleartextTraffic="true"` is never used. Each module declares an explicit `res/xml/network_security_config.xml`.
5. **Zero Dangerous Permissions**: Extension APKs declare zero `<uses-permission>` entries and disable cloud backup (`allowBackup="false"`).
6. **R8 Release Hardening**: Release builds set `isDebuggable = false`, enable R8 minification, and strip verbose debug logging.

## Setting Up Persistent Signing Keys (Recommended)
To keep a permanent SHA-256 fingerprint across all extension updates (so Huawei Pure Mode and XianStream trust updates seamlessly):

```bash
keytool -genkeypair -v -keystore release.jks -alias xianstream \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 release.jks
```

Add the Base64 output as `XIANSTREAM_KEYSTORE_B64` (plus `XIANSTREAM_KEYSTORE_PASSWORD`, `XIANSTREAM_KEY_ALIAS`, `XIANSTREAM_KEY_PASSWORD`) under **Repository Settings → Secrets and variables → Actions**.

## Reporting a Vulnerability
Please report security issues privately through GitHub Security Advisories on `ZachDreamZ/xianstream-extensions` rather than opening a public issue.
