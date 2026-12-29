# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Create self-authored JVM classes and their D8 DEX without replacing prior evidence."""
import argparse
import hashlib
import json
import subprocess
from pathlib import Path


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def prepare(jdk, d8, out):
    here = Path(__file__).resolve().parent
    out = out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    classes = out / "classes"
    dex = out / "dex"
    classes.mkdir()
    dex.mkdir()
    sources = sorted((here / "fixture").rglob("*.java"))
    inputs = {str(path): sha256(path) for path in [*sources, d8]}
    records = []
    commands = [
        ("javac-fixture", [jdk / "bin/javac.exe", "--release", "8", "-g:none", "-d", classes, *sources]),
    ]
    for name, command in commands:
        result = subprocess.run(list(map(str, command)), capture_output=True, timeout=120, cwd=out)
        (out / (name + ".stdout.log")).write_bytes(result.stdout)
        (out / (name + ".stderr.log")).write_bytes(result.stderr)
        records.append({"name": name, "exit_code": result.returncode})
        if result.returncode:
            raise RuntimeError(name + " failed; see retained log")
    command = [jdk / "bin/java.exe", "-cp", d8, "com.android.tools.r8.D8", "--min-api", "27",
               "--no-desugaring", "--output", dex, *sorted(classes.rglob("*.class"))]
    result = subprocess.run(list(map(str, command)), capture_output=True, timeout=120, cwd=out)
    (out / "d8.stdout.log").write_bytes(result.stdout)
    (out / "d8.stderr.log").write_bytes(result.stderr)
    records.append({"name": "d8", "exit_code": result.returncode})
    if result.returncode:
        raise RuntimeError("d8 failed; see retained log")
    if inputs != {str(path): sha256(path) for path in [*sources, d8]}:
        raise RuntimeError("fixture inputs changed")
    report = {"scope": "self-authored JVM class / DEX declaration fixture", "inputs": inputs,
              "commands": records, "dex": str(dex / "classes.dex"), "dex_sha256": sha256(dex / "classes.dex")}
    (out / "fixture-manifest.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return classes, dex / "classes.dex"


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--d8", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    _, generated = prepare(args.jdk, args.d8, args.out)
    print(generated)
