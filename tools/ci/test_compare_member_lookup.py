# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.
"""Synthetic JMH output only. No JVM work is performed here."""
import unittest

import compare_member_lookup as report


def matrix():
    def row(shape, size, time):
        return dict(benchmark=report.BENCHMARK, mode='avgt', threads=1, forks=1,
                    warmupIterations=2, measurementIterations=3, warmupTime='500 ms', measurementTime='500 ms',
                    warmupBatchSize=1, measurementBatchSize=1, jmhVersion='1.37', jdkVersion='27',
                    vmName='fixture', vmVersion='27', jvmArgs=[], params=dict(shape=shape, lookups=str(size)),
                    primaryMetric=dict(score=time, scoreUnit='ns/op'),
                    secondaryMetrics={'gc.alloc.rate.norm': dict(score=0, scoreUnit='B/op')})
    return {label: [row(shape, size, time) for shape in report.SHAPES for size in report.SIZES]
            for label, time in zip(report.RUNS, (100, 50, 60, 90))}


class ComparisonTest(unittest.TestCase):
    def test_rows_are_paired_by_key_and_order(self):
        data = matrix()
        data['candidate-2'][0]['primaryMetric']['score'] = 180
        data['candidate-2'].reverse()
        text = report.compare(data)
        self.assertIn('|HIT|1|100.0 / 90.0|50.0 / 180.0|2.000 / 0.500|', text)
        self.assertEqual(29, text.count('|2.000 / 1.500|'))

    def test_rejects_missing_and_duplicate_cells(self):
        data = matrix()
        first = data['base-2']
        first.pop()
        with self.assertRaises(ValueError):
            report.compare(data)
        first.append(first[0])
        with self.assertRaises(ValueError):
            report.compare(data)

    def test_rejects_mismatched_runtime_or_units(self):
        for field, value in [('jdkVersion', '17'), ('mode', 'thrpt'), ('threads', 2), ('warmupIterations', 0)]:
            with self.subTest(field=field):
                data = matrix()
                data['candidate-1'][0][field] = value
                with self.assertRaises(ValueError):
                    report.compare(data)
        data = matrix()
        data['base-1'][0]['secondaryMetrics']['gc.alloc.rate.norm']['scoreUnit'] = 'MB/sec'
        with self.assertRaises(ValueError):
            report.compare(data)

    def test_rejects_invalid_time(self):
        for value in (0, -1, float('nan'), float('inf'), 'NaN', True):
            with self.subTest(value=value):
                data = matrix()
                data['candidate-2'][-1]['primaryMetric']['score'] = value
                with self.assertRaises(ValueError):
                    report.compare(data)
