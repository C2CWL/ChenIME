#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build an unsigned, native-only optional split for a ChenIME APK."""
import argparse
import os
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ABI_NAMES = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
ANDROID = "http://schemas.android.com/apk/res/android"


def build(base: Path, aar: Path, abi: str, tools: Path, platform_jar: Path, output: Path) -> None:
    badging = subprocess.check_output([tools / "aapt2", "dump", "badging", base], text=True)
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)'", badging, re.M)
    min_sdk = re.search(r"^(?:minSdkVersion|sdkVersion):'(\d+)'", badging, re.M)
    target_sdk = re.search(r"^targetSdkVersion:'(\d+)'", badging, re.M)
    if not package or not min_sdk or not target_sdk or package[1] not in (
        "com.c2cwl.chenime", "com.c2cwl.chenime.debug"
    ):
        raise ValueError("Input is not a compatible ChenIME base APK")
    with zipfile.ZipFile(base) as apk:
        if not any(name.startswith(f"lib/{abi}/") for name in apk.namelist()):
            raise ValueError(f"The base APK does not contain the requested ABI: {abi}")
    ET.register_namespace("android", ANDROID)
    android = lambda attr: f"{{{ANDROID}}}{attr}"
    manifest = ET.Element("manifest", {
        "package": package[1], "split": "config.chenime_voice", android("versionCode"): package[2],
    })
    ET.SubElement(manifest, "uses-sdk", {
        android("minSdkVersion"): min_sdk[1], android("targetSdkVersion"): target_sdk[1],
    })
    ET.SubElement(manifest, "application", {android("hasCode"): "false"})

    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        work = Path(temp)
        xml = work / "AndroidManifest.xml"
        empty = work / "unaligned.apk"
        aligned = work / "aligned.apk"
        ET.ElementTree(manifest).write(xml, encoding="utf-8", xml_declaration=True)
        subprocess.run([tools / "aapt2", "link", "--manifest", xml, "-I", platform_jar, "-o", empty], check=True)
        with zipfile.ZipFile(aar) as sdk, zipfile.ZipFile(empty, "a") as split:
            libs = [name for name in sdk.namelist() if name.startswith(f"jni/{abi}/") and name.endswith(".so")]
            if f"jni/{abi}/libsherpa-onnx-jni.so" not in libs:
                raise ValueError(f"Official SDK is missing its JNI library for {abi}")
            for source in libs:
                info = zipfile.ZipInfo("lib/" + source.removeprefix("jni/"))
                # Android's in-APK native loader requires page alignment and uncompressed entries.
                with sdk.open(source) as native_lib, split.open(info, "w") as target:
                    shutil.copyfileobj(native_lib, target)
            notices = Path(__file__).resolve().parents[1] / "third_party/offline_voice"
            for notice in sorted(notices.glob("*.txt")):
                split.write(notice, arcname=f"assets/offline_voice/notices/{notice.name}", compress_type=zipfile.ZIP_DEFLATED)
        subprocess.run([tools / "zipalign", "-P", "16", "-f", "4", empty, aligned], check=True)
        subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", aligned], check=True)
        os.replace(aligned, output)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--base", type=Path, required=True)
    ap.add_argument("--aar", type=Path, required=True)
    ap.add_argument("--abi", choices=ABI_NAMES, required=True)
    ap.add_argument("--build-tools", type=Path, required=True)
    ap.add_argument("--android-jar", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    args = ap.parse_args()
    build(args.base, args.aar, args.abi, args.build_tools, args.android_jar, args.out)


if __name__ == "__main__":
    main()
