// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmarkhost;

/** Explicit bridge for an optional measurement module; the host alone never starts measurements. */
public final class BenchmarkControl {
    private BenchmarkControl() { }

    /** Returns true only if the module installed the selected target hook. */
    public static boolean configure(String runId, String pairId, String sessionId, String side,
                                    String workload, String control, int warmup, int samples, int iterations) {
        return false;
    }

    /** Returns true only when the module reports successful teardown of the selected target hook. */
    public static boolean finish(String runId) {
        return false;
    }
}
