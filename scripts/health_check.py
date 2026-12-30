#!/usr/bin/env python3
"""Static manifest/index integrity check + live endpoint health probe for XianStream extensions."""
from __future__ import annotations

import argparse
import base64
import concurrent.futures
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path

if __package__:
    from .generate_index import generate_source_id
else:
    from generate_index import generate_source_id


DEFAULT_UA = "XianStream-HealthCheck/2.0 (Android; +https://github.com/ZachDreamZ/xianstream-extensions)"
TRANSIENT_HTTP = {403, 408, 425, 429, 500, 502, 503, 504, 520, 521, 522, 523, 524, 525, 526}
ANTIBOT_MARKERS = (
    "cf-browser-verification",
    "attention required",
    "just a moment",
    "checking your browser",
    "enable javascript and cookies",
)

ANIMESTREAM_SITES = {
    "anime4i": "https://anime4i.com",
    "donghuastream": "https://donghuastream.org",
    "lucifer-donghua": "https://luciferdonghua.in",
    "misterdonghua": "https://misterdonghua.com",
}

SELF_HOSTED_OR_CUSTOM = {
    "jellyfin-emby",
    "m3u-playlist",
    "plex-donghua",
    "rss-video-feed",
    "webdav-nas",
}

DM_REGEX = re.compile(
    r"(?:geo\.dailymotion\.com/player/[^\"'']*?[?&]video=|dailymotion\.com/(?:embed/)?video/|player\.dailymotion\.com/[^\"'']*?[?&]video=)([A-Za-z0-9]+)",
    re.IGNORECASE,
)


@dataclass
class ProbeResult:
    ext_id: str
    status: str  # OK, WARN, FAIL, SKIP
    latency_ms: int
    detail: str
    attempts: int = 1


def fetch_text(url: str, ua: str, timeout: int = 12) -> tuple[int, str]:
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": ua,
            "Accept": "text/html,application/json,application/xml;q=0.9,*/*;q=0.8",
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read()
        return resp.status, raw.decode("utf-8", errors="replace")


def looks_like_antibot(body: str) -> bool:
    lowered = body[:4000].lower()
    return any(marker in lowered for marker in ANTIBOT_MARKERS)


def http_status_for_error(exc: BaseException) -> str:
    if isinstance(exc, urllib.error.HTTPError) and exc.code in TRANSIENT_HTTP:
        return "WARN"
    if isinstance(exc, (TimeoutError, urllib.error.URLError)):
        return "WARN"
    return "FAIL"


def playable_stream_url(url: str) -> bool:
    lowered = url.lower()
    return any(token in lowered for token in (".m3u8", ".mp4", ".mkv", ".webm", ".mpd", "/download/", "googlevideo.com"))


def check_static_manifests(root: Path) -> list[str]:
    errors: list[str] = []
    manifests_dir = root / "manifests"
    index_path = root / "index.min.json"
    apk_dir = root / "apk"

    if not index_path.exists():
        errors.append("Missing index.min.json")
        return errors

    index_entries = {}
    for entry in json.loads(index_path.read_text(encoding="utf-8")):
        pkg = entry.get("pkg")
        if pkg in index_entries:
            errors.append(f"index.min.json: duplicate package {pkg}")
        index_entries[pkg] = entry
    manifest_packages = set()

    for manifest_file in sorted(manifests_dir.glob("*.json")):
        ext_id = manifest_file.stem
        data = json.loads(manifest_file.read_text(encoding="utf-8"))
        pkg = data.get("pkg", "")
        if pkg in manifest_packages:
            errors.append(f"{ext_id}: duplicate manifest package {pkg}")
        manifest_packages.add(pkg)
        version = str(data.get("version", ""))
        code = int(data.get("code", -1))
        apk = str(data.get("apk", ""))

        gradle_file = root / "extensions" / ext_id / "build.gradle.kts"
        if not gradle_file.exists():
            errors.append(f"{ext_id}: missing {gradle_file.relative_to(root)}")
        else:
            gradle_text = gradle_file.read_text(encoding="utf-8")
            if f'versionName = "{version}"' not in gradle_text:
                errors.append(f"{ext_id}: build.gradle.kts versionName != {version}")
            if not re.search(rf"(?m)^\s*versionCode\s*=\s*{code}\s*(?://.*)?$", gradle_text):
                errors.append(f"{ext_id}: build.gradle.kts versionCode != {code}")

        if apk_dir.is_dir() and not (apk_dir / apk).exists():
            prefix = apk.rsplit("-v", 1)[0] + "-v" if "-v" in apk else apk
            previous = sorted(apk_dir.glob(f"{prefix}*.apk")) if prefix != apk else []
            if not previous:
                errors.append(f"{ext_id}: missing staged APK apk/{apk}")

        idx_entry = index_entries.get(pkg)
        if not idx_entry:
            errors.append(f"{ext_id}: missing from index.min.json ({pkg})")
        else:
            expected = dict(data)
            expected["sources"] = []
            for source in data.get("sources", []):
                normalized = dict(source)
                version_id = normalized.pop("versionId", 1)
                if not normalized.get("id"):
                    normalized["id"] = generate_source_id(
                        normalized["name"], normalized["lang"], int(version_id)
                    )
                expected["sources"].append(normalized)
            if "sources" not in data:
                expected.pop("sources")
            if idx_entry != expected:
                errors.append(f"{ext_id}: index.min.json out of sync with manifest")

    for pkg in sorted(index_entries.keys() - manifest_packages, key=str):
        errors.append(f"index.min.json: orphaned package {pkg}")
    return errors


def resolve_dailymotion_stream(access_id: str, ua: str) -> tuple[str, str]:
    try:
        code, payload = fetch_text(f"https://www.dailymotion.com/player/metadata/video/{access_id}", ua)
    except Exception as exc:
        return http_status_for_error(exc), f"DM metadata {exc}"
    if looks_like_antibot(payload):
        return "WARN", "DM metadata anti-bot challenge"
    try:
        data = json.loads(payload)
    except json.JSONDecodeError:
        return "WARN", f"HTTP {code}, DM metadata was not JSON"
    qualities = data.get("qualities") or {}
    for key in ("auto", *sorted((k for k in qualities if k != "auto"), reverse=True)):
        items = qualities.get(key) or []
        if isinstance(items, list):
            for item in items:
                url = str((item or {}).get("url") or "").strip()
                if url and playable_stream_url(url):
                    return "OK", f"DM:{access_id} {key}"
                if url.startswith("http"):
                    return "OK", f"DM:{access_id} {key}"
    return "FAIL", f"DM:{access_id} metadata had no playable stream"


def probe_animestream(ext_id: str, base_url: str, ua: str) -> ProbeResult:
    t0 = time.monotonic()
    try:
        code, html = fetch_text(f"{base_url}/anime/?status=&type=&order=popular", ua)
        if looks_like_antibot(html):
            return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, anti-bot challenge")
        anchor_tags = re.findall(r"""<a\s+[^>]*itemprop=["']url["'][^>]*>""", html, re.I)
        anime_cards = []
        for tag in anchor_tags:
            m = re.search(r"""\bhref=["']([^"']+)["']""", tag, re.I)
            if m and "/anime/" in m.group(1):
                anime_cards.append(m.group(1))
        if not anime_cards:
            return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, 0 series cards matched")

        first_series = anime_cards[0] if anime_cards[0].startswith("http") else f"{base_url}{anime_cards[0]}"
        _, s_html = fetch_text(first_series, ua)
        if looks_like_antibot(s_html):
            return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), "series page anti-bot challenge")
        ep_links = re.findall(r"""<a\s+[^>]*href=["']([^"']+)["']""", s_html, re.I)
        ep_candidates = [u for u in ep_links if "-episode-" in u or "-ep-" in u]
        if not ep_candidates:
            return ProbeResult(
                ext_id,
                "FAIL",
                int((time.monotonic() - t0) * 1000),
                f"HTTP {code}, {len(anime_cards)} cards, 0 episodes",
            )
        ep_url = ep_candidates[0] if ep_candidates[0].startswith("http") else f"{base_url}{ep_candidates[0]}"
        _, e_html = fetch_text(ep_url, ua)
        if looks_like_antibot(e_html):
            return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), "episode page anti-bot challenge")
        dm_ids = DM_REGEX.findall(e_html)
        if dm_ids:
            stream_status, stream_detail = resolve_dailymotion_stream(dm_ids[0], ua)
            status = "OK" if stream_status == "OK" else stream_status
            return ProbeResult(
                ext_id,
                status,
                int((time.monotonic() - t0) * 1000),
                f"HTTP {code}, {len(anime_cards)} cards, {len(ep_candidates)} eps, {stream_detail}",
            )
        if "<iframe" in e_html.lower():
            return ProbeResult(
                ext_id,
                "OK",
                int((time.monotonic() - t0) * 1000),
                f"HTTP {code}, {len(anime_cards)} cards, {len(ep_candidates)} eps, iframe mirror",
            )
        return ProbeResult(
            ext_id,
            "FAIL",
            int((time.monotonic() - t0) * 1000),
            f"HTTP {code}, {len(ep_candidates)} eps, no playable stream",
        )
    except urllib.error.HTTPError as exc:
        status = "WARN" if exc.code in TRANSIENT_HTTP else "FAIL"
        return ProbeResult(ext_id, status, int((time.monotonic() - t0) * 1000), f"HTTP {exc.code} ({exc.reason})")
    except Exception as exc:
        return ProbeResult(ext_id, http_status_for_error(exc), int((time.monotonic() - t0) * 1000), str(exc)[:80])


def probe_extension(ext_id: str, ua: str) -> ProbeResult:
    if ext_id in SELF_HOSTED_OR_CUSTOM:
        return ProbeResult(ext_id, "SKIP", 0, "Self-hosted / user-configured URL")

    if ext_id in ANIMESTREAM_SITES:
        return probe_animestream(ext_id, ANIMESTREAM_SITES[ext_id], ua)

    t0 = time.monotonic()
    try:
        if ext_id == "mydonghua":
            code, body = fetch_text("https://mydonghua.com/wp-json/wp/v2/anime?per_page=3&_fields=id,link", ua)
            arr = json.loads(body)
            if not isinstance(arr, list) or not arr:
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {0 if not isinstance(arr, list) else len(arr)} WP REST items")
            series_url = arr[0].get("link") or ""
            if not series_url:
                return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), "WP REST item missing link")
            _, series_html = fetch_text(series_url, ua)
            if looks_like_antibot(series_html):
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), "series page anti-bot challenge")
            ep_links = [u for u in re.findall(r"""href=["']([^"']+)["']""", series_html, re.I) if "/watch/" in u]
            if not ep_links:
                return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(arr)} series, 0 episodes")
            ep_url = ep_links[0] if ep_links[0].startswith("http") else f"https://mydonghua.com{ep_links[0]}"
            _, ep_html = fetch_text(ep_url, ua)
            expanded = ep_html
            for encoded in re.findall(r"""data-embed=["']([^"']+)["']""", ep_html, re.I):
                try:
                    decoded = base64.b64decode(encoded).decode("utf-8", errors="replace")
                except Exception:
                    continue
                if "<iframe" in decoded.lower():
                    expanded += "\n" + decoded
            dm_ids = DM_REGEX.findall(expanded)
            if dm_ids:
                stream_status, stream_detail = resolve_dailymotion_stream(dm_ids[0], ua)
                return ProbeResult(ext_id, stream_status, int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(ep_links)} eps, {stream_detail}")
            if looks_like_antibot(ep_html):
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), "episode page anti-bot challenge")
            if "<iframe" in expanded.lower():
                return ProbeResult(ext_id, "OK", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(ep_links)} eps, iframe embed")
            return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), f"{len(ep_links)} eps, no playable stream")

        if ext_id == "donghuakai":
            code, body = fetch_text("https://donghuakai.com/api/series?page=1&limit=5", ua)
            data = json.loads(body).get("data", [])
            if not data:
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, 0 API series")
            slug = data[0].get("slug") or ""
            _, detail_body = fetch_text(f"https://donghuakai.com/api/series/{slug}", ua)
            detail = json.loads(detail_body)
            episodes = detail.get("episodes") or detail.get("eps") or []
            if not episodes:
                return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), f"HTTP {code}, series {slug} has 0 episodes")
            number = str(episodes[0].get("num") or episodes[0].get("number") or "1")
            _, token_body = fetch_text(f"https://donghuakai.com/api/watch/{slug}/{number}/token", ua)
            token = json.loads(token_body)
            sources = token.get("sources") or {}
            dm_id = ""
            for items in sources.values():
                if not isinstance(items, list):
                    continue
                for item in items:
                    embed = str((item or {}).get("embed_url") or "")
                    found = DM_REGEX.findall(embed)
                    if found:
                        dm_id = found[0]
                        break
                if dm_id:
                    break
            if not dm_id:
                source_count = sum(len(items) for items in sources.values() if isinstance(items, list))
                if source_count:
                    return ProbeResult(
                        ext_id,
                        "WARN",
                        int((time.monotonic() - t0) * 1000),
                        f"{len(episodes)} eps, token listed {source_count} source(s) without a Dailymotion embed URL",
                    )
                return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), f"{len(episodes)} eps, token had no playable source")
            stream_status, stream_detail = resolve_dailymotion_stream(dm_id, ua)
            return ProbeResult(ext_id, stream_status, int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(episodes)} eps, {stream_detail}")

        if ext_id == "internet-archive":
            code, body = fetch_text(
                "https://archive.org/advancedsearch.php?q=mediatype:movies+AND+subject:animation&fl[]=identifier&rows=3&output=json",
                ua,
            )
            docs = json.loads(body).get("response", {}).get("docs", [])
            if not docs:
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, 0 archive docs")
            identifier = docs[0].get("identifier")
            _, meta_body = fetch_text(f"https://archive.org/metadata/{identifier}", ua)
            files = json.loads(meta_body).get("files") or []
            videos = [f.get("name", "") for f in files if str(f.get("name", "")).lower().endswith((".mp4", ".mkv", ".webm"))]
            if not videos:
                return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), f"{identifier} metadata had 0 video files")
            stream = f"https://archive.org/download/{identifier}/{videos[0]}"
            return ProbeResult(ext_id, "OK", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(docs)} docs, {len(videos)} videos, {stream}")

        if ext_id == "peertube-animation":
            code, body = fetch_text("https://peertube.tv/api/v1/videos?sort=-views&nsfw=false&count=3", ua)
            data = json.loads(body).get("data", [])
            if not data:
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, 0 PeerTube videos")
            uuid = data[0].get("uuid")
            _, detail_body = fetch_text(f"https://peertube.tv/api/v1/videos/{uuid}", ua)
            detail = json.loads(detail_body)
            playlists = detail.get("streamingPlaylists") or []
            files = detail.get("files") or []
            stream = ""
            for playlist in playlists:
                stream = str(playlist.get("playlistUrl") or "")
                if stream:
                    break
            if not stream:
                for item in files:
                    stream = str(item.get("fileUrl") or item.get("fileDownloadUrl") or "")
                    if stream:
                        break
            if not stream:
                return ProbeResult(ext_id, "FAIL", int((time.monotonic() - t0) * 1000), f"{uuid} had no HLS/MP4 stream")
            return ProbeResult(ext_id, "OK", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(data)} videos, stream {stream}")

        if ext_id == "youtube-donghua":
            code, xml = fetch_text("https://www.youtube.com/feeds/videos.xml?channel_id=UCQFyMGc6h30NMCd6HCk0ZPA", ua)
            entries = re.findall(r"<yt:videoId>([^<]+)</yt:videoId>", xml)
            if not entries:
                return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, 0 Atom video entries")
            video_id = entries[0]
            try:
                _, inv_body = fetch_text(f"https://inv.nadeko.net/api/v1/videos/{video_id}", ua)
                inv = json.loads(inv_body)
                streams = (inv.get("formatStreams") or []) + (inv.get("adaptiveFormats") or [])
                playable = [s.get("url") for s in streams if s.get("url")]
                if playable:
                    return ProbeResult(ext_id, "OK", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(entries)} videos, Invidious stream")
            except Exception as exc:
                return ProbeResult(
                    ext_id,
                    "WARN",
                    int((time.monotonic() - t0) * 1000),
                    f"HTTP {code}, {len(entries)} videos, stream resolver unavailable ({str(exc)[:40]})",
                )
            return ProbeResult(ext_id, "WARN", int((time.monotonic() - t0) * 1000), f"HTTP {code}, {len(entries)} videos, no public stream URL")

        return ProbeResult(ext_id, "SKIP", 0, "No probe defined")
    except urllib.error.HTTPError as exc:
        status = "WARN" if exc.code in TRANSIENT_HTTP else "FAIL"
        return ProbeResult(ext_id, status, int((time.monotonic() - t0) * 1000), f"HTTP {exc.code} ({exc.reason})")
    except Exception as exc:
        return ProbeResult(ext_id, http_status_for_error(exc), int((time.monotonic() - t0) * 1000), str(exc)[:80])


def probe_with_confirmation(ext_id: str, ua: str) -> ProbeResult:
    """Confirm a genuine FAIL once, without retrying WARN or SKIP."""
    first = probe_extension(ext_id, ua)
    if first.status != "FAIL":
        return first

    time.sleep(2)
    second = probe_extension(ext_id, ua)
    return ProbeResult(
        ext_id,
        second.status,
        first.latency_ms + second.latency_ms,
        f"Initial FAIL: {first.detail}; confirmation {second.status}: {second.detail}",
        attempts=2,
    )


def main(argv: list[str] | None = None, root: Path | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify XianStream extension manifests and probe live endpoints.")
    parser.add_argument("--user-agent", default=DEFAULT_UA, help="HTTP User-Agent for live probes")
    parser.add_argument("--static-only", action="store_true", help="Run only manifest/index/APK checks")
    parser.add_argument("--strict", action="store_true", help="Exit non-zero if any live probe still returns FAIL after confirmation")
    parser.add_argument("--json", dest="json_out", help="Optional path to write JSON report")
    args = parser.parse_args(argv)

    if root is None:
        root = Path(__file__).resolve().parent.parent
    static_errors = check_static_manifests(root)
    ext_ids = sorted(p.stem for p in (root / "manifests").glob("*.json"))

    results: list[ProbeResult] = []
    if not args.static_only:
        with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
            futs = [pool.submit(probe_with_confirmation, eid, args.user_agent) for eid in ext_ids]
            for fut in futs:
                results.append(fut.result())
        results.sort(key=lambda r: r.ext_id)

    lines = ["## XianStream Extensions Health Check", ""]
    if static_errors:
        lines.append("### Static Manifest & Index Errors")
        for err in static_errors:
            lines.append(f"- ❌ {err}")
        lines.append("")
    else:
        lines.append(f"- ✅ Static verification passed for all {len(ext_ids)} extension manifests, Gradle configs, APKs, and `index.min.json`.")
        lines.append("")

    if results:
        lines.extend([
            "| Extension | Status | Latency | Details |",
            "|---|---|---:|---|",
        ])
        icon = {"OK": "✅ OK", "WARN": "⚠️ WARN", "FAIL": "❌ FAIL", "SKIP": "⏭️ SKIP"}
        for r in results:
            lat = f"{r.latency_ms} ms" if r.latency_ms > 0 else "—"
            lines.append(f"| `{r.ext_id}` | {icon.get(r.status, r.status)} | {lat} | {r.detail} |")

    report = "\n".join(lines) + "\n"
    print(report)

    summary_file = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_file:
        with open(summary_file, "a", encoding="utf-8") as fp:
            fp.write(report)

    if args.json_out:
        payload = {
            "static_errors": static_errors,
            "probes": [r.__dict__ for r in results],
        }
        Path(args.json_out).write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    if static_errors:
        return 1
    if args.strict and any(r.status == "FAIL" for r in results):
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
