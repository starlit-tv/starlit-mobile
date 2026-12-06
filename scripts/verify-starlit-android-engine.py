#!/usr/bin/env python3
"""Verify the prepared engine and the native payload in resulting APKs."""

import argparse
import hashlib
from pathlib import Path
import re
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
ABIS = {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"}
LIBRARY = "libnuvio_engine.so"


def properties(path):
    return dict(
        line.split("=", 1)
        for line in path.read_text(encoding="utf-8").splitlines()
        if line.strip() and not line.startswith("#")
    )


def native_libraries(archive, prefix):
    libraries = {}
    for entry in archive.infolist():
        parts = entry.filename.split("/")
        if len(parts) != 3 or parts[0] != prefix or parts[2] != LIBRARY:
            continue
        abi = parts[1]
        if abi not in ABIS or abi in libraries:
            raise ValueError(f"Unexpected or duplicate engine library: {entry.filename}")
        libraries[abi] = hashlib.sha256(archive.read(entry)).hexdigest()
    return libraries


def verify_engine(pin_path, artifact_dir):
    pin = properties(pin_path)
    manifest = properties(artifact_dir / "manifest.properties")
    if not re.fullmatch(r"[a-f0-9]{40}", pin["revision"]):
        raise ValueError("Invalid pinned engine revision")
    if any(manifest.get(key) != pin[key] for key in ("revision", "version")):
        raise ValueError("Engine provenance does not match the reviewed pin")
    aar = artifact_dir / "starlit-engine.aar"
    with aar.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    if digest != manifest.get("sha256"):
        raise ValueError("Engine AAR SHA-256 mismatch")
    with ZipFile(aar) as archive:
        libraries = native_libraries(archive, "jni")
        if libraries.keys() != ABIS:
            raise ValueError("Engine AAR must contain exactly four supported ABIs")
        if "classes.jar" not in archive.namelist():
            raise ValueError("Engine AAR does not include its Java/Kotlin wrapper")
    return libraries


def verify_apk(apk, libraries):
    with ZipFile(apk) as archive:
        packaged = native_libraries(archive, "lib")
        packaged_abis = {
            entry.split("/")[1]
            for entry in archive.namelist()
            if entry.startswith("lib/") and entry.endswith(".so")
        }
        if not packaged or packaged.keys() != packaged_abis:
            raise ValueError(f"{apk.name}: missing engine for a packaged ABI")
        for abi, digest in packaged.items():
            if digest != libraries[abi]:
                raise ValueError(f"{apk.name}: {abi} engine differs from the verified AAR")
    print(f"Verified {apk.name}: {', '.join(sorted(packaged))}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", nargs="*", type=Path, default=[])
    args = parser.parse_args()
    libraries = verify_engine(
        ROOT / "gradle/starlit-android-engine.properties",
        ROOT / "build/starlit-android-engine",
    )
    print("Verified pinned Starlit Engine AAR and all four ABIs")
    for apk in args.apk:
        verify_apk(apk, libraries)


if __name__ == "__main__":
    main()
