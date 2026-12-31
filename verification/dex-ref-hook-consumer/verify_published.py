# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.
"""Check the published 1.2.0 dependency graph in an isolated Linux CI consumer."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.request import build_opener, HTTPRedirectHandler
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CENTRAL = 'https://repo.maven.apache.org/maven2/'
VERSION = '1.2.0'
FAMILY = 'io.github.jichuo1.meguviz'
HOOK = FAMILY + '.hook'
DEX = 'io.github.jichuo1.dexmeguviz'
MODULES = {
    'hook-api': (HOOK, 'hookRepo', 'jar'),
    'hook-core': (HOOK, 'hookRepo', 'jar'),
    'hook-testing': (HOOK, 'hookRepo', 'jar'),
    'hook-ref-bridge': (HOOK, 'hookRepo', 'jar'),
    'hook-dex-bridge': (HOOK, 'hookRepo', 'aar'),
    'meguviz-ref-core': (FAMILY, 'refRepo', 'jar'),
    'dexmeguviz-android': (DEX, 'dexRepo', 'aar'),
}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('duplicate JSON key: ' + key)
        result[key] = value
    return result


def baseline():
    manifest = json.loads((HERE / 'published-1.2.0.json').read_text(encoding='utf-8'), object_pairs_hook=unique)
    if manifest['repository'] != CENTRAL or manifest['version'] != VERSION:
        raise ValueError('unexpected published baseline')
    bom = manifest['bom']
    if (bom['group'], bom['module'], bom['constraints']) != (FAMILY, 'meguviz-bom', 33):
        raise ValueError('unexpected platform inventory')
    artifacts = manifest['artifacts']
    if set(artifacts) != set(MODULES):
        raise ValueError('unexpected artifact inventory')
    properties = set()
    for name, item in artifacts.items():
        if (item['group'], item['repository'], item['extension']) != MODULES[name]:
            raise ValueError('unexpected artifact route: ' + name)
        prop = item['property']
        if not re.fullmatch(r'expected[A-Za-z]+Sha256', prop) or prop in properties:
            raise ValueError('unexpected digest property: ' + name)
        properties.add(prop)
    for item in [bom, *artifacts.values()]:
        for key in (('pom', 'metadata') if item is bom else ('pom', 'metadata', 'sha256')):
            if not re.fullmatch(r'[0-9a-f]{64}', item[key]):
                raise ValueError('malformed published digest')
    return manifest


def fetch(opener, root, group, name, extension, expected):
    relative = '/'.join([*group.split('.'), name, VERSION, f'{name}-{VERSION}.{extension}'])
    url = CENTRAL + relative
    limit = 512 * 1024 if extension in ('pom', 'module') else 8 * 1024 * 1024
    with opener.open(url, timeout=30) as response:
        if response.status != 200 or response.url != url:
            raise ValueError('unexpected response for ' + relative)
        data = response.read(limit + 1)
    if not data or len(data) > limit or hashlib.sha256(data).hexdigest() != expected:
        raise ValueError('published file size or SHA-256 mismatch: ' + relative)
    target = root / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open('xb') as output:
        output.write(data)
    return data


def check_bom(pom, metadata):
    xml = ET.fromstring(pom)
    rows = [tuple(d.findtext('{*}' + key) for key in ('groupId', 'artifactId', 'version'))
            for d in xml.findall('./{*}dependencyManagement/{*}dependencies/{*}dependency')]
    if len(rows) != 33 or len({(g, n) for g, n, v in rows}) != 33:
        raise ValueError('expected 33 distinct BOM constraints')
    required = {(group, name, VERSION) for name, (group, _, _) in MODULES.items()}
    if not required.issubset(rows):
        raise ValueError('published platform does not align all seven runtime artifacts')
    module = json.loads(metadata, object_pairs_hook=unique)
    variants = module['variants']
    if len(variants) != 2 or {v['name'] for v in variants} != {'apiElements', 'runtimeElements'}:
        raise ValueError('unexpected platform variants')
    for variant in variants:
        actual = [(d['group'], d['module'], d['version']['requires']) for d in variant['dependencyConstraints']]
        if variant['attributes']['org.gradle.category'] != 'platform' or sorted(actual) != sorted(rows):
            raise ValueError('POM and Gradle platform constraints disagree')


def stage(manifest, root):
    opener = build_opener(NoRedirect())
    bom = manifest['bom']
    # Each mode sees only its own metadata. Both consume identical, independently pinned binaries.
    pom = fetch(opener, root / 'pom/bomRepo', FAMILY, 'meguviz-bom', 'pom', bom['pom'])
    metadata = fetch(opener, root / 'gradle/bomRepo', FAMILY, 'meguviz-bom', 'module', bom['metadata'])
    check_bom(pom, metadata)
    for name, item in manifest['artifacts'].items():
        group, route, extension = MODULES[name]
        fetch(opener, root / 'pom' / route, group, name, 'pom', item['pom'])
        fetch(opener, root / 'gradle' / route, group, name, 'module', item['metadata'])
        data = fetch(opener, root / 'gradle' / route, group, name, extension, item['sha256'])
        relative = Path(*group.split('.')) / name / VERSION / f'{name}-{VERSION}.{extension}'
        with (root / 'pom' / route / relative).open('xb') as output:
            output.write(data)
    print('Verified 23 published files and 33 BOM constraints; isolated Gradle and POM metadata.', flush=True)


def check_consumer(manifest, root):
    project = root / 'consumer'
    for rel in ('settings.gradle.kts', 'gradle.properties', 'app/build.gradle.kts',
                'app/proguard-rules.pro', 'app/src/main/AndroidManifest.xml'):
        target = project / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(HERE / rel, target)
    reports = project / 'app/build/reports'
    archive = root / 'checked-reports'
    archive.mkdir()
    environment = dict(os.environ, GRADLE_USER_HOME=str(root / 'gradle-home'))
    command = ['bash', str(ROOT / 'gradlew'), '-p', str(project), ':app:verifyCandidateRuntime',
               '--configuration-cache', '--configuration-cache-problems=fail', '--no-build-cache',
               '--no-daemon', '--console=plain']
    pins = {v['property']: v['sha256'] for v in manifest['artifacts'].values()}
    expected = {f"{item['group']}:{name}:{VERSION}": {
        'file': f"{name}-{VERSION}.{item['extension']}", 'sha256': item['sha256']}
        for name, item in manifest['artifacts'].items()}

    def run(mode, label, selected=None, reuse=False, rejection=None):
        strict = selected is not None
        filename = f'candidate-runtime-strict-{mode}.json' if strict else 'candidate-runtime.json'
        report = reports / filename
        if report.exists():
            raise ValueError('previous report unexpectedly present')
        args = command + [f'-PmetadataMode={mode}']
        for route in ('hookRepo', 'refRepo', 'dexRepo', 'bomRepo'):
            args.append(f'-P{route}={(root / mode / route).as_uri()}')
        if strict:
            args += ['-PstrictCandidateRuntime=true', *[f'-P{k}={v}' for k, v in sorted(selected.items())]]
        result = subprocess.run(args, cwd=project, env=environment, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, text=True, timeout=420)
        log = result.stdout
        if '> Task :app:prepareFixture' in log:
            raise ValueError('dependency verification unexpectedly requested the DEX fixture')
        if rejection is not None:
            if result.returncode == 0 or rejection not in log or report.exists():
                raise RuntimeError(f'{label}: expected specific rejection without a report\n' + log[-3500:])
            print(label, 'PASS: expected rejection', flush=True)
            return
        if result.returncode or not report.is_file():
            raise RuntimeError(f'{label}: dependency verification failed\n' + log[-3500:])
        if reuse and 'Reusing configuration cache.' not in log:
            raise RuntimeError(f'{label}: configuration cache was not reused\n' + log[-2000:])
        if strict and not reuse and 'Configuration cache entry stored.' not in log:
            raise RuntimeError(f'{label}: configuration cache was not stored\n' + log[-2000:])
        if f'Candidate runtime: strict={str(strict).lower()}, mode={mode}, files=7' not in log:
            raise ValueError('verification task did not execute: ' + label)
        payload = json.loads(report.read_text(encoding='utf-8'), object_pairs_hook=unique)
        wanted = {'mode': mode, 'platform': f'{FAMILY}:meguviz-bom:{VERSION}',
                  'platformBytesVerified': False, 'artifacts': expected} if strict else {
                      item['file']: item['sha256'] for item in expected.values()}
        if payload != wanted:
            raise ValueError('unexpected report contents: ' + label)
        report.rename(archive / (label + '.json'))
        print(label, 'PASS: seven independently pinned artifacts', flush=True)

    for mode in ('gradle', 'pom'):
        run(mode, mode + '-first', pins)
        run(mode, mode + '-reused', pins, reuse=True)
    run('gradle', 'legacy')
    wrong = dict(pins, expectedHookCoreSha256='0' * 64)
    run('gradle', 'wrong-digest', wrong, rejection='Resolved candidate SHA-256 mismatch: ' + HOOK + ':hook-core:1.2.0')
    missing = dict(pins)
    del missing['expectedDexAarSha256']
    run('pom', 'missing-digest', missing, rejection='Missing or invalid SHA-256 for ' + DEX + ':dexmeguviz-android:1.2.0')


def main():
    manifest = baseline()
    with tempfile.TemporaryDirectory(prefix='published-runtime-') as directory:
        root = Path(directory)
        stage(manifest, root)
        check_consumer(manifest, root)
    print('Published 1.2.0 dependency regression passed. No development candidate, APK, JNI or device qualification.')


if __name__ == '__main__':
    main()
