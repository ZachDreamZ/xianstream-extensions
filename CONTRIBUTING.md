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

## Local checks

- Build every extension without signing secrets: `./gradlew assembleRelease :lib:extension-common:testDebugUnitTest`.
- Run offline regression tests: `python3 -m unittest discover -s tests -v`.
- Validate the checked-in catalog without contacting any sources: `python3 scripts/health_check.py --static-only --strict`.
- Compare the compile-only stub with the app API: `python3 scripts/check_source_api_compat.py --host /path/to/XianStream/source-api/src/main/kotlin`.
- Pull requests run the same build, unit tests, static checks, and stub compatibility check without signing secrets.
- The daily workflow fails for static mismatches or a live `FAIL` confirmed by one additional probe after two seconds. A recovered probe is recorded as `OK` with both outcomes in the report; access/rate-limit/anti-bot warnings and self-hosted skips remain non-fatal and are not retried.
- Manual workflow runs keep live failures non-fatal unless the **strict** input is enabled. The JSON health report is retained even when the health-check step fails.
- Do not push to `main` from setup scripts. Merging to `main` publishes signed APKs, and publishing fails closed if signing secrets are missing or the certificate fingerprint does not match `repo.json`.
