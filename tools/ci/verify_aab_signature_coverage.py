#!/usr/bin/env python3
"""Require one JAR signer and complete SHA-256 manifest coverage in an AAB."""

from __future__ import annotations

import argparse
import re
import sys
import zipfile
from pathlib import Path


SIGNATURE_SUFFIXES = (".SF", ".RSA", ".DSA", ".EC")


def verify(bundle: Path, verification_output: Path) -> int:
    output = verification_output.read_text(encoding="utf-8", errors="replace")
    if "jar verified" not in output.lower():
        raise ValueError("jarsigner verification output does not contain 'jar verified'")
    if re.search(r"^\s*\?\s", output, re.MULTILINE):
        raise ValueError("jarsigner reports unsigned entries")

    with zipfile.ZipFile(bundle, "r") as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("AAB contains duplicate ZIP entry names")
        signature_files = [name for name in names if name.upper().startswith("META-INF/") and name.upper().endswith(".SF")]
        signature_blocks = [name for name in names if name.upper().startswith("META-INF/") and name.upper().endswith((".RSA", ".DSA", ".EC"))]
        if len(signature_files) != 1 or len(signature_blocks) != 1:
            raise ValueError(f"expected exactly one JAR signature set, found {len(signature_files)} .SF and {len(signature_blocks)} blocks")
        if signature_files[0][:-3].upper() != signature_blocks[0].rsplit(".", 1)[0].upper():
            raise ValueError("JAR .SF and signature block names do not match")

        signature_text = archive.read(signature_files[0]).decode("utf-8")
        if not re.search(r"^SHA-256-Digest-Manifest:", signature_text, re.MULTILINE):
            raise ValueError("JAR signature file does not cover the complete manifest")

        manifest_names = [name for name in names if name.upper() == "META-INF/MANIFEST.MF"]
        if len(manifest_names) != 1:
            raise ValueError("AAB must contain exactly one META-INF/MANIFEST.MF")
        manifest_text = archive.read(manifest_names[0]).decode("utf-8")
        unfolded = re.sub(r"\r?\n ", "", manifest_text)
        sections = re.split(r"\r?\n\r?\n", unfolded)
        covered: set[str] = set()
        for section in sections[1:]:
            lines = section.replace("\r\n", "\n").split("\n")
            entry = next((line[6:] for line in lines if line.startswith("Name: ")), None)
            if entry:
                if not any(re.match(r"^SHA-256-Digest:", line) for line in lines):
                    raise ValueError(f"manifest entry has no SHA-256 digest: {entry}")
                covered.add(entry)

        required = {
            name for name in names
            if not name.endswith("/")
            and name.upper() != manifest_names[0].upper()
            and not (name.upper().startswith("META-INF/") and name.upper().endswith(SIGNATURE_SUFFIXES))
        }
        missing = required - covered
        if missing:
            raise ValueError(f"AAB entries missing manifest digest coverage: {sorted(missing)[:10]}")

    print(f"AAB signature coverage PASS: {len(covered)} entries, one signer set")
    return len(covered)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("--verification-output", required=True, type=Path)
    args = parser.parse_args()
    try:
        verify(args.bundle, args.verification_output)
    except (OSError, ValueError, zipfile.BadZipFile, UnicodeError) as exc:
        print(f"AAB signature coverage failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
