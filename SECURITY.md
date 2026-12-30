# Security Policy — XianStream Extensions

## Security & Huawei Pure Mode Guarantees
Every extension APK published from this repository is built and verified against the following baseline:

1. **Host loading, not a sandbox**: Declares `<uses-feature android:name="xianstream.extension" />` and `xianstream.extensionLib = 2.0`, which keeps these plugins separate from legacy Mihon/Tachiyomi manga extensions. XianStream loads each APK into the host app process with a delegate-last classloader. Signature trust is the main protection; extensions are not isolated from the host.
2. **APK Signature Scheme v2 & v3**: Every release APK is signed using RSA 2048-bit keys with V1, V2, and V3 signing enabled and verified in CI via `apksigner verify --verbose`.
3. **No Committed Secrets**: Signing keystores are never committed to Git. Maintainers inject `XIANSTREAM_KEYSTORE_B64`, `XIANSTREAM_KEYSTORE_PASSWORD`, `XIANSTREAM_KEY_ALIAS`, and `XIANSTREAM_KEY_PASSWORD` via encrypted GitHub Actions Secrets.
4. **HTTPS-First Network Policy**: Blanket `usesCleartextTraffic="true"` is never used. Each module declares an explicit `res/xml/network_security_config.xml`.
5. **Zero Dangerous Permissions**: Extension APKs declare zero `<uses-permission>` entries and disable cloud backup (`allowBackup="false"`).
6. **Release builds**: Release builds set `isDebuggable = false`. R8 minification is intentionally disabled because it previously stripped coroutine `Continuation` signatures and broke extension loading. `proguard-rules.pro` remains in tree as a keep-rule guard if minification is revisited.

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
