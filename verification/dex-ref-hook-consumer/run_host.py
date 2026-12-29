# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Run a real Dex JNI -> Ref -> Hook fake consumer against explicit candidate bytes."""
import argparse
import json
import os
import subprocess
import zipfile
from pathlib import Path
from prepare_fixture import prepare, sha256


def main():
    parser = argparse.ArgumentParser()
    for name in ["jdk", "d8", "dex-aar", "ref-jar", "hook-api", "hook-core", "hook-testing", "hook-ref-bridge", "native-library", "out"]:
        parser.add_argument("--" + name, type=Path, required=True)
    bridge = parser.add_mutually_exclusive_group(required=True)
    bridge.add_argument("--bridge-aar", type=Path)
    bridge.add_argument("--bridge-classes", type=Path, help="Development-only classes; not candidate-AAR qualification")
    args = parser.parse_args()
    here = Path(__file__).resolve().parent
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    fixture_classes, fixture_dex = prepare(args.jdk, args.d8, out / "fixture")
    libraries = [args.ref_jar, args.hook_api, args.hook_core, args.hook_testing, args.hook_ref_bridge]
    inputs = [*libraries, args.dex_aar, args.native_library, args.d8]
    for name, aar in [("dex", args.dex_aar), ("bridge", args.bridge_aar)]:
        if aar is None:
            continue
        if aar not in inputs:
            inputs.append(aar)
        target = out / (name + "-classes.jar")
        with zipfile.ZipFile(aar) as archive:
            target.write_bytes(archive.read("classes.jar"))
        libraries.append(target)
    if args.bridge_classes:
        libraries.append(args.bridge_classes)
    sources = sorted((here / "shared").rglob("*.java")) + sorted((here / "host").rglob("*.java"))
    before = {str(path): sha256(path) for path in [*inputs, *sources]}
    classes = out / "classes"
    classes.mkdir()
    cp = os.pathsep.join(str(path.resolve()) for path in [fixture_classes, *libraries])
    records = []
    commands = [
        ("javac-consumer", [args.jdk / "bin/javac.exe", "--release", "17", "-Xlint:all", "-Werror",
                            "-cp", cp, "-d", classes, *sources]),
        ("real-jni-consumer", [args.jdk / "bin/java.exe", "-Xcheck:jni",
                               "-Djava.library.path=" + str(args.native_library.resolve().parent),
                               "-cp", str(classes) + os.pathsep + cp,
                               "io.github.jichuo1.meguviz.hook.dexconsumer.HostConsumer", fixture_dex]),
    ]
    for name, command in commands:
        result = subprocess.run(list(map(str, command)), capture_output=True, timeout=180, cwd=out)
        (out / (name + ".stdout.log")).write_bytes(result.stdout)
        (out / (name + ".stderr.log")).write_bytes(result.stderr)
        records.append({"name": name, "exit_code": result.returncode})
        if result.returncode:
            raise RuntimeError(name + " failed; see retained logs in " + str(out))
        if name == "real-jni-consumer":
            if b"MEGUVIZ_BRIDGE_OK " not in result.stdout:
                raise RuntimeError("missing scenario success marker")
            print(result.stdout.decode("utf-8", errors="replace").strip())
    if before != {str(path): sha256(path) for path in [*inputs, *sources]}:
        raise RuntimeError("candidate/source inputs changed during consumer run")
    report = {"outcome": "passed", "scope": "Windows JVM + real Dex JNI + Ref exact binding + Hook fake; not ART/framework",
              "bridge_input": "candidate AAR" if args.bridge_aar else "development classes",
              "host_native_provenance": "caller-supplied host library; native source correspondence is not inferred",
              "input_sha256": before, "commands": records,
              "outputs": {str(path.relative_to(out)): sha256(path) for path in out.rglob("*") if path.is_file()}}
    (out / "verification.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
