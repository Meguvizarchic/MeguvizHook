# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

import io
import json
import shutil
import unittest
import uuid
from contextlib import redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import execute_loop_control_comparison as executor
import test_collect_loop_pilot as fixtures
import test_collect_loop_pilot_batch as batch_fixtures
import test_loop_control_comparison as comparison_fixtures
from test_collect_b07 import BOOT, SERIAL, sha


comparison, collector, common = executor.comparison, executor.collector, executor.common


class ExecutorTest(unittest.TestCase):
    """Real collector and verifier over a fake transport; every declaration and observation is synthetic."""
    write = comparison_fixtures.ComparisonTest.write
    sources = comparison_fixtures.ComparisonTest.sources
    profile = comparison_fixtures.ComparisonTest.profile

    def setUp(self):
        fixtures.LoopCollectorTest.setUp(self)  # Also forbids subprocess.Popen.
        for name in (*comparison.TOOLS, *executor.RUNTIME):
            source = Path(executor.__file__) if name == executor.RUNTIME[0] else Path(comparison.__file__).with_name(name)
            shutil.copyfile(source, self.root / "tools/performance" / name)
        self.models, self.flags, self.temperatures = [], {}, {}
        first = self.side(self.root / "identity", "A0", "A", "AB")[1]
        device = dict(device_id_sha256=sha(SERIAL.encode()), build_fingerprint_sha256=sha(b"test-fingerprint"), boot_id=BOOT,
                      android_api=33, abi="arm64-v8a", android_user=0)
        # A separate folder: its placeholder audit and APK names would overwrite the collector fixture.
        self.freeze = comparison_fixtures.ComparisonTest.make_freeze(
            SimpleNamespace(write=lambda name, value: self.write("placeholders/" + name, value)))
        self.freeze.update(workloads=["B01"], frozen_utc="2000-01-01T00:00:00Z", device={**device, **first["expected_framework"]},
                           fixed_input_manifest_sha256=collector.fixed_input_manifest_sha256(first),
                           **{key: first[key] for key in ("artifacts", "artifact_audit", "workload_sha256", "feature_manifest_sha256")})
        self.sources(); profile = self.profile(); profile["freeze"]["timestamp"] = "1999-12-31T23:00:00Z"
        self.freeze["profile_pin"] = self.write(comparison.PROFILE_PATH, profile)
        self.freeze_ref = self.write("loop-freeze.json", self.freeze)
        rows = []
        for position, order in enumerate(("AB", "BA"), 1):
            parent = self.root / ("side-plans-%d" % position); parent.mkdir(); ids = (str(uuid.uuid4()), str(uuid.uuid4()))
            rows.append(dict(position=position, workload="B01", order=order, plans={
                side: self.side(parent / side, control, side, order, *ids)[0] for side, control in (("A", "A0"), ("B", "A2"))}))
        inputs = self.write("loop-inputs.json", dict(schema_version=1, record_type="loop_control_comparison_inputs",
                            randomization_policy=self.freeze["randomization_policy"], pairs=rows))
        prepared = comparison.prepare(self.root, self.root / self.freeze_ref["path"], self.freeze_ref["sha256"],
                                      self.root / inputs["path"], inputs["sha256"], self.root / "comparison")
        self.plan, self.plan_sha = Path(prepared["plan"]), prepared["plan_sha256"]
        self.execution = self.plan.parent / "comparison-execution"
        self.expected = [rows[0]["plans"]["A"], rows[0]["plans"]["B"], rows[1]["plans"]["B"], rows[1]["plans"]["A"]]
        state = dict(device=device)
        for label, uid in (("host", 10123), ("module", 10124)):
            item = first["artifacts"][label]
            state[label] = dict(package=item["package"], path="/data/app/pinned/" + item["package"] + "/base.apk",
                                stat="10 100 " + str(item["bytes"]), sha256=item["sha256"], uid=uid)
        self.pre = dict(schema=1, record_type="loop_pilot_batch_preflight", batch_sha256=self.plan_sha, read_only=True,
                        host_process_absent=True, host_and_module=state, battery_deci_celsius=280, framework_sha256="e" * 64)

    def side(self, output, control, side, order, *ids):
        saved = collector.prepare(self.root, self.audit, sha(self.audit.read_bytes()), self.adb, "102", sha(SERIAL.encode()), "B01", control,
                                  "unobserved", 3, 2, 5, side, order, "test", "1", 102, output, *ids)
        return common.file_pin(self.root, saved["plan"], saved["plan_sha256"]), json.loads(Path(saved["plan"]).read_text())

    def transport(self, adb, serial, directory, token):
        index, plan = len(self.models), json.loads((directory.parent / "plan.json").read_text())
        model = fixtures.Model(plan); model.launches = index * 100  # Distinct PID and later start ticks for every process.
        model.temperatures = list(self.temperatures.get(index, []))
        for name, value in self.flags.get(index, {}).items(): setattr(model, name, value)
        self.models.append(model)
        return batch_fixtures.FakeAdb(model, directory)

    def run_comparison(self, serial=SERIAL, idle=True, scope=True, **kwargs):
        pre = self.write("loop-preflight.json", self.pre)
        return executor.run(self.root, self.plan, self.plan_sha, serial, self.root / pre["path"], pre["sha256"], idle, scope,
                            transport_factory=self.transport, **kwargs)

    def assert_boundaries_restored(self):
        self.assertIs(executor._BASE_STATE, common.target_state); self.assertIs(executor._BASE_POWER, common.observe_power)

    def assert_stopped_after_first_side(self, result):
        self.assertEqual("comparison_stopped", result["result"])
        self.assertEqual(["not_executed"] * 3, [step["status"] for step in result["steps"][1:]])
        self.assertFalse((self.execution / "evidence.json").exists()); self.assertFalse((self.execution / "report.json").exists())
        self.assertEqual(result, json.loads((self.execution / "result.json").read_text())); self.assert_boundaries_restored()

    def test_registered_order_runs_once_and_the_existing_verifier_accepts_the_evidence(self):
        result = self.run_comparison()
        self.assertEqual("comparison_descriptive_only", result["result"], result["reason"])
        plans = [json.loads((self.root / ref["path"]).read_text())["run_id"] for ref in self.expected]
        self.assertEqual(plans, [model.plan["run_id"] for model in self.models])
        self.assertTrue(all(model.stops == 1 for model in self.models))
        self.assertEqual({"B01": {"numerator": "0", "denominator": 1}}, result["group_median_A2_over_A0_minus_one"])
        self.assertEqual("not_evaluated", result["performance_gate"]); self.assertFalse(result["ab_authorized"])
        saved = common.file_pin(self.root, self.execution / "evidence.json")
        report = comparison.verify(self.root, self.plan, self.plan_sha, self.execution / "evidence.json", saved["sha256"])
        self.assertEqual(report, json.loads((self.execution / "report.json").read_text()))
        self.assertTrue(json.loads((self.execution / "runtime.json").read_text())["injected_execution"])
        self.assert_boundaries_restored()
        with self.assertRaises(executor.common.InvalidRecord): self.run_comparison()
        self.assertEqual(4, len(self.models))

    def test_zero_cpu_samples_are_kept_as_unresolved_without_dropping_sides(self):
        self.flags[1] = dict(zero_samples=0)
        result = self.run_comparison()
        self.assertEqual("unresolved", result["result"], result["reason"]); self.assertEqual(4, len(self.models))
        self.assertEqual({"B01": None}, result["group_median_A2_over_A0_minus_one"])

    def test_unconfirmed_stop_ends_the_comparison_and_blocks_a_replay(self):
        self.flags[0] = dict(stop_timeout=True)
        result = self.run_comparison()
        self.assert_stopped_after_first_side(result); self.assertIn("side failed", result["reason"])
        self.assertEqual((1, 1), (len(self.models), self.models[0].stops))
        with self.assertRaises(executor.common.InvalidRecord): self.run_comparison()
        self.assertEqual(1, len(self.models))

    def test_unexpected_collector_failure_is_recorded_and_not_retried(self):
        calls = []
        def failing(*args, **kwargs): calls.append(args); raise RuntimeError("controlled failure")
        result = self.run_comparison(execute_fn=failing)
        self.assert_stopped_after_first_side(result); self.assertEqual(1, len(calls)); self.assertEqual("controlled failure", result["reason"])

    def test_total_temperature_rise_is_limited_across_sides(self):
        self.pre["battery_deci_celsius"] = 240; self.temperatures[0] = [280, 290]  # 1 C within the side, 5 C since preflight.
        result = self.run_comparison()
        self.assert_stopped_after_first_side(result); self.assertIn("temperature rise", result["reason"])

    def test_changed_profile_prevents_the_next_launch(self):
        def drift(path, *args, **kwargs):
            result = collector.execute(path, *args, **kwargs); target.write_bytes(target.read_bytes() + b" "); return result
        target = self.root / comparison.PROFILE_PATH
        result = self.run_comparison(execute_fn=drift)
        self.assertEqual("comparison_stopped", result["result"]); self.assertEqual(1, len(self.models))
        self.assertEqual(["collected", "not_executed", "not_executed", "not_executed"], [step["status"] for step in result["steps"]])

    def test_declarations_serial_and_preflight_are_checked_before_anything_is_claimed(self):
        for change in (dict(idle=False), dict(scope=False), dict(serial="other")):
            with self.subTest(change=change), self.assertRaises(executor.common.InvalidRecord): self.run_comparison(**change)
        for kind in ("boot", "plan", "artifact"):
            original = json.dumps(self.pre)
            if kind == "boot": self.pre["host_and_module"]["device"]["boot_id"] = str(uuid.uuid4())
            elif kind == "plan": self.pre["batch_sha256"] = "0" * 64
            else: self.pre["host_and_module"]["module"]["sha256"] = "0" * 64
            with self.subTest(kind=kind), self.assertRaises(executor.common.InvalidRecord): self.run_comparison()
            self.pre = json.loads(original)
        self.assertEqual([], self.models); self.assertFalse(self.execution.exists()); self.assert_boundaries_restored()

    def test_cli_is_a_dry_run_by_default_and_reports_an_unfrozen_profile(self):
        args = ["executor", "--root", str(self.root), "--plan", str(self.plan), "--plan-sha256", self.plan_sha]
        def main():
            out = io.StringIO()
            with patch("sys.argv", args), redirect_stdout(out): code = executor.main()
            return code, json.loads(out.getvalue())
        code, result = main()
        self.assertEqual((0, "dry_run_checked", 4, False), (code, result["result"], result.get("sides"), result.get("device_operations")), result)
        with patch.object(comparison, "check_freeze", side_effect=comparison.FrozenProfileBlocked({"result": "blocked_not_frozen"})):
            code, result = main()
        self.assertEqual((2, "blocked_not_frozen"), (code, result["result"])); self.assertFalse(self.execution.exists())


if __name__ == "__main__":
    unittest.main()
