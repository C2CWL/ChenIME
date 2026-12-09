#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2015 - 2026 Rime community
# SPDX-License-Identifier: GPL-3.0-or-later

"""Build the in-app White Frost resource update bundle.

The bundle is intentionally built from the curated assets already checked into
this repository, so local adaptations are preserved. CI publishes the result
to the gh-pages branch; the app downloads it from raw.githubusercontent.com
with a jsDelivr fallback.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
from datetime import datetime, timezone
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

REPO_ROOT = Path(__file__).resolve().parents[1]

# Keep in sync with FrostBundle.kt. Executable Lua and schema changes ship in APKs.
TREE_SOURCES = [
    ("app/src/main/assets/shared/cn_dicts", "cn_dicts", (".dict.yaml",)),
    ("app/data/rime-frost/opencc", "opencc", (".json", ".txt", ".ocd2")),
]
MAX_ENTRIES = 512
MAX_MANIFEST_BYTES = 256 * 1024
MAX_ZIP_BYTES = 64 * 1024 * 1024
MAX_EXTRACTED_BYTES = 128 * 1024 * 1024

FILE_SOURCES = [
    ("app/src/main/assets/shared/rime_frost.dict.yaml", "rime_frost.dict.yaml"),
    ("app/src/main/assets/shared/rime_frost_aux.dict.yaml", "rime_frost_aux.dict.yaml"),
    ("app/src/main/assets/shared/symbols_v.yaml", "symbols_v.yaml"),
    ("app/src/main/assets/shared/zh-moqi.gram", "zh-moqi.gram"),
]


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def collect_entries() -> list[tuple[Path, str]]:
    entries: list[tuple[Path, str]] = []
    for source, prefix, suffixes in TREE_SOURCES:
        root = REPO_ROOT / source
        if not root.is_dir():
            raise SystemExit(f"Missing source directory: {source}")
        for path in sorted(root.iterdir()):
            if not path.is_file() or not path.name.endswith(suffixes):
                continue
            if path.is_symlink() or not re.fullmatch(r"[A-Za-z0-9_-][A-Za-z0-9_.-]*", path.name):
                raise SystemExit(f"Unsupported update path: {path}")
            entries.append((path, f"{prefix}/{path.name}"))
    for source, target in FILE_SOURCES:
        path = REPO_ROOT / source
        if path.is_symlink() or not path.is_file():
            raise SystemExit(f"Missing source file: {source}")
        entries.append((path, target))
    entries.sort(key=lambda item: item[1])
    return entries


def git_commit() -> str:
    return subprocess.check_output(
        ["git", "-C", str(REPO_ROOT), "rev-parse", "HEAD"],
        text=True,
    ).strip()

def verify_bundle(zip_path: Path, manifest: dict) -> None:
    if sha256_file(zip_path) != manifest["zipSha256"]:
        raise SystemExit("ZIP SHA-256 mismatch")
    expected = {entry["path"]: entry["sha256"] for entry in manifest["files"]}
    with ZipFile(zip_path) as archive:
        names = archive.namelist()
        if len(names) != manifest["fileCount"] or set(names) != expected.keys():
            raise SystemExit("ZIP entries do not match the manifest")
        for name, digest in expected.items():
            with archive.open(name) as source:
                if hashlib.file_digest(source, "sha256").hexdigest() != digest:
                    raise SystemExit(f"Entry SHA-256 mismatch: {name}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="build/frost-update")
    parser.add_argument("--verify", action="store_true", help="Verify the manifest and ZIP after building")
    args = parser.parse_args()

    out_dir = Path(args.out)
    if not out_dir.is_absolute():
        out_dir = REPO_ROOT / out_dir
    out_dir.mkdir(parents=True, exist_ok=True)

    entries = collect_entries()
    if len(entries) > MAX_ENTRIES or sum(source.stat().st_size for source, _ in entries) > MAX_EXTRACTED_BYTES:
        raise SystemExit("Update exceeds the Android bundle limits")
    zip_path = out_dir / "frost-update.zip"
    manifest_entries = []
    with ZipFile(zip_path, "w", compression=ZIP_DEFLATED, compresslevel=9) as archive:
        for source, target in entries:
            info = ZipInfo(target, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            data = source.read_bytes()
            archive.writestr(info, data)
            manifest_entries.append({"path": target, "sha256": hashlib.sha256(data).hexdigest()})
    if zip_path.stat().st_size > MAX_ZIP_BYTES:
        raise SystemExit("Update exceeds the Android ZIP size limit")

    version = f"{git_commit()[:12]}-{datetime.now(timezone.utc).strftime('%Y%m%d%H%M%S')}"
    manifest = {
        "version": version,
        "zipSha256": sha256_file(zip_path),
        "fileCount": len(entries),
        "files": manifest_entries,
    }
    manifest_path = out_dir / "manifest.json"
    manifest_path.write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    if manifest_path.stat().st_size > MAX_MANIFEST_BYTES:
        raise SystemExit("Update exceeds the Android manifest size limit")

    if args.verify:
        verify_bundle(zip_path, json.loads(manifest_path.read_text(encoding="utf-8")))

    print(f"Built White Frost update bundle: {version}")
    print(f"  files: {len(entries)}")
    print(f"  zip:   {zip_path}")
    print(f"  sha256:{manifest['zipSha256']}")


if __name__ == "__main__":
    main()
