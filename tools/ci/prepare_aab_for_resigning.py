#!/usr/bin/env python3
"""Remove an existing JAR signature before production-signing an Android App Bundle.

This tool intentionally runs before production signing secrets are made available.
It removes the old JAR manifest and signature material; jarsigner then creates a
fresh manifest and one signature set using the durable production certificate.
"""

from __future__ import annotations

import argparse
import stat
import sys
import zipfile
from pathlib import Path


MAX_ENTRIES = 100_000
MAX_ENTRY_UNCOMPRESSED_BYTES = 256_000_000
MAX_TOTAL_UNCOMPRESSED_BYTES = 1_000_000_000
MAX_COMPRESSION_RATIO = 200


def validate_entries(entries: list[zipfile.ZipInfo]) -> None:
    if len(entries) > MAX_ENTRIES:
        raise ValueError(f"AAB contains too many ZIP entries: {len(entries)} > {MAX_ENTRIES}")

    total_uncompressed = 0
    for entry in entries:
        if entry.flag_bits & 0x1:
            raise ValueError(f"encrypted AAB ZIP entry is not supported: {entry.filename!r}")
        file_type = stat.S_IFMT(entry.external_attr >> 16)
        if file_type not in (0, stat.S_IFREG, stat.S_IFDIR):
            raise ValueError(f"unsupported AAB ZIP entry type: {entry.filename!r}")
        if entry.file_size > MAX_ENTRY_UNCOMPRESSED_BYTES:
            raise ValueError(f"AAB ZIP entry exceeds uncompressed size limit: {entry.filename!r}")
        total_uncompressed += entry.file_size
        if total_uncompressed > MAX_TOTAL_UNCOMPRESSED_BYTES:
            raise ValueError("AAB exceeds total uncompressed size limit")
        if entry.file_size and (entry.compress_size == 0 or entry.file_size / entry.compress_size > MAX_COMPRESSION_RATIO):
            raise ValueError(f"AAB ZIP entry exceeds compression ratio limit: {entry.filename!r}")


def is_signature_material(name: str) -> bool:
    parts = name.split("/")
    if len(parts) != 2 or parts[0].upper() != "META-INF":
        return False
    leaf = parts[1].upper()
    return leaf == "MANIFEST.MF" or leaf.endswith((".SF", ".RSA", ".DSA", ".EC"))


def prepare(source: Path, destination: Path) -> None:
    if source.resolve() == destination.resolve():
        raise ValueError("input and output AAB paths must differ")
    with zipfile.ZipFile(source, "r") as src:
        entries = src.infolist()
        validate_entries(entries)
        names = [entry.filename for entry in entries]
        if len(names) != len(set(names)):
            raise ValueError("AAB contains duplicate ZIP entry names")
        if not names or "BundleConfig.pb" not in names:
            raise ValueError("input is not an Android App Bundle (BundleConfig.pb missing)")
        for name in names:
            if name.startswith("/") or "\\" in name or ".." in name.split("/"):
                raise ValueError(f"unsafe ZIP entry path: {name!r}")
        kept = [entry for entry in entries if not is_signature_material(entry.filename)]
        if not kept:
            raise ValueError("no AAB entries remain after signature stripping")
        destination.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(destination, "w", allowZip64=True) as dst:
            total_written = 0
            for entry in kept:
                with src.open(entry, "r") as reader, dst.open(entry, "w") as writer:
                    entry_written = 0
                    while chunk := reader.read(1024 * 1024):
                        entry_written += len(chunk)
                        total_written += len(chunk)
                        if entry_written > MAX_ENTRY_UNCOMPRESSED_BYTES:
                            raise ValueError(f"AAB ZIP entry exceeded uncompressed size limit while reading: {entry.filename!r}")
                        if total_written > MAX_TOTAL_UNCOMPRESSED_BYTES:
                            raise ValueError("AAB exceeded total uncompressed size limit while reading")
                        if entry.compress_size and entry_written / entry.compress_size > MAX_COMPRESSION_RATIO:
                            raise ValueError(f"AAB ZIP entry exceeded compression ratio limit while reading: {entry.filename!r}")
                        writer.write(chunk)
                    if entry_written != entry.file_size:
                        raise ValueError(f"AAB ZIP entry size did not match its metadata: {entry.filename!r}")
    with zipfile.ZipFile(destination, "r") as result:
        remaining = [name for name in result.namelist() if is_signature_material(name)]
        if remaining:
            raise ValueError(f"signature material remained after stripping: {remaining}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        prepare(args.input, args.output)
    except (OSError, ValueError, zipfile.BadZipFile, RuntimeError) as exc:
        print(f"AAB preparation failed: {exc}", file=sys.stderr)
        return 1
    print(f"Prepared unsigned AAB for one production signature: {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
