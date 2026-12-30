<div align="center">

<img src="assets/banner-hero.svg" alt="XianStream Extensions — Official libVersion 2.0 Video Plugin Ecosystem" width="100%" />

<br />
<br />

[![Build & Verify APKs](https://img.shields.io/github/actions/workflow/status/ZachDreamZ/xianstream-extensions/build-and-publish-extensions.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=5EE6B8&label=APK%20CI&color=0F6B50)](https://github.com/ZachDreamZ/xianstream-extensions/actions)
[![Extensions](https://img.shields.io/badge/Extensions-14_Plugins-5EE6B8?style=for-the-badge&labelColor=0D1214)](#-extension-catalog-v201)
[![Extension API](https://img.shields.io/badge/XianStream_API-libVersion_2.0-E8C06A?style=for-the-badge&labelColor=0D1214)](https://github.com/ZachDreamZ/XianStream)
[![Target SDK](https://img.shields.io/badge/Target_SDK-35_(Android_15)-5EE6B8?style=for-the-badge&labelColor=0D1214)](#-huawei-appgallery--harmonyos-pure-mode-compliance)
[![APK Signature](https://img.shields.io/badge/APK_Sig-v2_%2B_v3_Verified-E8C06A?style=for-the-badge&labelColor=0D1214)](SECURITY.md)
[![Permissions](https://img.shields.io/badge/Permissions-0_Requested-5EE6B8?style=for-the-badge&labelColor=0D1214)](PRIVACY.md)
[![License](https://img.shields.io/badge/License-Apache_2.0-E8C06A?style=for-the-badge&labelColor=0D1214)](LICENSE)

<br />

**Official, Huawei-hardened `libVersion 2.0` video extension repository for [XianStream](https://github.com/ZachDreamZ/XianStream).**  
*14 lawful plugins · Zero telemetry · Zero dangerous permissions · Loaded in the XianStream host process, separate from legacy Mihon/Tachiyomi manga plugins.*

<br />

[Quick Install](#-quick-install-in-xianstream) • [Extension Catalog](#-extension-catalog-14-plugins) • [Architecture](#-architecture--host-loading) • [Huawei Compliance](#-huawei-appgallery--harmonyos-pure-mode-compliance) • [One-Click Publish](#-developer--maintainer-guide)

</div>

<br />
<img src="assets/divider-jade.svg" alt="" width="100%" />
<br />

## ⚡ Quick Install in XianStream

1. Open **XianStream** (`app.xianstream`) on your device.
2. Navigate to **Settings → Browse → Extension repos → Add**.
3. Paste the official repository index URL below and tap **Add**:

```text
https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json
```

> **Note:** Legacy Mihon / Tachiyomi `1.4` and `1.6` manga repositories are intentionally rejected by XianStream's `ExtensionLoader` (`feature: xianstream.extension`, `libVersion == 2.0`).

<br />
<img src="assets/divider-jade.svg" alt="" width="100%" />
<br />

## 🧩 Extension Catalog (14 Plugins)

<table>
  <thead>
    <tr>
      <th align="center" width="76">Icon</th>
      <th align="left">Extension</th>
      <th align="left">Package ID &amp; Policy</th>
      <th align="left">Capabilities</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.youtubedonghua.png" width="52" height="52" alt="Official YouTube Donghua" /></td>
      <td><strong>Official YouTube Donghua</strong><br /><sub>7 Verified Official Channels</sub></td>
      <td><code>app.xianstream.extension.all.youtubedonghua</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.11" /></td>
      <td>Pre-loaded with <strong>Made By Bilibili</strong>, <strong>Tencent Video Animation</strong>, <strong>YOUKU English Animation</strong>, <strong>iQIYI Animation</strong>, <strong>Muse Asia</strong>, <strong>Muse Philippines</strong>, and <strong>Ani-One Asia</strong> Atom feeds + custom channels &amp; Piped resolver.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.rssvideofeed.png" width="52" height="52" alt="RSS & JSON Video Feeds" /></td>
      <td><strong>RSS &amp; JSON Video Feeds</strong><br /><sub>MRSS · Atom · JSON Feed v1.1</sub></td>
      <td><code>app.xianstream.extension.all.rssvideofeed</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.11" /></td>
      <td>Universal video feed reader supporting RSS <code>&lt;enclosure&gt;</code>, Media RSS <code>&lt;media:content&gt;</code>, and JSON Feed <code>attachments[]</code> with direct MP4/MKV/HLS playback and VTT/SRT/ASS subtitle tracks.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.jellyfinemby.png" width="52" height="52" alt="Jellyfin & Emby" /></td>
      <td><strong>Jellyfin &amp; Emby</strong><br /><sub>Self-Hosted Media Server</sub></td>
      <td><code>app.xianstream.extension.all.jellyfinemby</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_%2B_LAN-B88938?style=flat-square" alt="v2.0.11" /></td>
      <td>Direct lossless streaming (<code>static=true</code>) from your personal Jellyfin/Emby Donghua library with HLS fallback, optional library filtering, and external subtitle loading.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.plexdonghua.png" width="52" height="52" alt="Plex Donghua" /></td>
      <td><strong>Plex Donghua</strong><br /><sub>Self-Hosted Plex Server</sub></td>
      <td><code>app.xianstream.extension.all.plexdonghua</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_%2B_LAN-B88938?style=flat-square" alt="v2.0.11" /></td>
      <td>Connects via <code>X-Plex-Token</code>, auto-discovers TV/Donghua sections, and streams original lossless <code>/library/parts/...</code> files with sidecar subtitles.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.webdavnas.png" width="52" height="52" alt="WebDAV & NAS Direct" /></td>
      <td><strong>WebDAV &amp; NAS Direct</strong><br /><sub>Nextcloud · Synology · rclone</sub></td>
      <td><code>app.xianstream.extension.all.webdavnas</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_%2B_LAN-B88938?style=flat-square" alt="v2.0.11" /></td>
      <td>Browses WebDAV series folders via <code>PROPFIND</code>, detects <code>poster.jpg</code>/<code>cover.jpg</code> art, pairs matching <code>.srt</code>/<code>.ass</code>/<code>.vtt</code> subtitles, and streams lossless MP4/MKV/WebM/HLS with HTTP Basic Auth.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.internetarchive.png" width="52" height="52" alt="Internet Archive Animation" /></td>
      <td><strong>Internet Archive Animation</strong><br /><sub>Public Domain &amp; CC Catalog</sub></td>
      <td><code>app.xianstream.extension.all.internetarchive</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.11" /></td>
      <td>Uses <code>archive.org</code>'s official Advanced Search &amp; Metadata JSON APIs to browse and stream public-domain and Creative Commons animation in original MP4/MKV with matched subtitles.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.peertubeanimation.png" width="52" height="52" alt="PeerTube Open Animation" /></td>
      <td><strong>PeerTube Open Animation</strong><br /><sub>Federated Open Video API</sub></td>
      <td><code>app.xianstream.extension.all.peertubeanimation</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.11" /></td>
      <td>Connects to any public PeerTube REST API v1 instance to browse independent &amp; CC animation, resolving HLS master playlists, direct MP4 files, and WebVTT captions.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.m3uplaylist.png" width="52" height="52" alt="M3U / M3U8 Playlists" /></td>
      <td><strong>M3U / M3U8 Playlists</strong><br /><sub>Personal &amp; Open Playlists</sub></td>
      <td><code>app.xianstream.extension.all.m3uplaylist</code><br /><img src="https://img.shields.io/badge/v2.0.11-HTTPS_%2B_LAN-B88938?style=flat-square" alt="v2.0.11" /></td>
      <td>Parses one or more M3U/M3U8 playlists, groups <code>#EXTINF</code> entries by <code>group-title</code> with <code>tvg-logo</code> artwork, and streams HLS/DASH/MP4/MKV entries directly.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.luciferdonghua.png" width="52" height="52" alt="Lucifer Donghua" /></td>
      <td><strong>Lucifer Donghua</strong><br /><sub>Lawful · animestream catalogue · Dailymotion HLS</sub></td>
      <td><code>app.xianstream.extension.all.luciferdonghua</code><br /><img src="https://img.shields.io/badge/v2.0.12-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.12" /></td>
      <td>Browses the series archive and latest updates, reads <code>.eplister</code> episode lists, and resolves Dailymotion HLS masters with subtitle tracks plus mirror-embed fallbacks.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.donghuastream.png" width="52" height="52" alt="DonghuaStream" /></td>
      <td><strong>DonghuaStream</strong><br /><sub>Lawful · Multi-subtitle Donghua Library</sub></td>
      <td><code>app.xianstream.extension.all.donghuastream</code><br /><img src="https://img.shields.io/badge/v2.0.12-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.12" /></td>
      <td>Series archive, latest updates, and search with paginated <code>/anime/</code> pages, full episode lists, and Dailymotion HLS resolution with subtitle tracks and embed fallbacks.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.mydonghua.png" width="52" height="52" alt="MyDonghua" /></td>
      <td><strong>MyDonghua</strong><br /><sub>Lawful · WP REST + Dailymotion HLS</sub></td>
      <td><code>app.xianstream.extension.all.mydonghua</code><br /><img src="https://img.shields.io/badge/v2.0.12-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.12" /></td>
      <td>Latest updates from the <code>/wp-json/wp/v2/anime</code> REST feed, archive &amp; search cards, episode cards, base64 server buttons, and Dailymotion HLS with subtitles.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.anime4i.png" width="52" height="52" alt="Anime4i" /></td>
      <td><strong>Anime4i</strong><br /><sub>Lawful · animestream catalogue · Dailymotion HLS</sub></td>
      <td><code>app.xianstream.extension.all.anime4i</code><br /><img src="https://img.shields.io/badge/v2.0.12-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.12" /></td>
      <td>Series archive, latest updates, and search with the hardened animestream parser (`.eplister`/`.episodelist` + whole-page fallback), resolving Dailymotion HLS masters with subtitle tracks.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.donghuakai.png" width="52" height="52" alt="DonghuaKai" /></td>
      <td><strong>DonghuaKai</strong><br /><sub>Lawful · JSON API aggregator · Dailymotion HLS</sub></td>
      <td><code>app.xianstream.extension.all.donghuakai</code><br /><img src="https://img.shields.io/badge/v2.0.12-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.12" /></td>
      <td>JSON API browsing (`/api/series`, `/api/home`, search), episode lists from series detail, and per-episode token sources resolved to Dailymotion HLS with subtitles.</td>
    </tr>
    <tr>
      <td align="center"><img src="icon/app.xianstream.extension.all.misterdonghua.png" width="52" height="52" alt="Mister Donghua" /></td>
      <td><strong>Mister Donghua</strong><br /><sub>Lawful · animestream catalogue · Dailymotion HLS</sub></td>
      <td><code>app.xianstream.extension.all.misterdonghua</code><br /><img src="https://img.shields.io/badge/v2.0.12-HTTPS_Only-0F6B50?style=flat-square" alt="v2.0.12" /></td>
      <td>Series archive with true popular ordering (`order=popular`), latest updates and search, hardened animestream parsing with whole-page fallbacks, and Dailymotion HLS playback with subtitles.</td>
    </tr>
  </tbody>
</table>

<br />
<img src="assets/divider-jade.svg" alt="" width="100%" />
<br />

## 🏛️ Architecture & Host Loading

<div align="center">
  <img src="assets/architecture-flow.svg" alt="XianStream Extension Isolation & Streaming Pipeline" width="100%" />
</div>

<br />
<img src="assets/divider-jade.svg" alt="" width="100%" />
<br />

## 🛡️ Huawei AppGallery & HarmonyOS Pure Mode Compliance

<div align="center">
  <img src="assets/huawei-compliance-badge.svg" alt="Huawei & Android 15 Compliance Strip" width="100%" />
</div>

<br />

| Security & Quality Check | Implementation in `xianstream-extensions` |
| :--- | :--- |
| **Target SDK & 64-Bit Hygiene** | `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`, pure DEX/Kotlin (`compileOnly` API stub, zero unsafe native binaries). |
| **APK Signature Scheme v2 & v3** | Release builds enable V1 + V2 + V3 signing and run `apksigner verify --verbose --print-certs` in CI before publishing. |
| **Zero Committed Secrets** | `.gitignore` blocks all `*.jks` / `*.keystore` files; CI loads release keys exclusively from encrypted GitHub Actions Secrets (`XIANSTREAM_KEYSTORE_B64`). |
| **Zero Runtime Permissions** | Every extension `AndroidManifest.xml` declares **0 `<uses-permission>`** tags. |
| **Network Security Config** | No blanket `usesCleartextTraffic="true"`. All extensions enforce HTTPS globally via `res/xml/network_security_config.xml` (LAN-only cleartext restricted to self-hosted plugins). |
| **Backup & Data Protection** | `android:allowBackup="false"`, `android:fullBackupContent="false"`, and API 31+ `res/xml/data_extraction_rules.xml` prevent leaking user API keys/tokens. |
| **Release Build Hardening** | `isDebuggable = false`. R8 minification stays **off** so coroutine `Continuation` signatures remain intact for the host classloader. `proguard-rules.pro` is kept as a guard if minification is re-enabled later. |
| **Privacy & Legal Clarity** | Zero analytics/ad SDKs, documented [PRIVACY.md](PRIVACY.md), [SECURITY.md](SECURITY.md), and [Apache 2.0 License](LICENSE). |

<br />
<img src="assets/divider-jade.svg" alt="" width="100%" />
<br />

## 🛠️ Developer & Maintainer Guide

<details>
<summary><strong>Initial keystore and GitHub Secrets setup</strong></summary>

<br />

Ensure [GitHub CLI (`gh`)](https://cli.github.com/) is signed in (`gh auth login`), then run the setup script only for a brand-new repository that does not already have a trusted fingerprint:

- **Windows (PowerShell):** `.\setup-and-publish.ps1`
- **Linux / macOS:** `./setup-and-publish.sh`

These scripts refuse to rotate an existing signing key and never push to `main`. Source changes go through pull requests; merging to `main` publishes signed APKs.

</details>

<br />

<div align="center">

**[Privacy Policy](PRIVACY.md)** • **[Security Policy](SECURITY.md)** • **[Contributing](CONTRIBUTING.md)** • **[XianStream App Repo](https://github.com/ZachDreamZ/XianStream)**

<sub>Crafted in Jade &amp; Ink for XianStream v2.0</sub>

</div>
