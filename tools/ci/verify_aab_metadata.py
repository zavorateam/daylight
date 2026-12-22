#!/usr/bin/env python3
"""Verify the base-module manifest embedded in the release Android App Bundle."""

from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path


ANDROID = "{http://schemas.android.com/apk/res/android}"
EXPECTED = {
    "package": "ru.zavorateam.daylightclock.vkmpzq",
    "versionName": "0.911.2026",
    "versionCode": "1",
    "minSdkVersion": "24",
    "targetSdkVersion": "37",
}


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: verify_aab_metadata.py base-manifest.xml", file=sys.stderr)
        return 2

    manifest = ET.parse(Path(sys.argv[1])).getroot()
    uses_sdk = manifest.find("uses-sdk")
    if uses_sdk is None:
        print("AAB base manifest is missing uses-sdk", file=sys.stderr)
        return 1

    actual = {
        "package": manifest.attrib.get("package", ""),
        "versionName": manifest.attrib.get(ANDROID + "versionName", ""),
        "versionCode": manifest.attrib.get(ANDROID + "versionCode", ""),
        "minSdkVersion": uses_sdk.attrib.get(ANDROID + "minSdkVersion", ""),
        "targetSdkVersion": uses_sdk.attrib.get(ANDROID + "targetSdkVersion", ""),
    }

    for field, expected in EXPECTED.items():
        value = actual[field]
        print(f"{field}={value}")
        if value != expected:
            print(f"Expected {field}={expected}, got {value}", file=sys.stderr)
            return 1

    print("AAB base manifest metadata PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
