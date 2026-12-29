# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.
"""Fails unless an Android run executed every shared contract test it was meant to execute.

Usage: check_android_runtime_tests.py RESULTS_DIR

A green Gradle task is not enough: a wrong filter or an unreadable class would silently run fewer
tests. The expected tests come from the sources and the exclusions in android-runtime-tests.
"""

import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree

ROOT = pathlib.Path(__file__).resolve().parents[2]
TEST_METHOD = re.compile(r"@(?:org\.junit\.)?Test\b(?:\([^)]*\))?[^;{]*?\bvoid\s+(\w+)\s*\(")


def expected_tests(root=ROOT):
    build = (root / "android-runtime-tests/build.gradle.kts").read_text(encoding="utf-8")
    modules = re.findall(r'"([^"]+)"', re.search(r"val sharedTests = listOf\(([^)]*)\)", build).group(1))
    files = set(re.findall(r'"\*\*/(\w+)\.java"', build))
    methods = set(re.findall(r'"(\w+#\w+)"', build))
    tests, seen_files, seen_methods = set(), set(), set()
    for module in modules:
        source_root = root / module / "src/test/java"
        for path in source_root.rglob("*.java"):
            if path.stem in files:
                seen_files.add(path.stem)
                continue
            name = ".".join(path.relative_to(source_root).with_suffix("").parts)
            for method in TEST_METHOD.findall(path.read_text(encoding="utf-8")):
                if f"{path.stem}#{method}" in methods:
                    seen_methods.add(f"{path.stem}#{method}")
                else:
                    tests.add(f"{name}#{method}")
    stale = sorted((files - seen_files) | (methods - seen_methods))
    if stale:
        raise ValueError(f"exclusions that match nothing: {stale}")
    return tests


def reported_tests(results):
    passed, other = set(), set()
    for path in pathlib.Path(results).rglob("TEST-*.xml"):
        for case in ElementTree.parse(path).getroot().iter("testcase"):
            name = f"{case.get('classname')}#{case.get('name')}"
            bad = any(case.find(tag) is not None for tag in ("failure", "error", "skipped"))
            (other if bad else passed).add(name)
    return passed - other, other


def problems(expected, passed, other):
    lines = [f"not passed: {name}" for name in sorted(other)]
    lines += [f"not executed: {name}" for name in sorted(expected - passed - other)]
    lines += [f"unexpected: {name}" for name in sorted((passed | other) - expected)]
    return lines


def main(arguments):
    if len(arguments) != 1:
        raise SystemExit(__doc__)
    expected = expected_tests()
    passed, other = reported_tests(arguments[0])
    found = problems(expected, passed, other)
    print("\n".join(found + [f"expected={len(expected)} passed={len(passed)} problems={len(found)}"]))
    return 1 if found or not expected else 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
