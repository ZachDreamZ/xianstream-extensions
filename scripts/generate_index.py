#!/usr/bin/env python3
"""Builds index.min.json from all JSON manifests placed under extensions/."""
import json
from pathlib import Path

root = Path(__file__).resolve().parent.parent
entries = []
for manifest in sorted((root / "extensions").glob("*.json")):
    data = json.loads(manifest.read_text(encoding="utf-8"))
    if not str(data.get("version", "")).startswith("2.0."):
        raise ValueError(f"{manifest.name}: XianStream extensions must use version 2.0.x")
    entries.append(data)

(root / "index.min.json").write_text(
    json.dumps(entries, separators=(",", ":")) + "\n",
    encoding="utf-8",
)
print(f"Generated index.min.json with {len(entries)} XianStream v2.0 extension(s).")
