# Contributing to XianStream Extensions

We welcome pull requests for **lawful, open, or self-hosted** video sources targeting XianStream `libVersion 2.0`.

## Guidelines
- **Lawful sources only**: Official publisher feeds (e.g., official YouTube Atom feeds), open RSS/MRSS/JSON video catalogs, or self-hosted media servers (Jellyfin, Emby, Plex, Navidrome, NAS/WebDAV).
- **XianStream v2.0 Contract**:
  - Manifest must declare `<uses-feature android:name="xianstream.extension" />` and `xianstream.extensionLib = "2.0"`.
  - Version name must follow `2.0.x`.
  - Source class must implement `VideoSource` (`suspend fun getVideoList(chapter: SChapter): List<Video>`).
- **Huawei & Android 15 Hygiene**:
  - Zero `<uses-permission>` tags in `AndroidManifest.xml`.
  - `android:allowBackup="false"` + `data_extraction_rules.xml` + `network_security_config.xml`.
  - Provide a 192×192 PNG icon under `icon/<package>.png` and `src/main/res/mipmap-xxxhdpi/ic_launcher.png`.
  - Add a corresponding manifest JSON file under `manifests/<module>.json`.
