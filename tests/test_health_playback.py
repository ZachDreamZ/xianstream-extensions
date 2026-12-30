"""Offline playback-probe tests using fixture HTML/JSON. No live network."""
import json
import unittest
from unittest.mock import patch

from scripts import health_check as health


LISTING = '''
<a itemprop="url" href="https://anime4i.com/anime/renegade-immortal/" title="Renegade Immortal"></a>
'''
SERIES = '''
<a href="https://anime4i.com/renegade-immortal-episode-12/">Episode 12</a>
'''
EPISODE = '''
<iframe src="https://www.dailymotion.com/embed/video/x8abcde"></iframe>
'''
DM_META = json.dumps({
    "qualities": {
        "auto": [{"url": "https://www.dailymotion.com/cdn/manifest/video/x8abcde.m3u8"}],
        "720": [{"url": "https://proxy.example/720.mp4"}],
    }
})


class PlaybackProbeTests(unittest.TestCase):
    def test_animestream_ok_when_episode_and_stream_resolve(self):
        pages = {
            "https://anime4i.com/anime/?status=&type=&order=popular": (200, LISTING),
            "https://anime4i.com/anime/renegade-immortal/": (200, SERIES),
            "https://anime4i.com/renegade-immortal-episode-12/": (200, EPISODE),
            "https://www.dailymotion.com/player/metadata/video/x8abcde": (200, DM_META),
        }

        def fake_fetch(url, ua, timeout=12):
            return pages[url]

        with patch.object(health, "fetch_text", side_effect=fake_fetch):
            result = health.probe_animestream("anime4i", "https://anime4i.com", "fixture-UA")
        self.assertEqual(result.status, "OK")
        self.assertIn("1 eps", result.detail)
        self.assertIn("DM:x8abcde", result.detail)

    def test_animestream_fails_when_series_has_no_episodes(self):
        pages = {
            "https://anime4i.com/anime/?status=&type=&order=popular": (200, LISTING),
            "https://anime4i.com/anime/renegade-immortal/": (200, "<html>no episodes</html>"),
        }

        def fake_fetch(url, ua, timeout=12):
            return pages[url]

        with patch.object(health, "fetch_text", side_effect=fake_fetch):
            result = health.probe_animestream("anime4i", "https://anime4i.com", "fixture-UA")
        self.assertEqual(result.status, "FAIL")
        self.assertIn("0 episodes", result.detail)

    def test_animestream_warns_on_antibot_challenge(self):
        with patch.object(health, "fetch_text", return_value=(200, "<html>Just a moment... cf-browser-verification</html>")):
            result = health.probe_animestream("anime4i", "https://anime4i.com", "fixture-UA")
        self.assertEqual(result.status, "WARN")
        self.assertIn("anti-bot", result.detail)

    def test_dailymotion_metadata_without_streams_fails(self):
        with patch.object(health, "fetch_text", return_value=(200, json.dumps({"qualities": {}}))):
            status, detail = health.resolve_dailymotion_stream("x8abcde", "fixture-UA")
        self.assertEqual(status, "FAIL")
        self.assertIn("no playable stream", detail)


if __name__ == "__main__":
    unittest.main()
