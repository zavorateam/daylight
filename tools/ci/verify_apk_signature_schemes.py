"""Validate APK signature schemes required by the application's minSdk."""

from __future__ import annotations

import argparse
import re
import sys


_SCHEME_OUTPUT = {
    "v2": re.compile(r"^Verified using v2 scheme \(APK Signature Scheme v2\): true$", re.MULTILINE),
    "v3": re.compile(r"^Verified using v3 scheme \(APK Signature Scheme v3\): true$", re.MULTILINE),
}


def required_schemes(min_sdk: int) -> tuple[str, ...]:
    if min_sdk < 1:
        raise ValueError("minSdk must be a positive integer")
    # V2 is supported from API 24. V3 adds key-rotation proof-of-rotation and
    # is required by this policy only when the app's minimum API can use it.
    schemes = ["v2"]
    if min_sdk >= 28:
        schemes.append("v3")
    return tuple(schemes)


def verify_output(min_sdk: int, output: str) -> tuple[str, ...]:
    required = required_schemes(min_sdk)
    missing = [scheme for scheme in required if not _SCHEME_OUTPUT[scheme].search(output)]
    if missing:
        raise ValueError(
            f"APK signature verification is missing required scheme(s) for minSdk {min_sdk}: "
            + ", ".join(missing)
        )
    return required


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("min_sdk", type=int)
    args = parser.parse_args()
    output = sys.stdin.read()
    try:
        schemes = verify_output(args.min_sdk, output)
    except ValueError as error:
        print(error, file=sys.stderr)
        return 1
    print(f"APK signature policy PASS (minSdk={args.min_sdk}; required={','.join(schemes)})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
