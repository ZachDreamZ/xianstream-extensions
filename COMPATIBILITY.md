# Compatibility & Communication

How every extension in this repository talks to XianStream, which app
versions it works with, and how to report problems so they can be fixed
fast.

## The contract (verified against the app source)

`ExtensionLoader.kt` in `ZachDreamZ/XianStream`
(`app/src/main/java/eu/kanade/tachiyomi/extension/util/ExtensionLoader.kt`)
loads an APK as an extension only when **all** of these hold:

| Requirement | Value every module here satisfies |
| --- | --- |
| Feature flag | `<uses-feature android:name="xianstream.extension"/>` |
| `xianstream.extensionLib` meta-data | `2.0` — the only entry in `SUPPORTED_LIB_VERSIONS` |
| `xianstream.name` meta-data | display name shown in-app |
| `xianstream.extension.class` meta-data | no-arg class implementing `Source`/`VideoSource` (or a `SourceFactory`) |
| `xianstream.contentWarning` meta-data | `0` (Safe) |
| `versionName` | non-empty (`2.0.x`) |
| Signing | signed, and trusted against the store fingerprint in `repo.json` |

Extensions are loaded with a delegate-last classloader whose parent is
the app's own classloader, so at runtime the `eu.kanade.tachiyomi.*`
classes come from the app (`source-api` module), not from the APK. That
is why every module declares the stub as `compileOnly`: the APK must
only use APIs the stub/app actually provide.

## Which app versions work

- **Current app builds** (libVersion `2.0` in `SUPPORTED_LIB_VERSIONS`):
  the donghua website extensions can load. The app's `source-api` signatures
  (`Source`, `VideoSource.getVideoList`, `SManga`/`SChapter`/`Video`/
  `SubtitleTrack`) match the stub in this repo exactly.
  Current published catalog versions are `2.0.11`/`code 11` for unchanged
  extensions and `2.0.12`/`code 12` for extensions whose parsers or shared
  runtime code changed. `SUPPORTED_LIB_VERSIONS` remains `listOf(2.0)`,
  and the stub `Video`/`SubtitleTrack` models match the host `source-api`.
- **Older app builds** that already support libVersion `2.0` load the
  same APKs unchanged — extensions only use the stable
  `Source`/`VideoSource` surface and `org.json`/OkHttp classes the app
  provides. Legacy Mihon/Tachiyomi `1.4`/`1.6` repositories remain
  rejected by design (both sides).
- **Newer app builds**: as long as libVersion stays `2.0`, existing
  APKs keep loading; no re-signing or repackaging is needed.
- **Android versions**: modules use `minSdk 26` / `targetSdk 35`
  (Android 8–16), request **zero permissions**, and forbid cleartext
  traffic (`network_security_config.xml`) — every site below is HTTPS.
- **Updates**: the PRIVATE installer requires `versionCode >=` the
  installed one and the **same signing key**; when both a shared and a
  private copy exist, the loader picks the higher `versionCode`.
  Releases therefore only ever raise `versionCode` (currently `11` or `12`
  depending on the extension) and must never be re-signed with a different key.

## Site support matrix

| Source | Lawful | Browsing | Episodes | Playback | Known site-side gaps |
| --- | --- | --- | --- | --- | --- |
| Lucifer Donghua | ✓ | `/anime/`, `?order=update`, `/?s=` | `.eplister` (+`.episodelist`/slug-scan fallbacks) | Dailymotion HLS + subs | Range-pack posts (e.g. `01–10`) are single chapters on-site |
| DonghuaStream | ✓ | same pattern | same parser | Dailymotion HLS + subs, mirror embeds | Some series only host recent eps (e.g. Peerless starts at ep273; older eps 404 on-site) |
| MyDonghua | ✓ | WP REST `/wp-json/wp/v2/anime` + HTML archive/search | `.episode-card` lists | Dailymotion HLS + subs | Season posts render a window (latest 56); older numbers belong to earlier season posts |
| Anime4i | ✓ | `/anime/`, `?order=update`, `/?s=` | same animestream parser | Dailymotion HLS + subs, mirror embeds | — |
| AnimeKhor | ✓ | Series archive and search | Episode pages | Dailymotion HLS | Subtitle languages and resolutions vary |
| Narul Donghua | ✓ | Series archive and search | Episode pages | Dailymotion HLS | Subtitle languages and resolutions vary |
| AnimeXin | ✓ | Series archive and search | Episode pages | Dailymotion HLS | Subtitle languages and resolutions vary |
| DonghuaFans | ✓ | Series archive and search | Episode pages | Dailymotion HLS | Captions may be auto-generated |
| DonghuaKai | ✓ | JSON `/api/series`, `/api/home`, `?search=` | `/api/series/<slug>` episodes | `/api/watch/<slug>/<n>/token` → Dailymotion HLS + subs | Token sources vary per episode/server |
| Mister Donghua | ✓ | `/anime/`, `?order=popular`/`update`, `/?s=` | same animestream parser | Dailymotion HLS + subs, `/v/N/` mirror embeds | `misterdonghua.in` is a player shell only — catalog is on `.com` |

Tested and **rejected** (evidence recorded during scouting):
`chinesedonghua.com` (catalog fine, but its `cdn.9animez.to` streams
return Cloudflare 403 from a clean client and only offered 360p —
playback not provable), `donghuastream.co.in` (domain now redirects to
a gambling site), `misterdonghua.in` (player landing page only, no
catalog), `hianime.to` (unreachable from the test environment).

## Reporting a problem (makes fixes fast)

Include all of these — each one removes a round-trip:

1. App version (Settings → About) and extension version (e.g. `2.0.5`).
2. Site + exact series URL and episode number that misbehaves.
3. What happens: missing episodes (how many, which numbers), wrong
   chapters, or playback error (note any on-screen message).
4. Whether the same series/episode works in a browser on the device.

Example: "XianStream v0.21.3.31, Lucifer Donghua 2.0.6 — Renegade Immortal
shows episodes 1–170 but 171+ missing; works in browser."
