#!/usr/bin/env python3
"""Extract the APK signing certificate SHA-256 fingerprint from apksigner output."""
from __future__ import annotations

import argparse
import re
import sys


FINGERPRINT_RE = re.compile(
    r"certificate SHA-256 digest:\s*([0-9A-Fa-f:]+)",
    re.IGNORECASE,
)


def fingerprint_from_apksigner(output: str) -> str:
    match = FINGERPRINT_RE.search(output)
    if not match:
        raise ValueError("apksigner output did not include a certificate SHA-256 digest")
    return match.group(1).replace(":", "").strip().lower()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apksigner_output", nargs="?", help="Path to apksigner --print-certs output; stdin if omitted")
    args = parser.parse_args(argv)
    text = sys.stdin.read() if not args.apksigner_output else open(args.apksigner_output, encoding="utf-8").read()
    print(fingerprint_from_apksigner(text))
    return 0


if __name__ == "__main__":
    sys.exit(main())
