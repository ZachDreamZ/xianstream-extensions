#!/usr/bin/env python3
"""Check that the compile-only source-api stub stays compatible with XianStream source-api."""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path


TYPE_RE = re.compile(
    r"(?:(?:public|internal|protected|private|abstract|open|sealed|data|enum|annotation)\s+)*"
    r"(class|interface|object)\s+([A-Za-z_][A-Za-z0-9_]*)"
    r"(?:\s*<[^>]+>)?"
    r"(?:\s*\([^)]*\))?"
    r"(?:\s*:\s*([^{]+))?",
)
MEMBER_RE = re.compile(
    r"(?:^|\n)\s*(?:@[A-Za-z0-9_.]+(?:\([^)]*\))?\s*)*"
    r"(?:(?:public|internal|protected|private|override|open|abstract|suspend|actual|expect|lateinit|const|operator)\s+)*"
    r"(?:val|var|fun)\s+([A-Za-z_][A-Za-z0-9_]*)",
)
DATA_CLASS_START_RE = re.compile(r"data class\s+(Video|SubtitleTrack)\s*\(")


def kotlin_files(root: Path) -> list[Path]:
    return sorted(p for p in root.rglob("*.kt") if p.is_file())


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    return re.sub(r"//.*?$", "", text, flags=re.MULTILINE)


def extract_paren_block(text: str, open_index: int) -> str:
    depth = 0
    for index in range(open_index, len(text)):
        char = text[index]
        if char == "(":
            depth += 1
        elif char == ")":
            depth -= 1
            if depth == 0:
                return text[open_index + 1 : index]
    return ""


def declarations(root: Path) -> dict[str, dict[str, set[str] | list[str]]]:
    found: dict[str, dict[str, set[str] | list[str]]] = {}
    for path in kotlin_files(root):
        text = strip_comments(path.read_text(encoding="utf-8"))
        package = ""
        pkg_match = re.search(r"^package\s+([\w.]+)", text, re.MULTILINE)
        if pkg_match:
            package = pkg_match.group(1)
        matches = list(TYPE_RE.finditer(text))
        for index, match in enumerate(matches):
            short = match.group(2)
            type_name = f"{package}.{short}" if package else short
            start = match.end()
            end = matches[index + 1].start() if index + 1 < len(matches) else len(text)
            body = text[start:end]
            parents = []
            if match.group(3):
                parents = [
                    part.strip().split("<", 1)[0].split("(")[0].strip().split(".")[-1]
                    for part in match.group(3).split(",")
                    if part.strip()
                ]
            members = set(MEMBER_RE.findall(body))
            found[type_name] = {"members": members, "parents": parents, "short": short}
    return found


def members_with_parents(types: dict[str, dict[str, set[str] | list[str]]], type_name: str) -> set[str]:
    info = types.get(type_name)
    if not info:
        return set()
    members = set(info["members"])  # type: ignore[arg-type]
    shorts = {str(item["short"]): name for name, item in types.items()}
    for parent in info["parents"]:  # type: ignore[union-attr]
        parent_name = shorts.get(str(parent))
        if parent_name:
            members |= members_with_parents(types, parent_name)
    return members


def data_class_params(root: Path, name: str) -> list[str]:
    for path in kotlin_files(root):
        text = strip_comments(path.read_text(encoding="utf-8"))
        match = DATA_CLASS_START_RE.search(text)
        while match:
            if match.group(1) == name:
                block = extract_paren_block(text, match.end() - 1)
                params = []
                depth = 0
                current = []
                for char in block:
                    if char == "(":
                        depth += 1
                    elif char == ")":
                        depth -= 1
                    if char == "," and depth == 0:
                        piece = "".join(current).strip()
                        ident = re.search(r"(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*:", piece)
                        if ident:
                            params.append(ident.group(1))
                        current = []
                    else:
                        current.append(char)
                piece = "".join(current).strip()
                ident = re.search(r"(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*:", piece)
                if ident:
                    params.append(ident.group(1))
                return params
            match = DATA_CLASS_START_RE.search(text, match.end())
    return []


def find_type(types: dict[str, dict[str, set[str] | list[str]]], short: str) -> str | None:
    for name, info in types.items():
        if info["short"] == short:
            return name
    return None


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stub", type=Path, default=Path("lib/source-api-stub/src/main/kotlin"))
    parser.add_argument("--host", type=Path, required=True, help="Path to XianStream source-api Kotlin sources")
    args = parser.parse_args(argv)

    if not args.stub.is_dir():
        print(f"Missing stub sources: {args.stub}", file=sys.stderr)
        return 1
    if not args.host.is_dir():
        print(f"Missing host source-api sources: {args.host}", file=sys.stderr)
        return 1

    stub = declarations(args.stub)
    host = declarations(args.host)
    errors: list[str] = []

    for type_name, info in sorted(stub.items()):
        short = str(info["short"])
        host_name = find_type(host, short)
        if not host_name:
            errors.append(f"Host source-api is missing type {short} declared by the stub")
            continue
        host_members = members_with_parents(host, host_name)
        for member in sorted(info["members"]):  # type: ignore[arg-type]
            if member not in host_members:
                errors.append(f"Host {short} is missing stub member {member}")

    for model in ("Video", "SubtitleTrack"):
        stub_params = data_class_params(args.stub, model)
        host_params = data_class_params(args.host, model)
        if not stub_params:
            errors.append(f"Stub is missing data class {model}")
        elif stub_params != host_params:
            errors.append(
                f"{model} constructor mismatch: stub {stub_params} vs host {host_params}"
            )

    if errors:
        print("source-api stub is not compatible with host source-api:")
        for error in errors:
            print(f"- {error}")
        return 1

    print(
        f"source-api stub is compatible with host source-api "
        f"({len(stub)} stub types checked)."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
