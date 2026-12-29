#!/usr/bin/env python3
# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Run one device cell on a throwaway CI emulator with a real Xposed framework.

Installs pinned official Magisk and Vector releases into an API 34 x86_64 emulator, enables one test
module for the controlled host, launches the host once and checks the log with verify_log.py. The
framework generation is native: Vector 2.1 implements API 101 and Vector 2.2 implements API 102.

It roots and reconfigures the device, so it only runs in CI and only against an emulator.
"""

import argparse
import hashlib
import json
import os
import re
import shlex
import subprocess
import sys
import time
import urllib.request
import zipfile
from pathlib import Path

import verify_log

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "io.github.jichuo1.meguviz.hook"
HOST = PACKAGE + ".devicehost"
REMOTE = "/data/local/tmp"
MAGISK = "/debug_ramdisk/magisk"
VECTOR = "/data/adb/modules/zygisk_vector"
MAGISK_CODE = "31100"
MAGISK_APK = ("https://github.com/topjohnwu/Magisk/releases/download/v31.1/Magisk-v31.1.apk",
              "89cefac0a318afa39fb3880c45c87b036c05bc1ebf02a7a715b7f8d7c26ac6e7")
# Not part of the APK; taken from the commit of the v31.1 tag.
MAGISK_SETUP = ("https://raw.githubusercontent.com/topjohnwu/Magisk/"
                "0972f67d97f9b6302b67c5171283330c74114b4a/scripts/avd_setup.sh",
                "b5735be0111720912f5d92f0f73661e72f88e7558eceb0b800eeb7a354078167")
VECTOR_RELEASES = "https://github.com/JingMatrix/Vector/releases/download/"
FRAMEWORKS = {
    "101": ("2.1", VECTOR_RELEASES + "v2.1/Vector-v2.1-3073-Release.zip",
            "dd276f6ec5ab5de942db131e08b84b5e27837f9b7c0b9d8cd09a30594db891a0"),
    "102": ("2.2", VECTOR_RELEASES + "v2.2/Vector-v2.2-3080-Release.zip",
            "9ee8323575d615f7b3f1076ff60b2a63a49390ef11881b52632311a37f6f79cc"),
}


class CellError(Exception):
    pass


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def download(source, target):
    url, expected = source
    with urllib.request.urlopen(url, timeout=120) as response:
        data = response.read()
    if sha256(data) != expected:
        raise CellError("SHA-256 differs from the pinned release: " + url)
    target.write_bytes(data)
    return target


def magisk_files(apk, folder):
    """Extracts what Magisk's own emulator setup pushes: scripts and the x86_64 tools."""
    files = []
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            script = re.fullmatch(r"assets/([^/]+\.sh)", name)
            tool = re.fullmatch(r"lib/x86_64/lib([^/]+)\.so", name)
            target = (script or tool).group(1) if script or tool else None
            if name == "lib/x86/libmagisk.so":
                target = "magisk32"
            if target:
                path = folder / target
                path.write_bytes(archive.read(name))
                files.append(path)
    return files


def framework_dex(archive_path):
    with zipfile.ZipFile(archive_path) as archive:
        names = [name for name in archive.namelist() if re.fullmatch(r"framework/[^/]+\.dex", name)]
        if len(names) != 1:
            raise CellError("expected exactly one framework dex, found %s" % names)
        return names[0], sha256(archive.read(names[0]))


def select_run(lines):
    """Returns (run ID, PID) of the only start event."""
    starts = []
    for line in lines:
        match = verify_log.THREADTIME_EVENT.match(line)
        if match:
            try:
                event = json.loads(match.group("json"))
            except ValueError:
                continue
            if isinstance(event, dict) and event.get("event") == "start":
                starts.append((event.get("run_id"), int(match.group("pid"))))
    if len(starts) != 1:
        raise CellError("expected exactly one start event, found %d" % len(starts))
    return starts[0]


def check_log(lines, backend):
    lines = list(lines)
    run_id, pid = select_run(lines)
    status, reason, framework = verify_log.verify(lines, backend, run_id, pid)
    result = {"status": status, "reason": reason, "run_id": run_id, "pid": pid, "framework": framework}
    if status == "pass":
        version = FRAMEWORKS[backend][0]
        if framework["reported_api"] != int(backend) or not framework["framework_version"].startswith(version):
            result.update(status="fail", reason="not the native API %s framework" % backend)
    return result


class Emulator:
    def __init__(self, serial, output):
        self.serial, self.output = serial, output

    def adb(self, *arguments, timeout=120, check=True):
        done = subprocess.run(["adb", "-s", self.serial, *map(str, arguments)], stdin=subprocess.DEVNULL,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
        text = done.stdout.decode("utf-8", "surrogateescape")
        if arguments[0] != "logcat":
            with (self.output / "commands.log").open("a", encoding="utf-8", errors="surrogateescape") as log:
                log.write("$ adb %s\n[exit %d]\n%s\n" % (shlex.join(map(str, arguments)), done.returncode, text))
        if check and done.returncode:
            raise CellError("adb %s failed: %s" % (arguments[0], text.strip()[-600:]))
        return text

    def root(self, command, **options):
        return self.adb("shell", "/system/xbin/su 0 /system/bin/sh -c " + shlex.quote(command), **options)

    def prop(self, name):
        return self.adb("shell", "getprop", name, check=False).strip()

    def wait(self, what, ready, seconds=180):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            value = ready()
            if value:
                return value
            time.sleep(2)
        raise CellError("timed out waiting for " + what)

    def wait_for_boot(self):
        self.wait("boot", lambda: self.prop("sys.boot_completed") == "1"
                  and "package:" in self.adb("shell", "pm", "path", "android", check=False))

    def start_magisk(self):
        """Runs Magisk's emulator setup, which restarts zygote; staged modules become active."""
        self.adb("shell", "sh %s/avd_setup.sh > %s/avd_setup.log 2>&1 < /dev/null" % (REMOTE, REMOTE),
                 timeout=240, check=False)
        self.adb("shell", "cat", REMOTE + "/avd_setup.log", check=False)
        self.wait_for_boot()
        if self.root(MAGISK + " -V").strip() != MAGISK_CODE:
            raise CellError("Magisk is not running")

    def vector(self, *arguments):
        text = self.root("%s/cli --json %s" % (VECTOR, shlex.join(arguments)), check=False)
        try:
            answer = json.loads(text[text.index("{"):])
        except ValueError:
            return None
        return answer if answer.get("success") is True else None


def run(emulator, backend, apks, work):
    if (emulator.prop("ro.boot.qemu") or emulator.prop("ro.kernel.qemu")) != "1":
        raise CellError("not an emulator")
    if (emulator.prop("ro.build.version.sdk"), emulator.prop("ro.product.cpu.abi")) != ("34", "x86_64"):
        raise CellError("expected an API 34 x86_64 image")
    version, url, digest = FRAMEWORKS[backend]
    magisk = download(MAGISK_APK, work / "magisk.apk")
    vector = download((url, digest), work / "vector.zip")
    setup = download(MAGISK_SETUP, work / "avd_setup.sh")
    dex, dex_hash = framework_dex(vector)

    emulator.wait_for_boot()
    emulator.adb("logcat", "-G", "16M")
    tools = work / "tools"
    tools.mkdir()
    for path in [magisk, setup, vector, *magisk_files(magisk, tools)]:
        emulator.adb("push", path, "%s/%s" % (REMOTE, path.name))
    emulator.start_magisk()
    emulator.root(MAGISK + " --sqlite \"REPLACE INTO settings (key,value) VALUES('zygisk',1)\"")
    emulator.root("%s --install-module %s/vector.zip" % (MAGISK, REMOTE))
    emulator.root(MAGISK + " --stop", check=False)
    emulator.start_magisk()

    active = emulator.root("sha256sum %s/%s" % (VECTOR, dex)).split()[0]
    if active != dex_hash:
        raise CellError("the active framework dex differs from the release")
    status = emulator.wait("the framework daemon", lambda: emulator.vector("status"), 120)

    module = PACKAGE + ".device" + backend
    for apk in apks:
        emulator.adb("install", apk)
    emulator.wait("the module to be enabled", lambda: module in (
        (emulator.vector("modules", "enable", module) or {}).get("data", {}).get("Enabled", [])), 60)
    if not emulator.vector("scope", "add", module, HOST + "/0"):
        raise CellError("the module scope was not accepted")
    emulator.adb("shell", "am", "start", "-W", "-n", HOST + "/.MainActivity")

    def finished():
        text = emulator.adb("logcat", "-d", "-v", "threadtime", "-s", verify_log.TAG)
        return '"event":"end"' in text or '"status":"fail"' in text

    try:
        emulator.wait("the cell to finish", finished, 90)
    except CellError as error:
        print(error)
    log = emulator.adb("logcat", "-d", "-v", "threadtime")
    result = check_log(log.splitlines(), backend)
    result.update(backend=backend, vector=version, framework_dex_sha256=active, framework_status=status.get("data"),
                  android_fingerprint=emulator.prop("ro.build.fingerprint"),
                  apk_sha256={apk.name: sha256(apk.read_bytes()) for apk in apks})
    return result


def main(arguments=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--backend", choices=sorted(FRAMEWORKS), required=True)
    parser.add_argument("--serial", default="emulator-5554")
    parser.add_argument("--output", type=Path, required=True, help="new directory for logs and the result")
    args = parser.parse_args(arguments)
    if os.environ.get("GITHUB_ACTIONS") != "true" or not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("refusing to run outside GitHub Actions or against anything but an emulator")
    work = args.output / "downloads"
    work.mkdir(parents=True)
    emulator = Emulator(args.serial, args.output)
    apks = [ROOT / name / "build/outputs/apk/deviceTest" / (name + "-deviceTest.apk")
            for name in ("device-test-host", "device-test-module-" + args.backend)]
    try:
        result = run(emulator, args.backend, apks, work)
    except (CellError, OSError, subprocess.TimeoutExpired) as error:
        result = {"status": "fail", "reason": str(error), "backend": args.backend}
    try:
        log = emulator.adb("logcat", "-d", "-v", "threadtime", check=False)
        (args.output / "logcat.txt").write_text(log, encoding="utf-8", errors="surrogateescape", newline="\n")
    except (OSError, subprocess.TimeoutExpired) as error:
        print("logcat was not saved:", error)
    text = json.dumps(result, indent=1, ensure_ascii=True)
    (args.output / "result.json").write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0 if result["status"] == "pass" else 1


if __name__ == "__main__":
    sys.exit(main())
