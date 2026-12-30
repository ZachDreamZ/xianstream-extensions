"""Offline checks for the source-api compatibility helper."""
import tempfile
import unittest
from pathlib import Path

from scripts import check_source_api_compat as compat


STUB_VIDEO = '''
package eu.kanade.tachiyomi.source.model
data class SubtitleTrack(
    val url: String,
    val lang: String,
)
data class Video(
    val url: String,
    val quality: String = "Default",
    val videoUrl: String? = url,
)
'''

HOST_VIDEO = STUB_VIDEO


class CompatHelperTests(unittest.TestCase):
    def test_matching_video_models_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            stub = root / "stub"
            host = root / "host"
            stub.mkdir()
            host.mkdir()
            (stub / "Models.kt").write_text(STUB_VIDEO)
            (host / "Video.kt").write_text(HOST_VIDEO)
            self.assertEqual(compat.main(["--stub", str(stub), "--host", str(host)]), 0)

    def test_missing_host_member_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            stub = root / "stub"
            host = root / "host"
            stub.mkdir()
            host.mkdir()
            (stub / "Models.kt").write_text(STUB_VIDEO)
            (host / "Video.kt").write_text(HOST_VIDEO.replace("val videoUrl: String? = url,", ""))
            self.assertEqual(compat.main(["--stub", str(stub), "--host", str(host)]), 1)


if __name__ == "__main__":
    unittest.main()
