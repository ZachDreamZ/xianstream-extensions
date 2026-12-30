#!/usr/bin/env python3
"""Copy built release APKs into apk/ using each manifest's declared filename."""
from __future__ import annotations

import json
import shutil
from pathlib import Path


def module_for_manifest(root: Path, manifest_stem: str) -> Path:
    module = root / "extensions" / manifest_stem
    if not module.is_dir():
        raise FileNotFoundError(f"No extension module for manifest {manifest_stem}")
    return module


def main() -> None:
    root = Path(__file__).resolve().parent.parent
    apk_dir = root / "apk"
    apk_dir.mkdir(exist_ok=True)
    for stale in apk_dir.glob("*.apk"):
        stale.unlink()

    for manifest in sorted((root / "manifests").glob("*.json")):
        data = json.loads(manifest.read_text(encoding="utf-8"))
        module = module_for_manifest(root, manifest.stem)
        release_dir = module / "build" / "outputs" / "apk" / "release"
        built = release_dir / f"{module.name}-release.apk"
        if not built.is_file():
            unsigned = release_dir / f"{module.name}-release-unsigned.apk"
            if unsigned.is_file():
                built = unsigned
        if not built.is_file():
            raise FileNotFoundError(f"Missing built APK for {module.name}")
        target = apk_dir / str(data["apk"])
        shutil.copy2(built, target)
        print(f"Staged {built.relative_to(root)} -> {target.relative_to(root)}")


if __name__ == "__main__":
    main()
