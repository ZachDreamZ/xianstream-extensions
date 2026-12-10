# XianStream Video Extensions Repository

Dedicated extension index and starter SDK for **[XianStream](https://github.com/ZachDreamZ/XianStream)** (Donghua-only video app).

## Why Mihon Manga Extensions Are Incompatible

XianStream isolates its extension loader (`ExtensionLoader.kt`) so legacy Mihon/Tachiyomi manga extensions are never detected or loaded:
- **Required Android Feature**: `xianstream.extension` (replaces `tachiyomi.extension`)
- **Metadata Namespace**: `xianstream.extension.class`, `xianstream.extension.factory`, `xianstream.name`, `xianstream.extensionLib`
- **Supported Lib Version**: `2.0` (legacy `1.4` / `1.6` manga repos are rejected as incompatible)

## Add This Repo in XianStream

Go to **Settings → Browse → Extension repos → Add** and paste:

```
https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json
```

## Creating a XianStream Video Extension

1. Start from `template-extension/` (implements `VideoSource.getVideoList(chapter)` and declares `<uses-feature android:name="xianstream.extension" />` with `versionName = "2.0.1"`).
2. Place the signed APK in `apk/`, icon in `icon/<pkg>.png`, and metadata JSON in `extensions/<pkg>.json`.
3. Push to `main` — GitHub Actions automatically runs `scripts/generate_index.py` to update `index.min.json`.
