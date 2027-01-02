"""Opt-in archive diagnostic. Pass old, middle and recent episode URLs as arguments.
Reports only host, sample number and stage; never logs signed URLs. Not a release gate.
"""
import argparse
import base64
import html
import json
import re
from urllib.error import HTTPError
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from health_check import ANIMESTREAM_SITES, DM_REGEX

SITES = {urlsplit(site).hostname for site in ANIMESTREAM_SITES.values()} | {"mydonghua.com", "donghuakai.com"}
MEDIA = {"dailymotion.com", "dmcdn.net", "dai.ly"}


def allowed(url):
    parsed = urlsplit(url)
    host = parsed.hostname or ""
    return (parsed.scheme == "https" and parsed.username is None and parsed.port in (None, 443)
            and (host in SITES or any(host == x or host.endswith("." + x) for x in MEDIA)))


class SafeRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not allowed(newurl):
            raise ValueError("unrecognized redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch(url, limit, media=False):
    if not allowed(url):
        raise ValueError("unrecognized host")
    headers = {"User-Agent": "XianStream/2.0 (Android)"}
    if media:
        headers.update(Referer="https://www.dailymotion.com/", Origin="https://www.dailymotion.com")
    with build_opener(SafeRedirects()).open(Request(url, headers=headers), timeout=10) as response:
        return response.read(limit), response.url


def probe_provider(access_id):
    stage = "metadata"
    try:
        data = json.loads(fetch("https://www.dailymotion.com/player/metadata/video/" + access_id, 1000000)[0])
        if (data.get("error") or {}).get("code") == "DM002":
            return "deleted"
        url = next((item["url"] for item in (data.get("qualities") or {}).get("auto", []) if item.get("url")), None)
        if not url:
            return "no adaptive stream"
        for stage in ("master", "variant", "segment"):
            body, final = fetch(url, 1024 if stage == "segment" else 200000, True)
            if not body.startswith(b"#EXTM3U"):
                if (len(body) > 188 and body[0] == body[188] == 0x47) or body[4:8] in (b"ftyp", b"styp", b"moof"):
                    return "media bytes"
                return stage + ": unrecognized media"
            line = next(line for line in body.decode().splitlines() if line.strip() and not line.startswith("#"))
            url = urljoin(final, line.strip())
        return "nested playlist"
    except HTTPError as exc:
        return f"{stage}: HTTP {exc.code}"
    except Exception as exc:
        return stage + ": " + type(exc).__name__


def probe(url):
    if urlsplit(url).hostname not in SITES:
        return "unsupported episode host"
    page = fetch(url, 1500000)[0].decode(errors="replace")
    for value in re.findall(r"""(?:value|data-src)=["']([A-Za-z0-9+/=]{32,})""", page)[:30]:
        try:
            page += " " + base64.b64decode(value, validate=True).decode()
        except ValueError:
            continue
    page = html.unescape(page.replace("\\/", "/"))
    ids = list(dict.fromkeys(DM_REGEX.findall(page)))
    return ", ".join(probe_provider(key) for key in ids[:3]) or "no static Dailymotion embed; check source resolver"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("episodes", nargs="+")
    for index, episode in enumerate(parser.parse_args().episodes, 1):
        try:
            print(index, urlsplit(episode).hostname, probe(episode))
        except Exception as error:
            print(index, "page:", type(error).__name__)
