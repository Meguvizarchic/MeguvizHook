# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.
import contextlib
import io
import pathlib
import tempfile
import unittest

import check_android_runtime_tests as checker


class AndroidRuntimeTestCheckTest(unittest.TestCase):
    def report(self, *cases):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        body = "".join(f'<testcase classname="a.B" name="{name}">{child}</testcase>' for name, child in cases)
        (pathlib.Path(folder.name) / "TEST-device.xml").write_text(f"<testsuite>{body}</testsuite>", encoding="utf-8")
        return checker.reported_tests(folder.name)

    def test_sources_yield_tests_and_every_exclusion_is_used(self):
        tests = checker.expected_tests()
        self.assertGreater(len(tests), 500)
        self.assertFalse([name for name in tests if "LifecycleLockRegressionTest" in name])

    def test_complete_run_has_no_problems(self):
        self.assertEqual([], checker.problems({"a.B#one"}, *self.report(("one", ""))))

    def test_missing_failed_skipped_and_unexpected_tests_are_reported(self):
        found = checker.problems({"a.B#one", "a.B#two", "a.B#three"}, *self.report(
            ("one", "<failure/>"), ("two", "<skipped/>"), ("extra", "")))
        self.assertEqual(["not passed: a.B#one", "not passed: a.B#two", "not executed: a.B#three",
                          "unexpected: a.B#extra"], found)

    def test_empty_results_are_a_failure(self):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(1, checker.main([folder]))


if __name__ == "__main__":
    unittest.main()
