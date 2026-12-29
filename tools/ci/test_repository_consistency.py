# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.
"""Keeps deliberately duplicated sources and module lists in step.

The API 101 and 102 backends are separate artifacts compiled against different framework APIs, so
their common code is duplicated. Only installation, routing and handles may differ.
"""

import difflib
import pathlib
import re
import sys
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "central"))

import make_bundle  # noqa: E402


def backend_source(version, name):
    path = (ROOT / f"backend-libxposed-{version}" / "src/main/java/io/github/jichuo1/meguviz/hook/backend"
            / f"libxposed{version}" / f"LibXposed{version}{name}.java")
    text = path.read_text(encoding="utf-8").replace(version, "10x")
    return text.replace("LibXposed10xBackend.API_LEVEL", "XposedInterface.API_10x")


def section(text, start, end=None):
    if text.count(start) != 1:
        raise AssertionError(f"expected exactly one {start!r}")
    first = text.index(start)
    if end is None:
        return text[first:]
    return text[first:text.index(end, first)]


def quoted(text):
    return re.findall(r'"([^"]+)"', text)


class BackendParityTest(unittest.TestCase):
    def assert_same(self, first, second):
        if first != second:
            self.fail("shared 101/102 code differs:\n" + "\n".join(difflib.unified_diff(
                first.splitlines(), second.splitlines(), "101", "102", n=1, lineterm="")))

    def test_backend_shared_sections_match(self):
        old, new = backend_source("101", "Backend"), backend_source("102", "Backend")
        for start, old_end, new_end in (
                ("private static void requireHookable(", "    /** One framework entry for its entire lifetime",
                 "    static XposedInterface.Hooker hooker("),
                ("private static Object dispatchConditional(", "    private static final class Shared10x ",
                 "    static final class Handle10x "),
                ("static final class Chain10xInvocation ", None, None)):
            with self.subTest(section=start):
                self.assert_same(section(old, start, old_end), section(new, start, new_end))

    def test_advanced_operations_match(self):
        self.assert_same(backend_source("101", "Advanced"), backend_source("102", "Advanced"))

    def test_context_bodies_match(self):
        start = "public final class LibXposed10xContext "
        self.assert_same(section(backend_source("101", "Context"), start),
                         section(backend_source("102", "Context"), start))


class ModuleListTest(unittest.TestCase):
    def setUp(self):
        publication = (ROOT / "gradle/publication.gradle.kts").read_text(encoding="utf-8")
        self.published = quoted(section(publication, "val publishableProjects = listOf(", ")"))

    def test_bundle_covers_every_published_module(self):
        self.assertEqual(sorted(self.published), sorted(make_bundle.MODULES))

    def test_every_published_module_has_an_api_baseline(self):
        tasks = (ROOT / "gradle/api-tasks.gradle.kts").read_text(encoding="utf-8")
        checked = [name for names in re.findall(r"listOf\(([^)]*)\)", tasks) for name in quoted(names)]
        self.assertEqual(sorted(self.published), sorted(checked))
        for name in self.published:
            self.assertTrue((ROOT / f"work/hook/api_dump_{name}.txt").is_file(), name)

    def test_bundle_dependency_versions_match_the_catalog(self):
        catalog = (ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8")
        versions = dict(re.findall(r'(?m)^([\w-]+) = "([^"]+)"', catalog))
        self.assertEqual(versions["meguviz-ref"], make_bundle.REF_VERSION)
        self.assertEqual(versions["dexmeguviz"], make_bundle.DEX_VERSION)


if __name__ == "__main__":
    unittest.main()
