#!/usr/bin/env python3
"""Fail unless the aggregate Kover/JaCoCo XML report has 100% coverage."""

from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path


METRICS = ("INSTRUCTION", "LINE", "BRANCH", "METHOD")


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: verify_coverage.py path/to/report.xml", file=sys.stderr)
        return 2

    report = Path(sys.argv[1])
    if not report.is_file():
        print(f"Coverage report missing: {report}", file=sys.stderr)
        return 2

    root = ET.parse(report).getroot()
    counters = {
        node.attrib.get("type"): node.attrib
        for node in root.findall("counter")
    }
    failed = False

    for metric in METRICS:
        counter = counters.get(metric)
        if counter is None:
            print(f"{metric}: counter missing", file=sys.stderr)
            failed = True
            continue

        missed = int(counter.get("missed", "0"))
        covered = int(counter.get("covered", "0"))
        total = missed + covered
        if total == 0:
            print(f"{metric}: no executable units found", file=sys.stderr)
            failed = True
            continue

        percentage = covered * 100.0 / total
        print(f"{metric}: {covered}/{total} ({percentage:.2f}%), missed={missed}")
        if missed != 0:
            failed = True

    if failed:
        print("Coverage gate FAILED: every executable instruction, line, branch and method must be covered.", file=sys.stderr)
        return 1

    print("Coverage gate PASS: 100% instruction, line, branch and method coverage.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
