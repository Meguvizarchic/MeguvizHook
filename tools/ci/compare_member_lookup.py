# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.
"""Validate a fixed AB/BA lookup experiment and report each complete batch separately."""
import json
import math
from pathlib import Path
import sys

BENCHMARK = 'io.github.jichuo1.meguviz.hook.benchmark.install.MemberLookupBatchBenchmark.resolveBatch'
SHAPES = ('HIT', 'MISS', 'MIXED', 'ALTERNATING', 'COLLISION', 'DISTINCT64')
SIZES = (1, 4, 5, 8, 20)
RUNS = ('base-1', 'candidate-1', 'candidate-2', 'base-2')
CONFIG = ('jmhVersion', 'jdkVersion', 'vmName', 'vmVersion', 'jvmArgs', 'warmupTime',
          'measurementTime', 'warmupBatchSize', 'measurementBatchSize')


def score(metric, unit):
    value = metric['score']
    if (metric['scoreUnit'] != unit or type(value) not in (float, int)
            or not math.isfinite(value) or value < 0 or (unit == 'ns/op' and value == 0)):
        raise ValueError(f'invalid {unit} metric')
    return value


def compare(runs):
    if set(runs) != set(RUNS):
        raise ValueError('expected two complete pairs')
    expected = {(shape, str(n)) for shape in SHAPES for n in SIZES}
    settings = None
    samples = {}
    for label in RUNS:
        data = samples[label] = {}
        for row in runs[label]:
            if (row['benchmark'] != BENCHMARK or row['mode'] != 'avgt' or row['forks'] != 1
                    or row['threads'] != 1 or row['warmupIterations'] != 2 or row['measurementIterations'] != 3):
                raise ValueError(f'{label}: unexpected benchmark settings')
            config = [row[k] for k in CONFIG]
            if settings is None:
                settings = config
            if settings != config:
                raise ValueError(f'{label}: runtime or benchmark settings differ')
            params = row['params']
            key = params['shape'], params['lookups']
            if set(params) != {'shape', 'lookups'} or key not in expected or key in data:
                raise ValueError(f'{label}: duplicate or unexpected parameters {key}')
            data[key] = (score(row['primaryMetric'], 'ns/op'),
                         score(row['secondaryMetrics']['gc.alloc.rate.norm'], 'B/op'))
        if set(data) != expected:
            raise ValueError(f'{label}: incomplete matrix')
    lines = ['### JVM member lookup: complete batch, two pairs (AB, BA)',
             'Ratios are base time / candidate time. Above 1 means faster. Allocation is B/batch.',
             'Short shared-runner observations only; no ART, installation or end-to-end speedup claim.', '',
             '|Shape|Lookups|Base ns (1 / 2)|Candidate ns (1 / 2)|Speedup (AB / BA)|Base B (1 / 2)|Candidate B (1 / 2)|',
             '|---|---:|---:|---:|---:|---:|---:|']
    for shape in SHAPES:
        for n in SIZES:
            a, b, c, d = (samples[label][shape, str(n)] for label in RUNS)
            lines.append(f'|{shape}|{n}|{a[0]:.1f} / {d[0]:.1f}|{b[0]:.1f} / {c[0]:.1f}|'
                         f'{a[0]/b[0]:.3f} / {d[0]/c[0]:.3f}|{a[1]:.1f} / {d[1]:.1f}|{b[1]:.1f} / {c[1]:.1f}|')
    return chr(10).join(lines)


if __name__ == '__main__':
    root = Path(sys.argv[1])
    print(compare({name: json.loads((root / (name + '.json')).read_text(encoding='utf-8')) for name in RUNS}))
