#!/usr/bin/env python3
# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Run one prepared, frozen A0/A2 loop comparison once, stopping on the first uncertainty; never decide a gate."""

import argparse
import json
import re
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path

import collect_loop_pilot_batch as batch
import loop_control_comparison as comparison


collector, common, require = comparison.collector, comparison.common, comparison.require
FILES = {"capture": "capture.json", "result": "result.json", "owned_stop": "owned-stop.json", "raw": "raw-threadtime.log",
         "session": "session.json", "session_manifest": "session-manifest.json"}
RUNTIME = ("execute_loop_control_comparison.py", "collect_loop_pilot_batch.py")
_BASE_STATE, _BASE_POWER = common.target_state, common.observe_power


def check(root, plan_path, plan_sha256):
    """Offline: the freeze, profile and every side must still hold, and nothing may have run before."""
    root = common.plain_path(root); common.valid_hash(plan_sha256)
    plan_path = common.inside(root, plan_path)
    plan, freeze, _ = comparison.check_plan(root, plan_path, plan_sha256)
    require(not (plan_path.parent / "comparison-execution").exists(), "comparison already claimed; no replay")
    sequence = []
    for row in plan["pairs"]:
        for side in row["order"]:
            path = common.inside(root, row["plans"][side]["path"])
            require(not (path.parent / "execution").exists(), "side already executed; comparison cannot resume")
            sequence.append({"position": row["position"], "side": side, "reference": row["plans"][side], "path": path,
                             "configuration": common.read_json(path)[0]})
    return root, plan_path, plan, freeze, sequence


def recheck(root, plan_path, plan_sha256, plan):
    """Repeat the checks that must hold immediately before a launch and return their host times."""
    require(common.digest(common.read_input(plan_path, 2 * 1024 * 1024)) == plan_sha256, "comparison plan changed during execution")
    comparison.tools(root, plan["tools"])
    comparison.check_freeze(root, plan["freeze"])  # Also checks the pinned global profile and its links.
    checked = time.monotonic_ns()
    return {"freeze_checked_monotonic_ns": checked, "profile_checked_monotonic_ns": checked}


def run(root, plan_path, plan_sha256, serial, preflight_path, preflight_sha256, idle_confirmed=False, scope_confirmed=False,
        execute_fn=collector.execute, transport_factory=collector.TargetAdb):
    require(idle_confirmed is True and scope_confirmed is True, "explicit coordinated idle and scope declarations required")
    require(isinstance(serial, str) and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:\[\]-]{0,255}", serial), "invalid explicit serial")
    root, plan_path, plan, freeze, sequence = check(root, plan_path, plan_sha256)
    require(common.digest(serial.encode()) == freeze["device"]["device_id_sha256"], "serial differs from the frozen target")
    first = sequence[0]["configuration"]
    pre, preflight_pin = batch.check_preflight(root, preflight_path, preflight_sha256, plan_sha256, first)
    require(collector.same({**pre["host_and_module"]["device"], **first["expected_framework"]}, freeze["device"]),
            "preflight device, boot or framework differs from the freeze")
    require(common.target_state is _BASE_STATE and common.observe_power is _BASE_POWER, "collector boundary functions already wrapped")
    directory = plan_path.parent / "comparison-execution"; directory.mkdir()
    common.write_json(directory / "runtime.json", {"schema_version": 1, "record_type": "loop_control_comparison_runtime",
                      "tools": [common.file_pin(root, "tools/performance/" + name) for name in RUNTIME], "preflight": preflight_pin,
                      "injected_execution": execute_fn is not collector.execute or transport_factory is not collector.TargetAdb,
                      "idle_confirmation": "caller-reported",
                      "scope_confirmation": "caller-reported fixed host/module/user0"})
    bound = {"comparison_plan_sha256": plan_sha256, "freeze_sha256": plan["freeze"]["sha256"], "profile_sha256": plan["profile"]["sha256"]}
    clock_id = str(uuid.uuid4())
    checked = recheck(root, plan_path, plan_sha256, plan)
    common.write_json(directory / "claim.json", {"schema_version": 1, "record_type": "loop_control_comparison_claim",
                      "comparison_id": plan["comparison_id"], **bound, "created_utc": datetime.now(timezone.utc).isoformat(),
                      "host_clock_id": clock_id, **checked, "claim_monotonic_ns": time.monotonic_ns(), "no_retry": True})
    claim = common.file_pin(root, directory / "claim.json")
    steps = [{"position": item["position"], "side": item["side"], "status": "not_executed"} for item in sequence]
    evidence = {row["position"]: {} for row in plan["pairs"]}
    transports, report, failure = [], None, None

    def checked_state(adb, selected, side_plan):
        value = _BASE_STATE(adb, selected, side_plan)
        if selected != serial or not collector.same(value, pre["host_and_module"]):
            raise common.CollectionError("live target differs from pinned preflight")
        return value

    def checked_power(adb, side_directory, label, baseline=None):
        value = _BASE_POWER(adb, side_directory, label, baseline)
        if value - pre["battery_deci_celsius"] >= 50: raise common.CollectionError("comparison temperature rise reached 5 C")
        return value

    def tracked_factory(*args):
        value = transport_factory(*args); transports.append(value)
        return value

    common.target_state, common.observe_power = checked_state, checked_power
    try:
        for index, item in enumerate(sequence):
            require(not any(getattr(value, "poisoned", False) for value in transports), "prior transport poisoned; comparison cannot continue")
            configuration, reference = item["configuration"], item["reference"]
            checked = recheck(root, plan_path, plan_sha256, plan)
            steps[index]["status"] = "attempted"
            gate = time.monotonic_ns()
            result = execute_fn(item["path"], reference["sha256"], serial, idle_confirmed=True, scope_confirmed=True,
                                transport_factory=tracked_factory)
            returned = time.monotonic_ns()
            execution = item["path"].parent / "execution"
            common.write_json(execution / "comparison-receipt.json", {"schema_version": 1, "record_type": "loop_control_comparison_side_receipt",
                              **bound, "claim_sha256": claim["sha256"], "side_plan_sha256": reference["sha256"],
                              **{key: configuration[key] for key in ("run_id", "session_id", "side", "control", "host_clock_token")},
                              "host_clock_id": clock_id, **checked, "gate_monotonic_ns": gate, "collector_return_monotonic_ns": returned})
            steps[index].update(status="returned", result=result.get("result"), reason=result.get("reason"))
            # Zero CPU samples are data: the verifier keeps them and reports the group as unresolved.
            require(result.get("collection_status") == "collected" and result.get("stop_confirmed") is True,
                    "side failed or its owned stop is unconfirmed: " + str(result.get("reason")))
            saved = batch.bundle(root, reference)
            require(collector.same(saved["result"], result) and collector.same(saved["capture"]["device"], freeze["device"]),
                    "saved side differs from the returned result or frozen device")
            evidence[item["position"]][item["side"]] = {**{key: common.file_pin(root, execution / name) for key, name in FILES.items()},
                                                          "receipt": common.file_pin(root, execution / "comparison-receipt.json")}
            steps[index]["status"] = "collected"
        common.write_json(directory / "evidence.json", {"schema_version": 1, "record_type": "loop_control_comparison_evidence",
                          "comparison_plan_sha256": plan_sha256, "claim": claim,
                          "pairs": [{"position": row["position"], "sides": evidence[row["position"]]} for row in plan["pairs"]]})
        saved = common.file_pin(root, directory / "evidence.json")
        report = comparison.verify(root, plan_path, plan_sha256, directory / "evidence.json", saved["sha256"])
        common.write_json(directory / "report.json", report)
    except BaseException as error:
        failure = error
    finally:
        common.target_state, common.observe_power = _BASE_STATE, _BASE_POWER
    outcome = {"schema_version": 1, "record_type": "loop_control_comparison_result", "comparison_plan_sha256": plan_sha256,
               "result": "comparison_stopped" if failure is not None else report["result"],
               "reason": str(failure) if failure is not None else "all registered sides collected and verified offline; descriptive only",
               "group_median_A2_over_A0_minus_one": None if report is None else report["group_median_A2_over_A0_minus_one"],
               "steps": steps, "not_replayed": True, "performance_gate": "not_evaluated", "ab_authorized": False,
               "device_authentication": "not_verified"}
    common.write_json(directory / "result.json", outcome)
    if isinstance(failure, (KeyboardInterrupt, SystemExit)): raise failure
    return outcome


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True); parser.add_argument("--plan", type=Path, required=True)
    parser.add_argument("--plan-sha256", required=True)
    parser.add_argument("--execute", action="store_true", help="without it only the offline checks run")
    parser.add_argument("--serial"); parser.add_argument("--preflight", type=Path); parser.add_argument("--preflight-sha256")
    parser.add_argument("--idle-confirmed", action="store_true"); parser.add_argument("--scope-confirmed", action="store_true")
    args = parser.parse_args()
    try:
        if args.execute:
            require(args.preflight is not None and args.preflight_sha256 is not None, "pinned read-only preflight required")
            result = run(args.root, args.plan, args.plan_sha256, args.serial, args.preflight, args.preflight_sha256,
                         args.idle_confirmed, args.scope_confirmed)
        else:
            sequence = check(args.root, args.plan, args.plan_sha256)[-1]
            result = {"result": "dry_run_checked", "sides": len(sequence), "device_operations": False, "performance_gate": "not_evaluated"}
    except comparison.FrozenProfileBlocked as error:
        result = {"result": "blocked_not_frozen", "profile_check": error.report, "performance_gate": "not_evaluated", "ab_authorized": False}
    except (OSError, ValueError, TypeError, KeyError, RuntimeError, RecursionError) as error:
        result = {"result": "invalid", "reason": str(error), "performance_gate": "not_evaluated", "ab_authorized": False}
    print(json.dumps(result, ensure_ascii=True, sort_keys=True, allow_nan=False))
    return 0 if result["result"] in ("dry_run_checked", "comparison_descriptive_only") else 2 if result["result"] in ("blocked_not_frozen", "unresolved") else 1


if __name__ == "__main__":
    raise SystemExit(main())
