#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Sync upstream White Frost assets while preserving local adaptations."""
from __future__ import annotations
import argparse
import shutil
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
MIRROR = Path("third_party/rime-frost")
TREE_MAPPINGS = {
    "cn_dicts": Path("app/src/main/assets/shared/cn_dicts"),
    "lua": Path("app/src/main/assets/shared/lua"),
    "opencc": Path("app/data/rime-frost/opencc"),
}
FILE_MAPPINGS = {
    "rime_frost.dict.yaml": Path("app/src/main/assets/shared/rime_frost.dict.yaml"),
    "rime_frost.schema.yaml": Path("app/src/main/assets/shared/rime_frost.schema.yaml"),
    "rime_frost_aux.dict.yaml": Path("app/src/main/assets/shared/rime_frost_aux.dict.yaml"),
    "rime_frost_aux.schema.yaml": Path("app/src/main/assets/shared/rime_frost_aux.schema.yaml"),
    "symbols_v.yaml": Path("app/src/main/assets/shared/symbols_v.yaml"),
    "zh-moqi.gram": Path("app/src/main/assets/shared/zh-moqi.gram"),
}


def upstream_files(upstream: Path):
    for prefix, target_dir in TREE_MAPPINGS.items():
        root = upstream / prefix
        if not root.is_dir():
            raise SystemExit(f"Missing upstream directory: {root}")
        for path in sorted(root.rglob("*")):
            if path.is_file() and "chaifen" not in path.name.lower() and "radical" not in path.name.lower():
                yield path, target_dir / path.relative_to(root)
    for name, target in FILE_MAPPINGS.items():
        path = upstream / name
        if not path.is_file():
            raise SystemExit(f"Missing upstream file: {path}")
        yield path, target


def copy_file(source: Path, target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--upstream", required=True, type=Path)
    parser.add_argument("--seed", action="store_true")
    args = parser.parse_args()

    seeded = 0
    updated = 0
    preserved = 0
    upstream_rels = set()
    for source, target_rel in upstream_files(args.upstream):
        rel = source.relative_to(args.upstream)
        upstream_rels.add(rel)
        mirror_file = REPO_ROOT / MIRROR / rel
        target_file = REPO_ROOT / target_rel
        source_bytes = source.read_bytes()
        mirror_bytes = mirror_file.read_bytes() if mirror_file.is_file() else None
        target_bytes = target_file.read_bytes() if target_file.is_file() else None
        if args.seed:
            copy_file(source, mirror_file)
            seeded += 1
            continue
        if target_bytes is None or (mirror_bytes is not None and target_bytes == mirror_bytes):
            if source_bytes != target_bytes:
                copy_file(source, target_file)
                updated += 1
        else:
            preserved += 1
        if source_bytes != mirror_bytes:
            copy_file(source, mirror_file)
    if not args.seed:
        mirror_root = REPO_ROOT / MIRROR
        for path in sorted(mirror_root.rglob("*")):
            if path.is_file() and path.relative_to(mirror_root) not in upstream_rels:
                path.unlink()
    print(f"seed={seeded} updated={updated} preserved_local={preserved}")


if __name__ == "__main__":
    main()
