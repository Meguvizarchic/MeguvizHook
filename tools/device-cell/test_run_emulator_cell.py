# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

import contextlib
import io
import json
import os
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

import run_emulator_cell as cell
import verify_log

RUN = "11111111-2222-4333-8444-555555555555"


def log(backend="101", api=101, version="2.1", run_id=RUN):
    def line(event, status, name, detail="", **extra):
        body = {"schema": 1, "run_id": run_id, "pid": 42, "backend": backend, "event": event,
                "status": status, "name": name, "detail": detail, **extra}
        return "12-29 10:00:00.000    42    42 I MeguvizHookCell: " + json.dumps(body)

    lines = [line("start", "start", "run", framework_name="Vector", framework_version=version,
                  reported_api=api, probe_version=3)]
    lines += [line("check", "pass", name, verify_log.expected_detail(backend, name, 3))
              for name in verify_log.PROTOCOLS[backend, 3][0]]
    return lines + [line("end", "pass", "run")]


class RunEmulatorCellTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def test_native_framework_run_passes(self):
        for backend, version in (("101", "2.1"), ("102", "2.2")):
            result = cell.check_log(log(backend, int(backend), version), backend)
            self.assertEqual(("pass", RUN, 42), (result["status"], result["run_id"], result["pid"]))

    def test_another_framework_generation_fails(self):
        for api, version in ((102, "2.1"), (101, "2.2")):
            self.assertEqual("fail", cell.check_log(log(api=api, version=version), "101")["status"])

    def test_missing_end_is_not_a_pass(self):
        self.assertEqual("incomplete", cell.check_log(log()[:-1], "101")["status"])

    def test_exactly_one_start_event_is_required(self):
        for lines in ([], log() + log(run_id=RUN.replace("1", "9"))):
            with self.assertRaises(cell.CellError):
                cell.check_log(lines, "101")

    def test_changed_download_is_rejected(self):
        source = self.folder / "asset"
        source.write_bytes(b"changed")
        with self.assertRaises(cell.CellError):
            cell.download((source.as_uri(), "0" * 64), self.folder / "copy")
        self.assertFalse((self.folder / "copy").exists())

    def test_magisk_files_match_the_upstream_setup(self):
        apk = self.folder / "magisk.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            for name in ("assets/util_functions.sh", "assets/chromeos/skip.sh", "lib/x86_64/libmagisk.so",
                         "lib/x86_64/libbusybox.so", "lib/x86/libmagisk.so", "lib/x86/libbusybox.so"):
                archive.writestr(name, name)
        found = {path.name: path.read_text() for path in cell.magisk_files(apk, self.folder)}
        self.assertEqual({"util_functions.sh": "assets/util_functions.sh", "magisk": "lib/x86_64/libmagisk.so",
                          "busybox": "lib/x86_64/libbusybox.so", "magisk32": "lib/x86/libmagisk.so"}, found)

    def test_refuses_local_runs_and_physical_devices(self):
        output = self.folder / "output"
        for environment, serial in (({}, "emulator-5554"), ({"GITHUB_ACTIONS": "true"}, "0123456789ABCDEF")):
            with mock.patch.dict(os.environ, environment), mock.patch("subprocess.run") as launched:
                if not environment:
                    os.environ.pop("GITHUB_ACTIONS", None)
                with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                    cell.main(["--backend", "101", "--serial", serial, "--output", str(output)])
                launched.assert_not_called()
        self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
