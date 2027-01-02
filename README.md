<div align="center">

<img src="assets/extensions.webp" width="100%" alt="XianStream · Extensions" />

**Choose the donghua websites you want to browse in XianStream.**

[![Get the app](https://img.shields.io/badge/XianStream-Get_the_app-E8C06A?style=flat-square&labelColor=0B1B1B)](https://github.com/ZachDreamZ/XianStream/releases)
[![Publish](https://img.shields.io/github/actions/workflow/status/ZachDreamZ/xianstream-extensions/build-and-publish-extensions.yml?branch=main&style=flat-square&label=Publish&labelColor=0B1B1B&color=5EE6B8)](https://github.com/ZachDreamZ/xianstream-extensions/actions/workflows/build-and-publish-extensions.yml)
[![API](https://img.shields.io/badge/Extension_API-2.0-5EE6B8?style=flat-square&labelColor=0B1B1B)](COMPATIBILITY.md)

[Install](#install) · [Catalog](#catalog) · [Troubleshooting](#troubleshooting) · [Development](#development)

</div>

## Install

1. In [XianStream](https://github.com/ZachDreamZ/XianStream/releases), open **More → Settings → Browse → Extension stores**.
2. Add the following URL. If the store is already listed, skip this step.

```text
https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json
```

3. Open **Browse → Extensions** and install the sources you want. You can update them here without reinstalling the player.

## Catalog

Select an icon to visit the website. Each manifest lists the extension version, package name and source address. The [published index](index.min.json) lists the builds available in the app.

| Icon | Source | Website | Details |
| :---: | :--- | :--- | :--- |
| [<img src="icon/app.xianstream.extension.all.anime4i.png" width="36" height="36" alt="Anime4i" />](https://anime4i.com) | **[Anime4i](https://anime4i.com)** | [anime4i.com](https://anime4i.com) | [Manifest](manifests/anime4i.json) |
| [<img src="icon/app.xianstream.extension.all.animekhor.png" width="36" height="36" alt="AnimeKhor" />](https://animekhor.org) | **[AnimeKhor](https://animekhor.org)** | [animekhor.org](https://animekhor.org) | [Manifest](manifests/animekhor.json) |
| [<img src="icon/app.xianstream.extension.all.naruldonghua.png" width="36" height="36" alt="Narul Donghua" />](https://naruldonghua.com) | **[Narul Donghua](https://naruldonghua.com)** | [naruldonghua.com](https://naruldonghua.com) | [Manifest](manifests/naruldonghua.json) |
| [<img src="icon/app.xianstream.extension.all.animexin.png" width="36" height="36" alt="AnimeXin" />](https://animexin.dev) | **[AnimeXin](https://animexin.dev)** | [animexin.dev](https://animexin.dev) | [Manifest](manifests/animexin.json) |
| [<img src="icon/app.xianstream.extension.all.donghuafans.png" width="36" height="36" alt="DonghuaFans" />](https://donghuafans.com) | **[DonghuaFans](https://donghuafans.com)** | [donghuafans.com](https://donghuafans.com) | [Manifest](manifests/donghuafans.json) |
| [<img src="icon/app.xianstream.extension.all.donghuakai.png" width="36" height="36" alt="DonghuaKai" />](https://donghuakai.com) | **[DonghuaKai](https://donghuakai.com)** | [donghuakai.com](https://donghuakai.com) | [Manifest](manifests/donghuakai.json) |
| [<img src="icon/app.xianstream.extension.all.donghuastream.png" width="36" height="36" alt="DonghuaStream" />](https://donghuastream.org) | **[DonghuaStream](https://donghuastream.org)** | [donghuastream.org](https://donghuastream.org) | [Manifest](manifests/donghuastream.json) |
| [<img src="icon/app.xianstream.extension.all.luciferdonghua.png" width="36" height="36" alt="Lucifer Donghua" />](https://luciferdonghua.in) | **[Lucifer Donghua](https://luciferdonghua.in)** | [luciferdonghua.in](https://luciferdonghua.in) | [Manifest](manifests/lucifer-donghua.json) |
| [<img src="icon/app.xianstream.extension.all.misterdonghua.png" width="36" height="36" alt="Mister Donghua" />](https://misterdonghua.com) | **[Mister Donghua](https://misterdonghua.com)** | [misterdonghua.com](https://misterdonghua.com) | [Manifest](manifests/misterdonghua.json) |
| [<img src="icon/app.xianstream.extension.all.mydonghua.png" width="36" height="36" alt="MyDonghua" />](https://mydonghua.com) | **[MyDonghua](https://mydonghua.com)** | [mydonghua.com](https://mydonghua.com) | [Manifest](manifests/mydonghua.json) |

English subtitles, video quality and offline downloads depend on the streams available for each episode. These extensions connect to independent websites and do not host video. Only access content you have permission to use.

## Troubleshooting

| Problem | What to check |
| :--- | :--- |
| No sources appear | Confirm the store URL ends in `index.min.json`. XianStream uses video extensions, not Mihon or Tachiyomi manga repositories. |
| Android blocks installation | On EMUI or HarmonyOS, try **More → Settings → Advanced → Extensions → Installer → Private**. |
| A quality or subtitle is missing | Update the extension and check another episode. A website may offer different streams for each episode. |

If a source still fails, [report the issue](https://github.com/ZachDreamZ/xianstream-extensions/issues) with the app version, extension version, episode and steps to reproduce. Leave out cookies and signed stream URLs.

## Development

Start with the [compatibility guide](COMPATIBILITY.md) and [contribution guide](CONTRIBUTING.md). Each [source module](extensions/) has a corresponding [manifest](manifests/) and [catalog icon](icon/).

The [publish workflow](.github/workflows/build-and-publish-extensions.yml) builds and verifies signed APKs before updating the catalog. Install only extensions from stores you trust.

<details>
<summary><strong>Initial keystore and GitHub Secrets setup</strong></summary>

<br />

Ensure [GitHub CLI (`gh`)](https://cli.github.com/) is signed in (`gh auth login`), then run the setup script only for a brand-new repository that does not already have a trusted fingerprint:

- **Windows (PowerShell):** `.\setup-and-publish.ps1`
- **Linux / macOS:** `./setup-and-publish.sh`

These scripts refuse to rotate an existing signing key and never push to `main`. Source changes go through pull requests; merging to `main` publishes signed APKs.

</details>

---

[Privacy](PRIVACY.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md) · [XianStream app](https://github.com/ZachDreamZ/XianStream)
