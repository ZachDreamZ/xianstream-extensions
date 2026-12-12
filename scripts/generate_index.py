#!/usr/bin/env python3
"""Builds index.min.json for XianStream (libVersion 2.0) from manifests/*.json."""
import hashlib
import json
from pathlib import Path


def generate_source_id(name: str, lang: str, version_id: int = 1) -> int:
    key = f"{name.lower()}/{lang}/{version_id}".encode("utf-8")
    digest = hashlib.md5(key).digest()
    return int.from_bytes(digest[:8], "big") & 0x7FFFFFFFFFFFFFFF


def sync_apk_filenames(root: Path, entries: list[dict]) -> None:
    """Align staged apk/*.apk filenames with each manifest's declared apk name."""
    apk_dir = root / "apk"
    if not apk_dir.is_dir():
        return
    for entry in entries:
        expected = entry.get("apk", "")
        if not expected or "-v" not in expected:
            continue
        target = apk_dir / expected
        if target.exists():
            continue
        prefix = expected.rsplit("-v", 1)[0] + "-v"
        matches = sorted(apk_dir.glob(f"{prefix}*.apk"))
        if len(matches) == 1:
            matches[0].rename(target)
            print(f"Synced APK filename: {matches[0].name} -> {target.name}")


def main() -> None:
    root = Path(__file__).resolve().parent.parent
    manifests_dir = root / "manifests"
    entries = []

    for manifest in sorted(manifests_dir.glob("*.json")):
        data = json.loads(manifest.read_text(encoding="utf-8"))
        version = str(data.get("version", ""))
        if not version.startswith("2.0."):
            raise ValueError(f"{manifest.name}: XianStream extensions must use version 2.0.x (got {version})")

        apk_name = str(data.get("apk", ""))
        if "-v" in apk_name:
            data["apk"] = f"{apk_name.rsplit('-v', 1)[0]}-v{version}.apk"

        for src in data.get("sources", []):
            if not src.get("id"):
                src["id"] = generate_source_id(
                    src["name"],
                    src["lang"],
                    int(src.pop("versionId", 1)),
                )
            else:
                src.pop("versionId", None)

        entries.append(data)

    sync_apk_filenames(root, entries)

    (root / "index.min.json").write_text(
        json.dumps(entries, separators=(",", ":")) + "\n",
        encoding="utf-8",
    )
    print(f"Generated index.min.json with {len(entries)} XianStream v2.0 extension(s).")


if __name__ == "__main__":
    main()
